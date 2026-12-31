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

    /** Takes payments that are due to be sent, and saves that they are sent now. */
    List<SavedSend> saveNextSends(int limit);

    /**
     * While the bank is down, stops a payment that has waited too long to be sent. The bank is asked about it once it is back. False
     * when there is none.
     */
    boolean stopNextUnsent();

    /** When the oldest payment without a result came. */
    Optional<Instant> findOldestOpen();

    /** Gives the payment to the bank, and returns its reply. */
    CompletedRequest send(SavedSend send);

    /** Takes payments that are due for a follow-up request: for their status, or for a cancellation. */
    List<ClaimedPayment<Payment.Open>> claimNextFollowUpRequests(int limit);

    /** Sends the bank a request for the status, or for a cancellation, and returns its reply. */
    CompletedRequest sendFollowUpRequest(ClaimedPayment<Payment.Open> claimed);

    /** Saves the replies together, and returns for each the send that has to be made at once, if there is one. */
    List<Optional<SavedSend>> saveReplies(List<CompletedRequest> replies);

    /**
     * Stops a payment that was not sent, also when it comes later. For one that was sent, only a customer's request makes the bank
     * get one.
     */
    Payment requestCancellation(PaymentOrder order, CancelledBy requestedBy);

    /** Decides what the message means for its payment, saves that in the transaction that marks the message as processed, and returns it. */
    List<SavedDecision> apply(DbTransaction tx, BankMessage message);
}
