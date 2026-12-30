package com.example.bankproxy.repositories.payment;

import com.example.bankproxy.models.payment.PaymentId;
import com.example.transfers.database.DbTransaction;
import org.jspecify.annotations.Nullable;

/** Part of a payment, so only {@link PaymentRepository} uses it. */
interface BankMessageRepository {

    /** Returns false for a message that is saved already, and then the end of the transaction waits until the standby has it. */
    boolean insert(DbTransaction tx, @Nullable String messageId, PaymentId paymentId, String code);
}
