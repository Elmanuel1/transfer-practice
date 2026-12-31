package com.example.bankproxy.services.payment;

import com.example.bankproxy.clients.BankClient;
import com.example.bankproxy.clients.SavedSend;
import com.example.bankproxy.config.BankProxyProperties;
import com.example.bankproxy.config.PaymentLog;
import com.example.bankproxy.models.message.BankMessage;
import com.example.bankproxy.models.message.Reaction;
import com.example.bankproxy.models.payment.CompletedRequest;
import com.example.bankproxy.models.payment.CancellationMessage;
import com.example.bankproxy.models.payment.CancelledBy;
import com.example.bankproxy.models.payment.ClaimedPayment;
import com.example.bankproxy.models.payment.Decision;
import com.example.bankproxy.models.payment.NextCall;
import com.example.bankproxy.models.payment.Payment;
import com.example.bankproxy.models.payment.PaymentId;
import com.example.bankproxy.models.payment.PaymentOrder;
import com.example.bankproxy.models.payment.RetryPolicy;
import com.example.bankproxy.repositories.payment.PaymentRepository;
import com.example.bankproxy.repositories.payment.PaymentRepository.Change;
import com.example.bankproxy.repositories.payment.PaymentRepository.LockedPayment;
import com.example.transfers.database.Committed;
import com.example.transfers.database.Database;
import com.example.transfers.database.DbTransaction;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Slf4j
@Service
class PaymentServiceImpl implements PaymentService {

    private final Database database;
    private final PaymentRepository payments;
    private final BankClient bank;
    private final PaymentLog paymentLog;
    private final RetryPolicy policy;
    private final Duration claimFor;
    private final Duration stopUnsentAfter;

    PaymentServiceImpl(
            Database database, PaymentRepository payments, BankClient bank, PaymentLog paymentLog, BankProxyProperties properties) {
        this.database = database;
        this.payments = payments;
        this.bank = bank;
        this.paymentLog = paymentLog;
        policy = properties.retryPolicy();
        claimFor = properties.claimFor();
        stopUnsentAfter = properties.stopUnsentAfter();
    }

    @Override
    public Payment save(PaymentOrder order) {
        Payment.Pending payment = new Payment.Pending(order);
        boolean isNew = database.inTransaction((DbTransaction tx) -> payments.insert(tx, payment));
        if (isNew) {
            paymentLog.info(order.id()).log("Payment {} of {} {} is saved", order.id(), order.amount(), order.currency());
            return payment;
        }
        Payment existing = findAll(List.of(order.id())).getFirst();
        existing.order().requireSameMoney(order);
        return existing;
    }

    // After a restart, PostgreSQL shows a commit that the standby does not have yet. So a read waits for the standby too.
    @Override
    public List<Payment> findAll(List<PaymentId> ids) {
        return database.inTransaction((DbTransaction tx) -> payments.findAll(tx, ids));
    }

    @Override
    public Optional<Instant> findOldestOpen() {
        return payments.findOldestOpen();
    }

    // Saves a payment that is not here yet, so that it is never sent when it comes later. While a call to the bank is open, its
    // claim stays, and the request goes out after it.
    @Override
    public Payment requestCancellation(PaymentOrder order, CancelledBy requestedBy) {
        return database.inTransaction((DbTransaction tx) -> {
            payments.insert(tx, new Payment.Pending(order));
            LockedPayment<Payment> locked = payments.findAllForUpdate(tx, List.of(order.id())).getFirst();
            locked.payment().order().requireSameMoney(order);
            Payment changed = locked.payment().requestCancellation(requestedBy, locked.now(), policy);
            if (changed instanceof Payment.Open open && !open.equals(locked.payment())) {
                follow(tx, List.of(new Change(locked, new Decision.AskAgain(open), locked.claimedUntil())));
                tx.afterCommit(() -> paymentLog.info(order.id()).log("The cancellation of payment {} is saved", order.id()));
            }
            return changed;
        });
    }

    @Override
    public List<SavedSend> saveNextSends(int limit) {
        return bank.takeWork(limit, permitted -> database
                .commitAll(tx -> payments.updateNextToSendSkipLocked(tx, permitted, policy.notFoundCountsAfter(), claimFor))
                .stream()
                .map(SavedSend::new)
                .toList());
    }

    @Override
    public boolean stopNextUnsent() {
        return bank.isDown()
                && database.inTransaction((DbTransaction tx) -> {
                    Optional<LockedPayment<Payment.Pending>> next = payments.findNextToSendSkipLocked(tx, stopUnsentAfter);
                    next.ifPresent(locked -> {
                        PaymentId id = locked.payment().order().id();
                        tx.afterCommit(() -> paymentLog.info(id).log("Payment {} is not sent any more, because the bank does not answer", id));
                        Payment.Open stopped = locked.payment().requestCancellation(CancelledBy.BANK_UNAVAILABLE, locked.now(), policy);
                        follow(tx, List.of(new Change(locked, new Decision.AskAgain(stopped), null)));
                    });
                    return next.isPresent();
                });
    }

