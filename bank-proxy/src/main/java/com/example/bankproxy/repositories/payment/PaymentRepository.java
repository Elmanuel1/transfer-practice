package com.example.bankproxy.repositories.payment;

import com.example.bankproxy.models.payment.ClaimedPayment;
import com.example.bankproxy.models.payment.Payment;
import com.example.bankproxy.models.payment.PaymentId;
import com.example.bankproxy.models.payment.ResultCode;
import com.example.transfers.database.DbTransaction;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

public interface PaymentRepository {

    /** Lets a worker send it at once. False, and nothing is saved, when there is a payment with this id already. */
    boolean insert(DbTransaction tx, Payment.Pending payment);

    /** The ones that exist, in any order. */
    List<Payment> findAll(List<PaymentId> ids);

    /** One that is due to be sent, and that nobody else has locked. */
    Optional<LockedPayment<Payment.Pending>> findNextToSendForUpdate(DbTransaction tx);

    /** One whose status is due to be asked for, and that nobody else has locked or claimed. */
    Optional<LockedPayment<Payment.InProgress>> findNextToCheckForUpdate(DbTransaction tx);

    LockedPayment<Payment> findByIdForUpdate(DbTransaction tx, PaymentId id);

    void updateClaim(DbTransaction tx, LockedPayment<?> locked, ClaimedPayment claimed);

    /** Ends the claim, so another instance can take the payment when its next check is due. */
    void updateNextCheck(DbTransaction tx, LockedPayment<?> locked, Payment.InProgress payment);

    void updateResult(DbTransaction tx, LockedPayment<?> locked, Payment.Final result);

    /** An answer of the bank that disagrees with the result, for a person. */
    void insertMessage(DbTransaction tx, LockedPayment<?> locked, ResultCode code);

    /** Writes a small message to the log of PostgreSQL. So the commit waits until the standby has everything that was read. */
    void insertMark(DbTransaction tx);

    /**
     * Proof that the row is locked until the transaction ends: only the repository makes one. All times come from the clock of
     * the database, because the clocks of two instances can disagree.
     */
    final class LockedPayment<P extends Payment> {

        private final P payment;
        private final Instant now;
        private final @Nullable Instant claimedUntil;

        LockedPayment(P payment, Instant now, @Nullable Instant claimedUntil) {
            this.payment = payment;
            this.now = now;
            this.claimedUntil = claimedUntil;
        }

        public P payment() {
            return payment;
        }

        /** The start of the transaction. */
        public Instant now() {
            return now;
        }

        /** False once somebody else took the payment after this claim ran out, or gave it a result. */
        public boolean isClaimedBy(ClaimedPayment claimed) {
            return claimed.claimedUntil().equals(claimedUntil);
        }
    }
}
