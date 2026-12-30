package com.example.bankproxy.clients;

import com.example.bankproxy.models.message.BankMessage;
import com.example.bankproxy.models.payment.CancellationMessage;
import com.example.bankproxy.models.payment.CancellationReply;
import com.example.bankproxy.models.payment.OriginalTransactionReference;
import com.example.bankproxy.models.payment.PaymentId;
import com.example.bankproxy.models.payment.PaymentInstruction;
import com.example.bankproxy.models.payment.PaymentOrder;
import com.example.bankproxy.models.payment.SendReply;
import com.example.bankproxy.models.payment.StatusReply;
import java.time.Instant;
import org.springframework.http.HttpHeaders;

/**
 * How one bank talks: all that the app of a bank adds, together with its settings. A response that it cannot read is no answer, and
 * "not found" is only what the bank itself says about a payment.
 */
public interface BankTranslator {

    BankRequest toSend(PaymentOrder order, PaymentInstruction instruction);

    SendReply readSendReply(BankResponse response);

    BankRequest toStatusRequest(PaymentId id);

    StatusReply readStatusReply(BankResponse response);

    /** The bank gets the same message again when it did not answer, so its id has to be in there. */
    BankRequest toCancellationRequest(PaymentOrder order, CancellationMessage message);

    CancellationReply readCancellationReply(BankResponse response);

    OriginalTransactionReference readOriginalTransaction(BankResponse response);

    /** Returns when the bank signed the message. Throws InvalidSignatureException when the bank did not sign exactly this. */
    Instant verify(HttpHeaders headers, byte[] body);

    /** Throws InvalidMessageException when it cannot read the message. */
    BankMessage readMessage(byte[] body);
}
