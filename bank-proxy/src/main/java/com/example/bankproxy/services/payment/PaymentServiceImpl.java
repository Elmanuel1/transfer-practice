package com.example.bankproxy.services.payment;

import com.example.bankproxy.clients.BankClient;
import com.example.bankproxy.clients.SavedSend;
import com.example.bankproxy.config.BankProxyProperties;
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
import com.example.transfers.database.StandbyMark;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.function.BiFunction;
import java.util.function.Function;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.slf4j.spi.LoggingEventBuilder;
import org.springframework.stereotype.Service;

@Slf4j
@Service
class PaymentServiceImpl implements PaymentService {

    private final Database database;
    private final PaymentRepository payments;
    private final StandbyMark mark;
    private final BankClient bank;
    private final RetryPolicy policy;
    private final Duration claimFor;

    PaymentServiceImpl(
            Database database, PaymentRepository payments, StandbyMark mark, BankClient bank, BankProxyProperties properties) {
        this.database = database;
        this.payments = payments;
        this.mark = mark;
        this.bank = bank;
        policy = properties.retryPolicy();
        claimFor = properties.claimFor();
    }

    @Override
    public Payment save(PaymentOrder order) {
        Payment.Pending payment = new Payment.Pending(order);
        boolean isNew = database.inTransaction((DbTransaction tx) -> payments.insert(tx, payment));
        if (isNew) {
            info(order.id()).log("Payment {} of {} {} is saved", order.id(), order.amount(), order.currency());
            return payment;
        }
        Payment existing = findAll(List.of(order.id())).getFirst();
        existing.order().requireSameMoney(order);
        return existing;
    }

    // After a restart, PostgreSQL shows a commit that the standby does not have yet. So a read waits for the standby too.
    @Override
    public List<Payment> findAll(List<PaymentId> ids) {
        return database.inTransaction(tx -> {
            List<Payment> found = payments.findAll(ids);
            mark.insert(tx);
            return found;
        });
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
                payments.updateOpen(tx, locked, open, locked.claimedUntil());
                info(order.id()).log("The cancellation of payment {} is saved", order.id());
            }
            return changed;
        });
    }

    @Override
    public Optional<SavedSend> saveNextSend() {
        return database.commit(tx -> payments.findNextToSendForUpdate(tx)
                        .map(locked -> claim(tx, locked, locked.payment().send(locked.now(), policy))))
                .map(SavedSend::new);
    }

    @Override
    public Optional<ClaimedPayment<Payment.Open>> claimNextQuestion() {
        return database.inTransaction((DbTransaction tx) ->
                payments.findNextToAskForUpdate(tx).map(locked -> claim(tx, locked, locked.payment())));
    }

    @Override
    public void send(SavedSend send) {
        ClaimedPayment<Payment.InProgress> claimed = send.claimed();
        info(claimed.id()).log("Payment {} goes to the bank, send {}", claimed.id(), claimed.payment().count().sends());
        SendReply reply = bank.send(send);
        saveAnswer(claimed, payment -> payment.contradiction(reply.result()), (payment, now) -> inProgress(payment).decide(reply, now));
    }

    @Override
    public void ask(ClaimedPayment<Payment.Open> claimed) {
        Payment.Open payment = claimed.payment();
        CancellationMessage message = payment.cancellation() == null ? null : payment.cancellation().state().message();
        if (payment.nextCall().kind() == NextCall.Kind.REQUEST_CANCELLATION && message != null) {
            info(claimed.id()).log("The bank is asked to cancel payment {}, request {}", claimed.id(), message.number());
            CancellationReply reply = bank.requestCancellation(payment.order(), message);
            saveAnswer(claimed, locked -> reply.contradiction(locked.cancellation(), message), (locked, now) -> inProgress(locked).decide(reply, now));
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
                callPerson(claimed.id(), "is %s, and the bank says %s".formatted(locked.payment().status(), said));
            }
            // As long as the claim is ours, nobody else has saved an answer. A customer can have asked for a cancellation.
            Payment.Open open = locked.openFor(claimed);
            if (open == null) {
                return Optional.empty();
            }
            Decision decision = decide.apply(open, locked.now());
            if (!(decision instanceof Decision.End) && claimed.payment().isOverdue(locked.now(), policy)) {
                callPerson(claimed.id(), "has no result since " + claimed.payment().openSince());
            }
            if (decision instanceof Decision.SendAgain again) {
                return Optional.of(claim(tx, locked, again.payment()));
            }
            follow(tx, locked, decision, null);
            return Optional.empty();
        });
    }

    private void follow(DbTransaction tx, LockedPayment<?> locked, Decision decision, @Nullable Instant claimedUntil) {
        PaymentId id = locked.payment().order().id();
        switch (decision.payment()) {
            case Payment.Final result -> {
                payments.updateResult(tx, locked, result);
                info(id).log("Payment {} is {}", id, result.status());
            }
            case Payment.Open open -> payments.updateOpen(tx, locked, open, claimedUntil);
            case Payment.Pending _ -> throw new IllegalStateException();
        }
        if (decision instanceof Decision.CallPerson call) {
            callPerson(id, call.reason());
        }
    }

    // The answer waits for the standby in any case, because the bank does not send the message again after it.
    @Override
    public void receive(BankMessage message) {
        PaymentId id = message.paymentId();
        database.inTransaction((DbTransaction tx) -> {
            if (!payments.insertMessage(tx, message.id(), id, message.code())) {
                mark.insert(tx);
                return;
            }
            LockedPayment<Payment> locked = payments.findReportedForUpdate(tx, id).orElse(null);
            if (locked == null) {
                callPerson(id, "is not here, and the bank reports about it");
                return;
            }
            // While a call to the bank is open, its claim stays.
            switch (message.decide(locked.payment(), locked.now(), policy)) {
                case Reaction.Nothing _ -> log.debug("Message {} changes nothing", message.id());
                case Reaction.CallPerson call -> callPerson(id, call.reason());
                case Reaction.Follow next -> follow(tx, locked, next.decision(), locked.claimedUntil());
                case Reaction.Return back -> {
                    back.decisions().forEach(decision -> follow(tx, locked, decision, null));
                    if (payments.insertReturn(tx, locked, back.reasonCode())) {
                        info(id).log("The money of payment {} came back", id);
                        return;
                    }
                    callPerson(id, "got its money back twice");
                }
            }
        });
    }

    private static LoggingEventBuilder info(PaymentId id) {
        return log.atInfo().addKeyValue("transfer_id", id.value());
    }

    private static void callPerson(PaymentId id, String reason) {
        log.atError().addKeyValue("transfer_id", id.value()).log("Payment {} {}", id, reason);
    }
}
