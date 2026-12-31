package com.example.bankproxy.repositories.payment;

import com.example.transfers.database.DbTransaction;
import java.util.List;

/** Part of a payment, so only {@link PaymentRepository} uses it. */
interface PaymentChangeRepository {

    void updateAll(DbTransaction tx, List<PaymentRepository.Change> changes);
}
