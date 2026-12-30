package com.example.bankproxy.clients;

import org.springframework.http.HttpHeaders;

/** Says whether a message comes from one bank, before anything in it is read. */
public interface BankSignatureVerifier {

    /** Returns whether the bank signed exactly this, at a time that is at most message-valid-for before or after now. */
    boolean isValid(HttpHeaders headers, byte[] body);
}
