package com.example.bankclient.clients;

import com.example.bankclient.exception.BankProxyFailedException;
import com.example.bankclient.models.payment.PaymentAnswer;
import com.example.bankclient.models.payment.PaymentOrder;
import com.example.bankclient.models.returnedpayment.ReturnedPayment;
import com.example.transfers.models.bank.Bank;
import com.example.transfers.models.currency.Currency;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/** Calls the proxy of a bank over the network, so never while a database transaction is open. Each call can be repeated. */
public interface BankProxyClient {

    /** Asks once, and never throws because the proxy is down, as do the two ways to cancel. The same payment again sends nothing new. */
    PaymentAnswer send(Bank bank, PaymentOrder payment);

    /** Stops a payment that was not sent. One that was sent stays as it is. */
    PaymentAnswer cancel(Bank bank, String paymentId, BigDecimal amount, Currency currency);

    /** The customer asked for it. Stops a payment that was not sent, or asks the bank to cancel one that was. */
    PaymentAnswer requestCancellation(Bank bank, String paymentId, BigDecimal amount, Currency currency);

    /**
     * Reads at most 100 payments. Returns an answer for each id, also for one that the proxy left out.
     *
     * @throws BankProxyFailedException when the whole call gets no answer, as do the calls for returns
     */
    Map<String, PaymentAnswer> find(Bank bank, List<String> paymentIds);

    /** The money that came back and that nobody has confirmed yet, the oldest first, and at most 100. */
    List<ReturnedPayment> findReturns(Bank bank);

    /** Says that a return is saved here, so findReturns leaves it out from then on. */
    void confirmReturn(Bank bank, String paymentId);
}
