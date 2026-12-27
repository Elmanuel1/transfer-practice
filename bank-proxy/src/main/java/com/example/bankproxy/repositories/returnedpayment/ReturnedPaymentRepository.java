package com.example.bankproxy.repositories.returnedpayment;

import com.example.bankproxy.models.payment.PaymentId;
import com.example.bankproxy.models.returnedpayment.ReturnedPayment;
import com.example.transfers.database.DbTransaction;
import java.util.List;

public interface ReturnedPaymentRepository {

    /** The oldest ones that nobody has confirmed. */
    List<ReturnedPayment> findUnconfirmed(int limit);

    /** Throws when the money of this payment did not come back. The first time stays. */
    void updateConfirmed(DbTransaction tx, PaymentId id);

    /** See PaymentRepository.insertMark. */
    void insertMark(DbTransaction tx);
}
