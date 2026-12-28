package com.example.bankproxy.repositories.payment;

import com.example.bankproxy.models.payment.CancellationRequest;
import com.example.bankproxy.models.payment.Payment;
import com.example.transfers.database.DbTransaction;
import java.util.Optional;

/** Part of a payment, so only {@link PaymentRepository} uses it. */
interface CancellationRequestRepository {

    /** Read on its own, after the payment is locked: a join would show the request as it was before the wait for the lock. */
    Optional<CancellationRequest> findByPaymentId(String paymentId);

    /** Does nothing when the request of the payment did not change. */
    void save(DbTransaction tx, Payment before, Payment after);
}
