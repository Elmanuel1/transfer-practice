package com.example.bankproxy.clients;

import com.example.bankproxy.models.payment.PaymentId;
import com.example.bankproxy.models.payment.StatusReply;

/** Asks one bank for the status of a payment. "Not found" is only what the bank itself says, never an empty page or a wrong address. */
public interface StatusRequestTranslator {

    BankRequest toRequest(PaymentId id);

    ReferencedReply<StatusReply> readReply(BankResponse response);
}
