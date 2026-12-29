package com.example.bankproxy.services.payment;

import com.example.bankproxy.clients.BankClient;
import com.example.bankproxy.clients.SavedSend;
import com.example.bankproxy.config.BankProxyProperties;
import com.example.bankproxy.config.PaymentLog;
import com.example.bankproxy.models.message.BankMessage;
import com.example.bankproxy.models.message.Reaction;
import com.example.bankproxy.models.payment.CancellationMessage;
import com.example.bankproxy.models.payment.CancellationReply;
import com.example.bankproxy.models.payment.CancelledBy;
import com.example.bankproxy.models.payment.ClaimedPayment;
import com.example.bankproxy.models.payment.Decision;
import com.example.bankproxy.models.payment.NextCall;
import com.example.bankproxy.models.payment.Payment;
import com.example.bankproxy.models.payment.PaymentId;
import com.example.bankproxy.models.payment.PaymentOrder;
import com.example.bankproxy.models.payment.RetryPolicy;
import com.example.bankproxy.models.payment.SendReply;
import com.example.bankproxy.models.payment.StatusCheck;
import com.example.bankproxy.models.payment.StatusReply;
import com.example.bankproxy.repositories.payment.PaymentRepository;
import com.example.bankproxy.repositories.payment.PaymentRepository.LockedPayment;
import com.example.transfers.database.Committed;
import com.example.transfers.database.Database;
import com.example.transfers.database.DbTransaction;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.function.BiFunction;
import java.util.function.Function;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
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
            LockedPayment<Payment> locked = payments.findByIdForUpdate(tx, order.id());
            locked.payment().order().requireSameMoney(order);
            Payment changed = locked.payment().requestCancellation(requestedBy, locked.now(), policy);
            if (changed instanceof Payment.Open open && !open.equals(locked.payment())) {
                follow(tx, locked, new Decision.AskAgain(open), locked.claimedUntil());
                tx.afterCommit(() -> paymentLog.info(order.id()).log("The cancellation of payment {} is saved", order.id()));
            }
            return changed;
        });
    }

    @Override
    public Optional<SavedSend> saveNextSend() {
        return bank.takeWork(() -> database.commit(tx -> payments.findNextToSendSkipLocked(tx, Duration.ZERO)
                        .map(locked -> claim(tx, locked, locked.payment().toInProgress(locked.now(), policy))))
                .map(SavedSend::new));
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
                        follow(tx, locked, new Decision.AskAgain(stopped), null);
                    });
                    return next.isPresent();
                });
    }

    @Override
    public Optional<ClaimedPayment<Payment.Open>> claimNextQuestion() {
        return bank.takeWork(() -> database.inTransaction((DbTransaction tx) -> payments.updateNextToAskSkipLocked(tx, claimFor)));
    }

    @Override
    public void send(SavedSend send) {
        ClaimedPayment<Payment.InProgress> claimed = send.claimed();
        SendReply reply = bank.send(send);
        saveAnswer(claimed, payment -> payment.contradiction(reply.result()), (payment, now) -> inProgress(payment).decide(reply, now));
    }

    @Override
    public void ask(ClaimedPayment<Payment.Open> claimed) {
        Payment.Open payment = claimed.payment();
        CancellationMessage message = payment.cancellation() == null ? null : payment.cancellation().state().message();
        if (payment.nextCall().kind() == NextCall.Kind.REQUEST_CANCELLATION && message != null) {
            paymentLog.info(claimed.id()).log("The bank is asked to cancel payment {}, request {}", claimed.id(), message.number());
            CancellationReply reply = bank.requestCancellation(payment.order(), message);
            saveAnswer(claimed, locked -> reply.contradiction(locked.cancellation(), message), (locked, now) -> claimed.decide(inProgress(locked), reply, now));
            return;
        }
        StatusReply reply = bank.findStatus(payment.order());
        StatusCheck check = StatusCheck.of(claimed, reply, policy);
        saveAnswer(claimed, locked -> locked.contradiction(reply.result()), (locked, now) -> claimed.decide(locked, check, now, policy))
                .map(SavedSend::new)
                .ifPresent(this::send);
    }

    // Only one in progress is sent or cancelled at the bank, and as long as the claim is ours it stays that.
    private static Payment.InProgress inProgress(Payment.Open payment) {
        return (Payment.InProgress) payment;
    }

    // The table keeps microseconds, and the claim is compared with what it has.
    private <P extends Payment.Open> ClaimedPayment<P> claim(DbTransaction tx, LockedPayment<?> locked, P payment) {
        Instant claimedUntil = locked.now().plus(claimFor).truncatedTo(ChronoUnit.MICROS);
        payments.updateOpen(tx, locked, payment, claimedUntil);
        return new ClaimedPayment<>(payment, locked.now(), claimedUntil);
    }

    /** Returns the payment when it has to be sent again. That send is then saved. */
    private Optional<Committed<ClaimedPayment<Payment.InProgress>>> saveAnswer(
            ClaimedPayment<?> claimed, Function<Payment, @Nullable String> contradiction, BiFunction<Payment.Open, Instant, Decision> decide) {
        return database.commit(tx -> {
            LockedPayment<Payment> locked = payments.findByIdForUpdate(tx, claimed.id());
            String said = contradiction.apply(locked.payment());
            if (said != null) {
                payments.insertMessage(tx, null, claimed.id(), said);
                tx.afterCommit(() -> paymentLog.rejectAnswer(claimed.id(), "is %s, and the bank says %s".formatted(locked.payment().status(), said)));
            }
            // As long as the claim is ours, nobody else has saved an answer. A customer can have asked for a cancellation.
            Payment.Open open = locked.openFor(claimed);
            if (open == null) {
                return Optional.empty();
            }
            Decision decision = decide.apply(open, locked.now());
            if (decision instanceof Decision.SendAgain again) {
                tx.afterCommit(() -> paymentLog.follow(locked.payment(), again, locked.now(), policy));
                return Optional.of(claim(tx, locked, again.payment()));
            }
            follow(tx, locked, decision, null);
            return Optional.empty();
        });
    }

    private void follow(DbTransaction tx, LockedPayment<?> locked, Decision decision, @Nullable Instant claimedUntil) {
        switch (decision.payment()) {
            case Payment.Final result -> payments.updateResult(tx, locked, result);
            case Payment.Open open -> payments.updateOpen(tx, locked, open, claimedUntil);
            case Payment.Pending _ -> throw new IllegalStateException();
        }
        tx.afterCommit(() -> paymentLog.follow(locked.payment(), decision, locked.now(), policy));
    }

    // The answer waits for the standby in any case, because the bank does not send the message again after it.
    @Override
    public void receive(BankMessage message) {
        PaymentId id = message.paymentId();
        database.inTransaction((DbTransaction tx) -> {
            if (!payments.insertMessage(tx, message.id(), id, message.code())) {
                return;
            }
            LockedPayment<Payment> locked = payments.findReportedForUpdate(tx, id).orElse(null);
            if (locked == null) {
                tx.afterCommit(() -> paymentLog.rejectAnswer(id, "is not here, and the bank reports about it"));
                return;
            }
            // While a call to the bank is open, its claim stays.
            switch (message.decide(locked.payment(), locked.now(), policy)) {
                case Reaction.Nothing _ -> tx.afterCommit(() -> log.debug("Message {} changes nothing", message.id()));
                case Reaction.CallPerson call -> tx.afterCommit(() -> paymentLog.rejectAnswer(id, call.reason()));
                case Reaction.Follow next -> follow(tx, locked, next.decision(), locked.claimedUntil());
                case Reaction.Return back -> {
                    back.decisions().forEach(decision -> follow(tx, locked, decision, null));
                    if (payments.insertReturn(tx, locked, back.reasonCode())) {
                        tx.afterCommit(() -> paymentLog.info(id).log("The money of payment {} came back", id));
                        return;
                    }
                    tx.afterCommit(() -> paymentLog.rejectAnswer(id, "got its money back twice"));
                }
            }
        });
    }
}
