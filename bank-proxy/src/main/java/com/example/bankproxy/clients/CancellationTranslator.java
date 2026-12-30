package com.example.bankproxy.clients;

import com.example.bankproxy.models.payment.CancellationMessage;
import com.example.bankproxy.models.payment.CancellationReply;
import com.example.bankproxy.models.payment.PaymentOrder;

/** Asks one bank to cancel a payment, and reads what that bank replies. */
public interface CancellationTranslator {

    /** Writes the id of the message too, because the bank gets the same message again when it did not answer. */
    BankRequest toRequest(PaymentOrder order, CancellationMessage message);

    ReferencedReply<CancellationReply> readReply(BankResponse response);
}