    @Override
    public List<ClaimedPayment<Payment.Open>> claimNextFollowUpRequests(int limit) {
        return bank.takeWork(
                limit,
                permitted -> database.inTransaction((DbTransaction tx) -> payments.updateNextToFollowUpSkipLocked(tx, permitted, claimFor)));
    }

    @Override
    public CompletedRequest send(SavedSend send) {
        return new CompletedRequest.CreditTransfer(send.claimed(), bank.send(send));
    }

    @Override
    public CompletedRequest sendFollowUpRequest(ClaimedPayment<Payment.Open> claimed) {
        Payment.Open payment = claimed.payment();
        CancellationMessage message = payment.cancellation() == null ? null : payment.cancellation().state().message();
        if (payment.nextCall().kind() == NextCall.Kind.REQUEST_CANCELLATION && message != null) {
            paymentLog.info(claimed.id()).log("The bank is asked to cancel payment {}, request {}", claimed.id(), message.number());
            return new CompletedRequest.Cancellation(claimed, message, bank.requestCancellation(payment.order(), message));
        }
        return new CompletedRequest.StatusRequest(claimed, bank.findStatus(payment.order()));
    }

    @Override
    public List<Optional<SavedSend>> saveReplies(List<CompletedRequest> replies) {
        List<Optional<Committed<ClaimedPayment<Payment.InProgress>>>> sendAgain = database.commitEach(tx -> {
            Map<PaymentId, LockedPayment<Payment>> payment = payments
                    .findAllForUpdate(tx, replies.stream().map(completed -> completed.claimed().id()).toList())
                    .stream()
                    .collect(Collectors.toMap(locked -> locked.payment().order().id(), Function.identity()));
            List<Change> changes = new ArrayList<>();
            List<Optional<ClaimedPayment<Payment.InProgress>>> nextSends = new ArrayList<>();
            for (CompletedRequest completed : replies) {
                PaymentId id = completed.claimed().id();
                LockedPayment<Payment> locked = Objects.requireNonNull(payment.get(id));
                String said = completed.contradiction(locked.payment());
                if (said != null) {
                    payments.insertMessage(tx, null, id, said);
                    tx.afterCommit(() -> paymentLog.rejectReport(id, "is %s, and the bank says %s".formatted(locked.payment().status(), said)));
                }
                // As long as the claim is ours, nobody else has saved a reply. A customer can have asked for a cancellation.
                Decision decision = locked.decide(completed, policy);
                if (decision == null) {
                    nextSends.add(Optional.empty());
                    continue;
                }
                Change change = Change.afterReply(locked, decision, claimFor);
                changes.add(change);
                // The next reply about the same payment is compared with what this one changed.
                payment.put(id, change.after());
                nextSends.add(change.nextSend());
            }
            follow(tx, changes);
            return nextSends;
        });
        return sendAgain.stream().map(saved -> saved.map(SavedSend::new)).toList();
    }

    private void follow(DbTransaction tx, List<Change> changes) {
        payments.updateAll(tx, changes);
        changes.forEach(change -> tx.afterCommit(() ->
                paymentLog.follow(change.locked().payment(), change.decision(), change.locked().now(), policy)));
    }

    // The answer waits for the standby in any case, because the bank does not send the message again after it.
    @Override
    public void receive(BankMessage message) {
        PaymentId id = message.paymentId();
        database.inTransaction((DbTransaction tx) -> {
            if (!payments.insertMessage(tx, message.id(), id, message.code())) {
                return;
            }
            LockedPayment<Payment> locked = payments.findAllForUpdate(tx, List.of(id)).stream().findFirst().orElse(null);
            if (locked == null) {
                tx.afterCommit(() -> paymentLog.rejectReport(id, "is not here, and the bank reports about it"));
                return;
            }
            // While a call to the bank is open, its claim stays.
            switch (message.decide(locked.payment(), locked.now(), policy)) {
                case Reaction.Nothing _ -> tx.afterCommit(() -> log.debug("Message {} changes nothing", message.id()));
                case Reaction.CallPerson call -> tx.afterCommit(() -> paymentLog.rejectReport(id, call.reason()));
                case Reaction.Follow next -> follow(tx, List.of(new Change(locked, next.decision(), locked.claimedUntil())));
                case Reaction.Return back -> {
                    back.decisions().forEach(decision -> follow(tx, List.of(new Change(locked, decision, null))));
                    if (payments.insertReturn(tx, locked, back.reasonCode())) {
                        tx.afterCommit(() -> paymentLog.info(id).log("The money of payment {} came back", id));
                        return;
                    }
                    tx.afterCommit(() -> paymentLog.rejectReport(id, "got its money back twice"));
                }
            }
        });
    }
}
