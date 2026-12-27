package com.example.bankproxy.repositories.payment;

import com.example.bankproxy.models.payment.Payment;
import com.example.bankproxy.models.payment.PaymentId;
import com.example.transfers.database.DbTransaction;
import java.util.List;

public interface PaymentRepository {

    /** Lets a worker send it at once. False, and nothing is saved, when there is a payment with this id already. */
    boolean insert(DbTransaction tx, Payment.Pending payment);

    /** The ones that exist, in any order. */
    List<Payment> findAll(List<PaymentId> ids);

    /** Writes a small message to the log of PostgreSQL. So the commit waits until the standby has everything that was read. */
    void insertMark(DbTransaction tx);
}
