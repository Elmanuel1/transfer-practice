package com.example.bankproxy.services.returnedpayment;

import com.example.bankproxy.models.payment.PaymentId;
import com.example.bankproxy.models.returnedpayment.ReturnedPayment;
import java.util.List;

public interface ReturnedPaymentService {

    /** The ones that nobody has confirmed, the oldest first, and not more than one answer can hold. */
    List<ReturnedPayment> findUnconfirmed();

    /** The transfer side has saved it. */
    void confirm(PaymentId id);
}
