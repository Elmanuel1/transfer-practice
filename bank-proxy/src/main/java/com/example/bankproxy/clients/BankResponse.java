package com.example.bankproxy.clients;

/** An HTTP response of the bank, complete with its body. */
public record BankResponse(int status, String body) {

    /** Personal details must not reach a log. */
    @Override
    public String toString() {
        return "BankResponse[" + status + "]";
    }
}
