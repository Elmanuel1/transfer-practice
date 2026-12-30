package com.example.bankproxy.repositories.payment;

import com.example.bankproxy.models.payment.CancellationRequest;
import com.example.bankproxy.models.payment.Payment;
import com.example.transfers.database.DbTransaction;
import java.util.List;
import java.util.Map;

/** Part of a payment, so only {@link PaymentRepository} uses it. */
interface CancellationRequestRepository {

    /**
     * Returns the requests of these payments, by the id of the payment. It is called after the payments are locked, because a join
     * would show the requests as they were before the wait for the lock.
     */
    Map<String, CancellationRequest> findAll(List<String> paymentIds);

    /** Does nothing when the request of the payment did not change. */
    void save(DbTransaction tx, Payment before, Payment after);
}
