package com.example.bankproxy.services.payment;

import com.example.bankproxy.clients.BankClient;
import com.example.bankproxy.clients.SavedSend;
import com.example.bankproxy.config.BankProxyProperties;
import com.example.bankproxy.config.PaymentLog;
import com.example.bankproxy.models.message.BankMessage;
import com.example.bankproxy.models.payment.CompletedRequest;
import com.example.bankproxy.models.payment.CancellationMessage;
import com.example.bankproxy.models.payment.CancelledBy;
import com.example.bankproxy.models.payment.ClaimedPayment;
import com.example.bankproxy.models.payment.ClaimedSend;
import com.example.bankproxy.models.payment.Decision;
import com.example.bankproxy.models.payment.NextCall;
import com.example.bankproxy.models.payment.Payment;
import com.example.bankproxy.models.payment.SavedDecision;
import com.example.bankproxy.models.payment.PaymentId;
import com.example.bankproxy.models.payment.PaymentOrder;
import com.example.bankproxy.models.payment.RetryPolicy;
import com.example.bankproxy.repositories.payment.PaymentRepository;
import com.example.bankproxy.repositories.payment.PaymentRepository.Change;
import com.example.bankproxy.repositories.payment.PaymentRepository.LockedPayment;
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
import org.springframework.stereotype.Service;

@Service
class PaymentServiceImpl implements PaymentService {

    private final Database database;
    private final PaymentRepository paymentRepository;
    private final BankClient bankClient;
    private final PaymentLog paymentLog;
    private final RetryPolicy policy;
    private final Duration claimFor;
    private final Duration stopUnsentAfter;

    PaymentServiceImpl(
            Database database, PaymentRepository paymentRepository, BankClient bankClient, PaymentLog paymentLog, BankProxyProperties properties) {
        this.database = database;
        this.paymentRepository = paymentRepository;
        this.bankClient = bankClient;
        this.paymentLog = paymentLog;
        policy = properties.retryPolicy();
        claimFor = properties.claimFor();
        stopUnsentAfter = properties.stopUnsentAfter();
    }

    @Override
    public Payment save(PaymentOrder order) {
        Payment.Pending payment = new Payment.Pending(order);
        boolean isNew = database.inTransaction((DbTransaction tx) -> paymentRepository.insert(tx, payment));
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
        return database.inTransaction((DbTransaction tx) -> paymentRepository.findAll(tx, ids));
    }

    @Override
    public Optional<Instant> findOldestOpen() {
        return paymentRepository.findOldestOpen();
    }

    // Saves a payment that is not here yet, so that it is never sent when it comes later. While a call to the bank is open, its
    // claim stays, and the request goes out after it.
    @Override
    public Payment requestCancellation(PaymentOrder order, CancelledBy requestedBy) {
        return database.inTransaction((DbTransaction tx) -> {
            paymentRepository.insert(tx, new Payment.Pending(order));
            LockedPayment<Payment> locked = paymentRepository.findAllForUpdate(tx, List.of(order.id())).getFirst();
            locked.payment().order().requireSameMoney(order);
            Payment changed = locked.payment().requestCancellation(requestedBy, locked.now(), policy);
            if (changed instanceof Payment.Open open && !open.equals(locked.payment())) {
                List<SavedDecision> saved = savePayments(tx, List.of(new Change(locked, new Decision.KeepOpen(open), locked.claimedUntil())));
                tx.afterCommit(() -> {
                    saved.forEach(paymentLog::log);
                    paymentLog.info(order.id()).log("The cancellation of payment {} is saved", order.id());
                });
            }
            return changed;
        });
    }

    @Override
    public List<SavedSend> saveNextSends(int limit) {
        return bankClient.takeWork(limit, permitted -> database
                .commitAll(tx -> {
                    List<ClaimedSend> sends = paymentRepository.claimPaymentsToSend(tx, permitted, policy, claimFor);
                    tx.afterCommit(() -> sends.forEach(send -> paymentLog.log(send.saved(policy))));
                    return sends.stream().map(ClaimedSend::claimed).toList();
                })
                .stream()
                .map(SavedSend::new)
                .toList());
    }

    @Override
    public boolean stopNextUnsent() {
        return bankClient.isDown()
                && database.inTransaction((DbTransaction tx) -> {
                    Optional<LockedPayment<Payment.Pending>> next = paymentRepository.findNextToSendSkipLocked(tx, stopUnsentAfter);
                    next.ifPresent(locked -> {
                        PaymentId id = locked.payment().order().id();
                        Payment.Open stopped = locked.payment().requestCancellation(CancelledBy.BANK_UNAVAILABLE, locked.now(), policy);
                        savePayments(tx, List.of(new Change(locked, new Decision.KeepOpen(stopped), null)));
                        tx.afterCommit(() -> paymentLog.info(id).log("Payment {} is not sent any more, because the bank does not answer", id));
                    });
                    return next.isPresent();
                });
    }

