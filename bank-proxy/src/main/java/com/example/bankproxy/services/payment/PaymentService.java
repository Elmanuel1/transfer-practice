package com.example.bankproxy.services.payment;

import com.example.bankproxy.clients.SavedSend;
import com.example.bankproxy.models.payment.ClaimedPayment;
import com.example.bankproxy.models.payment.Payment;
import com.example.bankproxy.models.payment.PaymentId;
import com.example.bankproxy.models.payment.PaymentOrder;
import java.util.List;
import java.util.Optional;

public interface PaymentService {

    /** Saves the payment once, whatever is repeated, and returns it as it is now. It does not wait for the bank. */
    Payment save(PaymentOrder order);

    /** The ones that exist, in any order. */
    List<Payment> findAll(List<PaymentId> ids);

    /** Takes a payment that the bank does not have yet, and saves that it is sent now. Empty when none is due. */
    Optional<SavedSend> saveNextSend();

    /** Gives the payment to the bank, and saves what the bank says. */
    void send(SavedSend send);

    /** Takes a payment whose status is due to be asked for. Empty when there is none. */
    Optional<ClaimedPayment> claimNextStatusCheck();

    /** Asks the bank for the status and saves it. When the bank does not have the payment, it is sent again. */
    void checkStatus(ClaimedPayment claimed);
}
