package com.example.bankproxy.repositories.payment;

import com.example.bankproxy.models.payment.CompletedRequest;
import com.example.bankproxy.models.payment.ClaimedPayment;
import com.example.bankproxy.models.payment.Decision;
import com.example.bankproxy.models.payment.NextCall;
import com.example.bankproxy.models.payment.Payment;
import com.example.bankproxy.models.payment.PaymentId;
import com.example.bankproxy.models.payment.RetryPolicy;
import com.example.bankproxy.models.payment.SavedDecision;
import com.example.transfers.database.DbTransaction;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

public interface PaymentRepository {

    /**
     * Its first call to the bank is due at once: the send, or the status request when it has no instruction. False, and
     * nothing is saved, when there is a payment with this id already.
     */
    boolean insert(DbTransaction tx, Payment.Pending payment);

    /** The ones that exist, in any order. The end of the transaction waits until the standby has them too. */
    List<Payment> findAll(DbTransaction tx, List<PaymentId> ids);

    /** When the oldest payment without a result came. */
    Optional<Instant> findOldestOpen();

    /**
     * Picks those that are due to be sent and that no other instance has locked or claimed, and saves them as sent and claimed. A
     * repeat is picked only until the "not found" that led to it is too old.
     */
    List<ClaimedPayment<Payment.InProgress>> claimPaymentsToSend(DbTransaction tx, int limit, RetryPolicy policy, Duration claimFor);

    /** Lets the bank be asked again before a repeat whose "not found" is too old to send on. */
    void updateLateRepeatsToCheck(DbTransaction tx, RetryPolicy policy);

    /** Returns one that was never sent, that is due for at least this long, that nobody has locked, and that has no cancellation request. */
    Optional<LockedPayment<Payment.Pending>> findNextToSendSkipLocked(DbTransaction tx, Duration dueFor);

    /** Picks and claims those whose next call is a status check or a cancellation request and is due, and that no other instance has locked or claimed. */
    List<ClaimedPayment<Payment.Open>> claimPaymentsToAskAbout(DbTransaction tx, NextCall.Kind kind, int limit, Duration claimFor);

    /** Returns the ones that exist, because a bank can name any. */
    List<LockedPayment<Payment>> findAllForUpdate(DbTransaction tx, List<PaymentId> ids);

    /** Saves the payments and their cancellation requests. */
    void updateAll(DbTransaction tx, List<Change> changes);

    /** Saves the code of an answer that cannot be true together with what is saved. */
    void insertContradiction(DbTransaction tx, PaymentId id, String code);

    /** Changes the payment too, which tells the transfer side. False, and nothing is saved, when its money came back before. */
    boolean insertReturn(DbTransaction tx, LockedPayment<?> locked, @Nullable String reasonCode);

    /** Without a claim, another instance can take the payment when its next call is due. */
    record Change(LockedPayment<?> locked, Decision.PaymentUpdate decision, @Nullable Instant claimedUntil) {

        /** Returns the decision for the log, once it is saved. */
        public SavedDecision saved(RetryPolicy policy) {
            return new SavedDecision(locked.payment.order().id(), decision, locked.overdueSince(policy));
        }

        /** Returns the payment as it is once this is saved, still locked. */
        public LockedPayment<Payment> after() {
            return new LockedPayment<>(decision.payment(), locked.now, claimedUntil);
        }
    }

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

        public @Nullable Instant claimedUntil() {
            return claimedUntil;
        }

        /** Returns since when the payment has no result, when it passed a limit just now. */
        public @Nullable Instant overdueSince(RetryPolicy policy) {
            return payment instanceof Payment.Open open && open.isOverdue(now, policy) ? open.openSince() : null;
        }

        /** Null once somebody else took the payment after this claim ran out, or gave it a result. */
        public Decision.@Nullable PaymentUpdate decide(CompletedRequest completed, RetryPolicy policy) {
            return completed.claimed().claimedUntil().equals(claimedUntil) && payment instanceof Payment.Open open
                    ? completed.decide(open, now, policy)
                    : null;
        }
    }
}