    @Override
    public boolean checkNextLateRepeats(int limit) {
        return database.inTransaction((DbTransaction tx) -> paymentRepository.updateLateRepeatsToCheck(tx, limit, policy)) == limit;
    }

    @Override
    public List<ClaimedPayment<Payment.Open>> claimNextChecks(int limit) {
        return claimNext(NextCall.Kind.FIND_STATUS, limit);
    }

    @Override
    public List<ClaimedPayment<Payment.Open>> claimNextCancellations(int limit) {
        return claimNext(NextCall.Kind.REQUEST_CANCELLATION, limit);
    }

    private List<ClaimedPayment<Payment.Open>> claimNext(NextCall.Kind kind, int limit) {
        return bankClient.takeWork(
                limit,
                permitted -> database.inTransaction((DbTransaction tx) -> paymentRepository.claimPaymentsToAskAbout(tx, kind, permitted, claimFor)));
    }

    @Override
    public CompletedRequest send(SavedSend send) {
        return new CompletedRequest.CreditTransfer(send.claimed(), bankClient.send(send));
    }

    @Override
    public CompletedRequest check(ClaimedPayment<Payment.Open> claimed) {
        return new CompletedRequest.StatusRequest(claimed, bankClient.findStatus(claimed.payment().order()));
    }

    // Only a request with a message makes this the next call.
    @Override
    public CompletedRequest cancel(ClaimedPayment<Payment.Open> claimed) {
        Payment.Open payment = claimed.payment();
        CancellationMessage message = Objects.requireNonNull(Objects.requireNonNull(payment.cancellation()).state().message());
        paymentLog.info(claimed.id()).log("The bank is asked to cancel payment {}, request {}", claimed.id(), message.number());
        return new CompletedRequest.Cancellation(claimed, message, bankClient.requestCancellation(payment.order(), message));
    }

    @Override
    public void saveReplies(List<CompletedRequest> replies) {
        database.inTransaction((DbTransaction tx) -> {
            Map<PaymentId, LockedPayment<Payment>> payment = paymentRepository
                    .findAllForUpdate(tx, replies.stream().map(completed -> completed.claimed().id()).toList())
                    .stream()
                    .collect(Collectors.toMap(locked -> locked.payment().order().id(), Function.identity()));
            List<Change> changes = new ArrayList<>();
            List<SavedDecision> saved = new ArrayList<>();
            for (CompletedRequest completed : replies) {
                PaymentId id = completed.claimed().id();
                LockedPayment<Payment> locked = Objects.requireNonNull(payment.get(id));
                String said = completed.contradiction(locked.payment());
                if (said != null) {
                    paymentRepository.insertContradiction(tx, id, said);
                    saved.add(new SavedDecision(id, new Decision.ManualReview("is %s, and the bank says %s".formatted(locked.payment().status(), said))));
                }
                // As long as the claim is ours, nobody else has saved a reply. A customer can have asked for a cancellation.
                Decision.PaymentUpdate decision = locked.decide(completed, policy);
                if (decision == null) {
                    continue;
                }
                Change change = new Change(locked, decision, null);
                changes.add(change);
                // The next reply about the same payment is compared with what this one changed.
                payment.put(id, change.after());
            }
            saved.addAll(savePayments(tx, changes));
            tx.afterCommit(() -> saved.forEach(paymentLog::log));
        });
    }

    private List<SavedDecision> savePayments(DbTransaction tx, List<Change> changes) {
        paymentRepository.updateAll(tx, changes);
        return changes.stream().map(change -> change.saved(policy)).toList();
    }

    @Override
    public List<SavedDecision> apply(DbTransaction tx, BankMessage message) {
        PaymentId id = message.paymentId();
        LockedPayment<Payment> locked = paymentRepository.findAllForUpdate(tx, List.of(id)).stream().findFirst().orElse(null);
        if (locked == null) {
            return List.of(new SavedDecision(id, new Decision.ManualReview("is not here, and the bank reports about it")));
        }
        Decision decision = message.decide(locked.payment(), locked.now(), policy);
        return switch (decision) {
            case Decision.NoChange _, Decision.ManualReview _ -> List.of(new SavedDecision(id, decision));
            // While a call to the bank is open, its claim stays.
            case Decision.PaymentUpdate update -> savePayments(tx, List.of(new Change(locked, update, locked.claimedUntil())));
            case Decision.RecordReturnedMoney returned -> {
                List<SavedDecision> saved = new ArrayList<>();
                returned.updatesToPaid().forEach(update -> saved.addAll(savePayments(tx, List.of(new Change(locked, update, null)))));
                boolean isNew = paymentRepository.insertReturn(tx, locked, returned.reasonCode());
                saved.add(new SavedDecision(id, isNew ? returned : new Decision.ManualReview("got its money back twice")));
                yield saved;
            }
        };
    }
}
