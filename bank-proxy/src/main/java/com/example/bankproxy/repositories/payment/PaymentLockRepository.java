package com.example.bankproxy.repositories.payment;

import com.example.bankproxy.models.payment.ClaimedPayment;
import com.example.bankproxy.models.payment.NextCall;
import com.example.bankproxy.models.payment.Payment;
import com.example.bankproxy.models.payment.PaymentId;
import com.example.bankproxy.models.payment.RetryPolicy;
import com.example.bankproxy.repositories.payment.PaymentRepository.LockedPayment;
import com.example.transfers.database.DbTransaction;
import java.time.Duration;
import java.util.List;
import java.util.Optional;

/** Locks payments for their next call to the bank, or for a change. Part of a payment, so only {@link PaymentRepository} uses it. */
interface PaymentLockRepository {

    Optional<LockedPayment<Payment.Pending>> findNextToSendSkipLocked(DbTransaction tx, Duration dueFor);

    List<ClaimedPayment<Payment.InProgress>> claimPaymentsToSend(DbTransaction tx, int limit, RetryPolicy policy, Duration claimFor);

    void updateLateRepeatsToCheck(DbTransaction tx, RetryPolicy policy);

    List<ClaimedPayment<Payment.Open>> claimPaymentsToAskAbout(DbTransaction tx, NextCall.Kind kind, int limit, Duration claimFor);

    List<LockedPayment<Payment>> findAllForUpdate(DbTransaction tx, List<PaymentId> ids);
}
