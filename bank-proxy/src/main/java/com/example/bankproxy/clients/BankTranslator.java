package com.example.bankproxy.clients;

import com.example.bankproxy.models.payment.PaymentId;
import com.example.bankproxy.models.payment.PaymentOrder;
import com.example.bankproxy.models.payment.SendReply;
import com.example.bankproxy.models.payment.StatusReply;
import org.jspecify.annotations.Nullable;

/**
 * How one bank talks. This is all that the app of a bank adds, together with its settings. It calls nothing, saves nothing and
 * decides nothing. A response that it cannot read is no answer, and "not found" is only what the bank itself says about a payment.
 */
public interface BankTranslator {

    BankRequest toSend(PaymentOrder order);

    SendReply readSendReply(BankResponse response);

    BankRequest toStatusRequest(PaymentId id);

    StatusReply readStatusReply(BankResponse response);

    /** The payment that the response is about, or null when the bank does not name it. */
    @Nullable PaymentId readPaymentId(BankResponse response);
}
