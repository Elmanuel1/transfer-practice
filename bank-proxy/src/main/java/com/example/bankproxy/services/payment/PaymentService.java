package com.example.bankproxy.services.payment;

import com.example.bankproxy.clients.SavedSend;
import com.example.bankproxy.models.message.BankMessage;
import com.example.bankproxy.models.payment.CompletedRequest;
import com.example.bankproxy.models.payment.CancelledBy;
import com.example.bankproxy.models.payment.ClaimedPayment;
import com.example.bankproxy.models.payment.Payment;
import com.example.bankproxy.models.payment.SavedDecision;
import com.example.bankproxy.models.payment.PaymentId;
import com.example.bankproxy.models.payment.PaymentOrder;
import com.example.transfers.database.DbTransaction;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface PaymentService {

    /** Saves the payment once, whatever is repeated, and returns it as it is now. It does not wait for the bank. */
    Payment save(PaymentOrder order);

    /** The ones that exist, in any order. */
    List<Payment> findAll(List<PaymentId> ids);

    /** Takes payments that are due to be sent, for the first time or again, and saves that they are sent now. */
    List<SavedSend> saveNextSends(int limit);

    /**
     * While the bank is down, stops a payment that has waited too long to be sent. The bank is asked about it once it is back. False
     * when there is none.
     */
    boolean stopNextUnsent();

    /** Lets the bank be asked again about payments whose repeat waited too long, because its answer can be wrong by now. True when there can be more. */
    boolean checkNextLateRepeats(int limit);

    /** When the oldest payment without a result came. */
    Optional<Instant> findOldestOpen();

    /** Gives the payment to the bank, and returns its reply. */
    CompletedRequest send(SavedSend send);

    List<ClaimedPayment<Payment.Open>> claimNextChecks(int limit);

    /** Asks the bank for the status, and returns its reply. */
    CompletedRequest check(ClaimedPayment<Payment.Open> claimed);

    List<ClaimedPayment<Payment.Open>> claimNextCancellations(int limit);

    /** Asks the bank to cancel the payment, and returns its reply. */
    CompletedRequest cancel(ClaimedPayment<Payment.Open> claimed);

    /** Saves the replies together, with what each payment needs next. */
    void saveReplies(List<CompletedRequest> replies);

    /**
     * Stops a payment that was not sent, also when it comes later. For one that was sent, only a customer's request makes the bank
     * get one.
     */
    Payment requestCancellation(PaymentOrder order, CancelledBy requestedBy);

    /** Decides what the message means for its payment, saves that in the transaction that marks the message as processed, and returns it. */
    List<SavedDecision> apply(DbTransaction tx, BankMessage message);
}
