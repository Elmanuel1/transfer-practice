package com.example.bankproxy.clients;

import java.util.Map;

/** An HTTP request to the bank. The path is added to the address of the bank, and the body can be empty. */
public record BankRequest(String method, String path, Map<String, String> headers, String body) {

    /** Personal details and signatures must not reach a log. */
    @Override
    public String toString() {
        return "BankRequest[" + method + "]";
    }
}
