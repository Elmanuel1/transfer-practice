package com.example.bankclient.exception;

import com.example.transfers.models.bank.Bank;

/** The proxy of a bank did not answer a call for a list, or for a return, or with something that this app cannot read. */
public class BankProxyFailedException extends RuntimeException {

    public BankProxyFailedException(Bank bank, Throwable cause) {
        super("The proxy of the bank " + bank + " gave no answer that this app can use", cause);
    }
}
