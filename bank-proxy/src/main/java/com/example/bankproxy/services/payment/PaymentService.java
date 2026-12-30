package com.example.bankproxy.services.payment;

import com.example.bankproxy.clients.SavedSend;
import com.example.bankproxy.models.message.BankMessage;
import com.example.bankproxy.models.payment.CancelledBy;
import com.example.bankproxy.models.payment.ClaimedPayment;
import com.example.bankproxy.models.payment.Payment;
import com.example.bankproxy.models.payment.PaymentId;
import com.example.bankproxy.models.payment.PaymentOrder;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface PaymentService {

    /** Saves the payment once, whatever is repeated, and returns it as it is now. It does not wait for the bank. */
    Payment save(PaymentOrder order);

    /** The ones that exist, in any order. */
    List<Payment> findAll(List<PaymentId> ids);

    /** Takes a payment that the bank does not have yet, and saves that it is sent now. Empty when none is due, or the bank is down. */
    Optional<SavedSend> saveNextSend();

    /**
     * While the bank is down, stops a payment that has waited too long to be sent. The bank is asked about it once it is back. False
     * when there is none.
     */
    boolean stopNextUnsent();

    /** When the oldest payment without a result came. */
    Optional<Instant> findOldestOpen();

    /** Gives the payment to the bank, and saves what the bank says. */
    void send(SavedSend send);

    /** Takes a payment that the bank is due to be asked about. Empty when there is none, or the bank is down. */
    Optional<ClaimedPayment<Payment.Open>> claimNextQuestion();

    /** Asks the bank for the status, or for a cancellation, and saves the answer. A payment that the bank does not have can be sent again. */
    void ask(ClaimedPayment<Payment.Open> claimed);

    /**
     * Stops a payment that was not sent, also when it comes later. For one that was sent, only a customer's request makes the bank
     * get one.
     */
    Payment requestCancellation(PaymentOrder order, CancelledBy requestedBy);

    /** Saves what the bank reports by itself, and what follows from it. The same message again changes nothing. */
    void receive(BankMessage message);
}
