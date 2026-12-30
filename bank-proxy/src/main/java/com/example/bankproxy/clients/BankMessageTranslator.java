package com.example.bankproxy.clients;

import com.example.bankproxy.models.message.BankMessage;

/** Reads the messages that one bank sends without being asked. */
public interface BankMessageTranslator {

    /** Throws InvalidMessageException when it cannot read the message. */
    BankMessage readMessage(byte[] body);
}
