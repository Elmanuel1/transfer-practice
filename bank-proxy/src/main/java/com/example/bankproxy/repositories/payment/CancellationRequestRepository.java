package com.example.bankproxy.repositories.payment;

import com.example.bankproxy.models.payment.CancellationRequest;
import com.example.bankproxy.models.payment.Payment;
import com.example.transfers.database.DbTransaction;
import java.util.Optional;

/** Part of a payment, so only {@link PaymentRepository} uses it. */
interface CancellationRequestRepository {

    /** Reads the request after the payment is locked, because a join would show it as it was before the wait for the lock. */
    Optional<CancellationRequest> findByPaymentId(String paymentId);

    /** Does nothing when the request of the payment did not change. */
    void save(DbTransaction tx, Payment before, Payment after);
}
