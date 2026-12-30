package com.example.bankproxy.clients;

import org.springframework.http.HttpHeaders;

/** Says whether a message comes from one bank, before anything in it is read. */
public interface BankSignatureVerifier {

    /** True when the bank signed exactly this message, not longer ago than the setting message-valid-for. */
    boolean isValid(HttpHeaders headers, byte[] body);
}
