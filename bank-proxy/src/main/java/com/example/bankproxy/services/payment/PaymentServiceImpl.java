package com.example.bankproxy.services.payment;

import com.example.bankproxy.clients.BankClient;
import com.example.bankproxy.clients.SavedSend;
import com.example.bankproxy.config.BankProxyProperties;
import com.example.bankproxy.models.payment.ClaimedPayment;
import com.example.bankproxy.models.payment.Decision;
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
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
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
    public Optional<SavedSend> saveNextSend() {
        return database.commit(tx -> payments.findNextToSendForUpdate(tx)
                        .map(locked -> claim(tx, locked, locked.payment().send(locked.now(), policy))))
                .map(SavedSend::new);
    }

    @Override
    public Optional<ClaimedPayment> claimNextStatusCheck() {
        return database.inTransaction((DbTransaction tx) ->
                payments.findNextToCheckForUpdate(tx).map(locked -> claim(tx, locked, locked.payment())));
    }

    @Override
    public void send(SavedSend send) {
        ClaimedPayment claimed = send.claimed();
        log.atInfo().addKeyValue("transfer_id", claimed.id().value()).log("Payment {} goes to the bank, send {}", claimed.id(), claimed.payment().count().sends());
        SendReply reply = bank.send(send);
        saveAnswer(claimed, reply.result(), locked -> claimed.payment().decide(reply, locked.now()));
    }

    @Override
    public void checkStatus(ClaimedPayment claimed) {
        StatusReply reply = bank.findStatus(claimed.id());
        StatusCheck check = StatusCheck.of(claimed, reply, policy);
        saveAnswer(claimed, reply.result(), locked -> claimed.payment().decide(check, locked.now(), policy))
                .map(SavedSend::new)
                .ifPresent(this::send);
    }

    // The table keeps microseconds, and the claim is compared with what it has.
    private ClaimedPayment claim(DbTransaction tx, LockedPayment<?> locked, Payment.InProgress payment) {
        ClaimedPayment claimed =
                new ClaimedPayment(payment, locked.now(), locked.now().plus(claimFor).truncatedTo(ChronoUnit.MICROS));
        payments.updateClaim(tx, locked, claimed);
        return claimed;
    }

    /** Returns the payment when it has to be sent again. That send is then saved. */
    private Optional<Committed<ClaimedPayment>> saveAnswer(
            ClaimedPayment claimed, @Nullable ResultCode said, Function<LockedPayment<?>, Decision> decide) {
        return database.commit(tx -> {
            LockedPayment<Payment> locked = payments.findByIdForUpdate(tx, claimed.id());
            if (said != null && locked.payment() instanceof Payment.Final result && !result.agreesWith(said)) {
                payments.insertMessage(tx, locked, said);
                log.atError()
                        .addKeyValue("transfer_id", claimed.id().value())
                        .log("The bank says {} about payment {}, which is {} already", said, claimed.id(), result.status());
            }
            // As long as the claim is ours, nobody else has changed the payment.
            if (!locked.isClaimedBy(claimed)) {
                return Optional.empty();
            }
            Decision decision = decide.apply(locked);
            if (!(decision instanceof Decision.End) && claimed.payment().isOverdue(locked.now(), policy)) {
                log.atError()
                        .addKeyValue("transfer_id", claimed.id().value())
                        .log("Payment {} has no result since {}", claimed.id(), claimed.payment().count().firstAt());
            }
            return switch (decision) {
                case Decision.SendAgain again -> Optional.of(claim(tx, locked, again.payment()));
                case Decision.AskAgain again -> {
                    payments.updateNextCheck(tx, locked, again.payment());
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
