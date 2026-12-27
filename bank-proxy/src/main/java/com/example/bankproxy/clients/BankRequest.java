package com.example.bankproxy.clients;

import java.util.Map;
import org.jspecify.annotations.Nullable;

/** An HTTP request to the bank. The path is added to the address of the bank. */
public record BankRequest(String method, String path, Map<String, String> headers, @Nullable String body) {

    /** Personal details and signatures must not reach a log. */
    @Override
    public String toString() {
        return "BankRequest[" + method + "]";
    }
}
