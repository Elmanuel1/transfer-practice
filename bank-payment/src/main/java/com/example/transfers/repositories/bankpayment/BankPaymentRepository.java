package com.example.transfers.repositories.bankpayment;

import com.example.transfers.models.bank.Bank;
import com.example.transfers.models.bankpayment.BankPayment;
import com.example.transfers.models.transfer.BankRequest;
import com.example.transfers.models.transfer.WaitingForBank;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** Reads the transfers that wait for a bank. */
public interface BankPaymentRepository {

    /** Empty when the transfer does not wait for its bank any more. */
    Optional<BankPayment> findWaitingById(String transferId);

    /** Ordered by id, so the next page begins after the last one. */
    List<WaitingForBank> findWaiting(Bank bank, Instant since, String afterId, int size);

    int countWaiting(BankRequest request, Instant since);

    Optional<Instant> findOldestWaitingSince(BankRequest request);
}
