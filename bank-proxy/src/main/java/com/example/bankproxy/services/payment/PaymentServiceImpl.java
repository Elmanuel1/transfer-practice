package com.example.bankproxy.services.payment;

import com.example.bankproxy.clients.BankClient;
import com.example.bankproxy.clients.SavedSend;
import com.example.bankproxy.config.BankProxyProperties;
import com.example.bankproxy.models.payment.CancellationMessage;
import com.example.bankproxy.models.payment.CancellationReply;
import com.example.bankproxy.models.payment.CancelledBy;
import com.example.bankproxy.models.payment.ClaimedPayment;
import com.example.bankproxy.models.payment.Decision;
import com.example.bankproxy.models.payment.NextCall;
import com.example.bankproxy.models.payment.Payment;
import com.example.bankproxy.models.payment.PaymentId;
import com.example.bankproxy.models.payment.PaymentOrder;
import com.example.bankproxy.models.payment.ResultCode;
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
import java.util.Objects;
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
    private final RetryPolicy policy;
    private final Duration claimFor;

    PaymentServiceImpl(Database database, PaymentRepository payments, BankClient bank, BankProxyProperties properties) {
        this.database = database;
        this.payments = payments;
        this.bank = bank;
        policy = properties.retryPolicy();
        claimFor = properties.claimFor();
    }

    @Override
    public Payment save(PaymentOrder order) {
        Payment.Pending payment = new Payment.Pending(order);
        boolean isNew = database.inTransaction((DbTransaction tx) -> payments.insert(tx, payment));
        if (isNew) {
            log.atInfo().addKeyValue("transfer_id", order.id().value()).log("Payment {} of {} {} is saved", order.id(), order.amount(), order.currency());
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
            payments.insertMark(tx);
            return found;
        });
    }

    @Override
    public Payment cancelUnsent(PaymentOrder order) {
        return change(order, locked -> switch (locked.payment()) {
            case Payment.Pending pending -> pending.requestCancellation(CancelledBy.TIME_LIMIT, locked.now());
            case Payment.Open open -> open;
            case Payment.Final result -> result;
        });
    }

    @Override
    public Payment requestCancellation(PaymentOrder order) {
        return change(order, locked -> switch (locked.payment()) {
            case Payment.Pending pending -> pending.requestCancellation(CancelledBy.CUSTOMER, locked.now());
            case Payment.InProgress payment when payment.cancellation() == null ->
                payment.requestCancellation(CancelledBy.CUSTOMER, locked.now(), policy);
            case Payment.Open open -> open.cancelledByCustomer();
            case Payment.Final result -> result;
        });
    }

    // Saves a payment that is not here yet, so that it is never sent when it comes later. While a call to the bank is open, its
    // claim stays, and the request goes out after it.
    private Payment change(PaymentOrder order, Function<LockedPayment<Payment>, Payment> move) {
        return database.inTransaction((DbTransaction tx) -> {
            payments.insert(tx, new Payment.Pending(order));
            LockedPayment<Payment> locked = payments.findByIdForUpdate(tx, order.id());
            locked.payment().order().requireSameMoney(order);
            Payment changed = move.apply(locked);
            if (changed instanceof Payment.Open open && !open.equals(locked.payment())) {
                payments.updateOpen(tx, locked, open, locked.claimedUntil());
                log.atInfo().addKeyValue("transfer_id", order.id().value()).log("The cancellation of payment {} is saved", order.id());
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
        log.atInfo().addKeyValue("transfer_id", claimed.id().value()).log("Payment {} goes to the bank, send {}", claimed.id(), claimed.payment().count().sends());
        SendReply reply = bank.send(send);
        saveAnswer(claimed, reply.result(), (payment, now) -> inProgress(payment).decide(reply, now));
    }

    @Override
    public void ask(ClaimedPayment<Payment.Open> claimed) {
        Payment.Open payment = claimed.payment();
        CancellationMessage message = payment.cancellation() == null ? null : payment.cancellation().state().message();
        if (payment.nextCall().kind() == NextCall.Kind.REQUEST_CANCELLATION && message != null) {
            log.atInfo().addKeyValue("transfer_id", claimed.id().value()).log("The bank is asked to cancel payment {}, request {}", claimed.id(), message.number());
            CancellationReply reply = bank.requestCancellation(payment.order(), message);
            saveAnswer(claimed, null, (locked, now) -> inProgress(locked).decide(reply, now));
            return;
        }
        StatusReply reply = bank.findStatus(payment.order());
        StatusCheck check = StatusCheck.of(claimed, reply, policy);
        saveAnswer(claimed, reply.result(), (locked, now) -> locked.decide(check, now, policy))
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
            ClaimedPayment<?> claimed, @Nullable ResultCode said, BiFunction<Payment.Open, Instant, Decision> decide) {
        return database.commit(tx -> {
            LockedPayment<Payment> locked = payments.findByIdForUpdate(tx, claimed.id());
            if (locked.payment() instanceof Payment.Final result && result.disagreesWith(said)) {
                payments.insertMessage(tx, locked, Objects.requireNonNull(said));
                log.atError()
                        .addKeyValue("transfer_id", claimed.id().value())
                        .log("The bank says {} about payment {}, which is {} already", said, claimed.id(), result.status());
            }
            // As long as the claim is ours, nobody else has saved an answer. A customer can have asked for a cancellation.
            Payment.Open open = locked.openFor(claimed);
            if (open == null) {
                return Optional.empty();
            }
            Decision decision = decide.apply(open, locked.now());
            if (!(decision instanceof Decision.End) && claimed.payment().isOverdue(locked.now(), policy)) {
                log.atError()
                        .addKeyValue("transfer_id", claimed.id().value())
                        .log("Payment {} has no result for a long time", claimed.id());
            }
            return switch (decision) {
                case Decision.SendAgain again -> Optional.of(claim(tx, locked, again.payment()));
                case Decision.AskAgain again -> {
                    payments.updateOpen(tx, locked, again.payment(), null);
                    yield Optional.empty();
                }
                case Decision.CallPerson call -> {
                    payments.updateOpen(tx, locked, call.payment(), null);
                    log.atError()
                            .addKeyValue("transfer_id", claimed.id().value())
                            .log("Payment {} {}", claimed.id(), call.reason());
                    yield Optional.empty();
                }
                case Decision.End end -> {
                    payments.updateResult(tx, locked, end.result());
                    log.atInfo()
                            .addKeyValue("transfer_id", claimed.id().value())
                            .log("Payment {} is {}", claimed.id(), end.result().status());
                    yield Optional.empty();
                }
            };
        });
    }
}
