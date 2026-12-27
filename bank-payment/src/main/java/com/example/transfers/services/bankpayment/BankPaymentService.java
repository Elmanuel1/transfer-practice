package com.example.transfers.services.bankpayment;

import com.example.bankclient.models.payment.PaymentAnswer;
import com.example.bankclient.models.returnedpayment.ReturnedPayment;
import com.example.transfers.exception.BankProxyDidNotAnswerException;
import com.example.transfers.models.bank.Bank;
import com.example.transfers.models.transfer.BankRequest;
import com.example.transfers.models.transfer.WaitingForBank;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Gives payments to the proxies of the banks, and saves what became of them. */
public interface BankPaymentService {

    /**
     * Gives the payment to the proxy of its bank, or asks it to cancel the payment when the customer wants that. One that has
     * waited to be sent since before the limit is left to the job, which cancels it.
     *
     * @throws BankProxyDidNotAnswerException when nobody knows whether the proxy has it
     */
    void carryOut(String transferId, Instant sendLimit, Instant now);

    /** Asks the proxy what became of the payment, and saves the answer. */
    void saveResult(String transferId, Instant now);

    /** The transfers that have waited for this bank since before that moment, ordered by id. */
    List<WaitingForBank> findWaiting(Bank bank, Instant since, String afterId, int size);

    /** Asks for each payment, cancels the ones that were not sent by the limit, and repeats what the customers cancelled. */
    Map<String, PaymentAnswer> ask(Bank bank, List<WaitingForBank> payments, Instant sendLimit);

    /** Changes the transfer as the answer says, unless another call did it already. */
    void saveAnswer(WaitingForBank asked, PaymentAnswer answer, Instant now);

    List<ReturnedPayment> findReturns(Bank bank);

    /** Saves that the money came back, and tells the proxy. False while the transfer does not know yet that it was paid. */
    boolean saveReturn(Bank bank, ReturnedPayment returned, Instant now);

    int countWaiting(BankRequest request, Instant since);

    Optional<Instant> findOldestWaitingSince(BankRequest request);
}
