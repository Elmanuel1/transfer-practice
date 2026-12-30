package com.example.transfers.exception;

/** The proxy may have the payment or not. The same call can be made again. */
public class BankProxyDidNotAnswerException extends RuntimeException {

    public BankProxyDidNotAnswerException(String transferId, String cause) {
        super("The proxy of the bank did not answer about transfer " + transferId + ": " + cause);
    }
}
