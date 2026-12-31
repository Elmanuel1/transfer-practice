package com.example.bankproxy.clients;

import com.example.bankproxy.models.payment.PaymentInstruction;
import com.example.bankproxy.models.payment.PaymentOrder;
import com.example.bankproxy.models.payment.SendReply;

/** Writes a payment for one bank, and reads what that bank replies to it. */
public interface CreditTransferTranslator {

    BankRequest toRequest(PaymentOrder order, PaymentInstruction instruction);

    ReferencedReply<SendReply> readReply(BankResponse response);
}
