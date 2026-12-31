package com.example.fictionalbankproxy.clients;

import com.example.bankproxy.clients.BankMessageTranslator;
import com.example.bankproxy.exception.InvalidMessageException;
import com.example.bankproxy.models.message.BankMessage;
import com.example.bankproxy.models.message.BankMessage.CancellationReport;
import com.example.bankproxy.models.message.BankMessage.ReturnReport;
import com.example.bankproxy.models.message.BankMessage.StatusReport;
import com.example.bankproxy.models.payment.PaymentId;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/** Reads the JSON messages that the fictional bank signs and sends by itself. */
@Component
@RequiredArgsConstructor
class BankMessageMapper implements BankMessageTranslator {

    private final JsonMapper json;

    /** The bank says in the type which of its messages this is, and in the answer the same as in the response to a request. */
    record MessageBody(@Nullable String messageId, @Nullable String type, @Nullable StatusBody answer) {}

    @Override
    public BankMessage readMessage(byte[] body) {
        try {
            MessageBody message = json.readValue(body, MessageBody.class);
            StatusBody answer = Objects.requireNonNull(message.answer());
            String status = Objects.requireNonNull(answer.status());
            return new BankMessage(
                    Objects.requireNonNull(message.messageId()),
                    new PaymentId(Objects.requireNonNull(answer.paymentId())),
                    status,
                    answer.toReference(),
                    switch (Objects.requireNonNull(message.type())) {
                        case "STATUS" -> new StatusReport(answer.toSendReply());
                        case "CANCELLATION" -> new CancellationReport(answer.toCancellationReply());
                        case "RETURN" -> new ReturnReport(answer.reasonCode());
                        default -> throw new InvalidMessageException();
                    });
        } catch (JacksonException | NullPointerException unreadable) {
            throw new InvalidMessageException(unreadable);
        }
    }
}
