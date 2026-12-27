package com.example.fictionalbankproxy.clients;

import com.example.bankproxy.clients.AnswerReference;
import com.example.bankproxy.clients.BankRequest;
import com.example.bankproxy.clients.BankResponse;
import com.example.bankproxy.clients.BankTranslator;
import com.example.bankproxy.config.BankProxyProperties;
import com.example.bankproxy.models.payment.CancellationAnswer.Code;
import com.example.bankproxy.models.payment.CancellationMessage;
import com.example.bankproxy.models.payment.CancellationReply;
import com.example.bankproxy.models.payment.PaymentId;
import com.example.bankproxy.models.payment.PaymentInstruction;
import com.example.bankproxy.models.payment.PaymentOrder;
import com.example.bankproxy.models.payment.PersonalData;
import com.example.bankproxy.models.payment.Receiver;
import com.example.bankproxy.models.payment.SendReply;
import com.example.bankproxy.models.payment.Sender;
import com.example.bankproxy.models.payment.StatusReply;
import java.math.BigDecimal;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/** Talks JSON with the fictional bank. Its codes are those of ISO 20022, and NOT_FOUND for a payment that it does not have. */
@Component
@RequiredArgsConstructor
class FictionalBankMapper implements BankTranslator {

    private static final String PAYMENTS = "/payments";
    private static final String CANCELLATION_REQUESTS = "/cancellation-requests";
    private static final int OK = 200;
    private static final int NOT_FOUND = 404;

    private final JsonMapper json;
    private final RequestSigner signer;
    private final BankProxyProperties properties;

    record PaymentBody(
            String paymentId,
            String amount,
            String currency,
            SenderBody sender,
            ReceiverBody receiver,
            @Nullable String message) {}

    record SenderBody(String name, String street, String postcode, String town, String country) {}

    record ReceiverBody(String name, String bank, String accountNumber) {}

    record CancellationBody(String cancellationRequestId, String paymentId, String amount, String currency, String reasonCode) {}

    /** The bank can leave out each of them. */
    record AnswerBody(
            @Nullable String paymentId,
            @Nullable BigDecimal amount,
            @Nullable String currency,
            @Nullable String cancellationRequestId,
            @Nullable String status,
            @Nullable String reasonCode) {}

    @Override
    public BankRequest toSend(PaymentOrder order, PaymentInstruction instruction) {
        Sender sender = instruction.sender();
        Receiver receiver = instruction.receiver();
        PersonalData message = instruction.message();
        PaymentBody body = new PaymentBody(
                order.id().value(),
                order.amount().toPlainString(),
                order.currency().name(),
                new SenderBody(
                        sender.name().value(),
                        sender.street().value(),
                        sender.postcode().value(),
                        sender.town().value(),
                        sender.country()),
                new ReceiverBody(
                        receiver.name().value(), receiver.bank(), receiver.accountNumber().value()),
                message == null ? null : message.value());
        return signed("POST", PAYMENTS, json.writeValueAsString(body));
    }

    @Override
    public BankRequest toCancellationRequest(PaymentOrder order, CancellationMessage message) {
        CancellationBody body = new CancellationBody(
                message.id().value(),
                order.id().value(),
                order.amount().toPlainString(),
                order.currency().name(),
                message.reasonCode());
        return signed("POST", CANCELLATION_REQUESTS, json.writeValueAsString(body));
    }

    @Override
    public CancellationReply readCancellationReply(BankResponse response) {
        AnswerBody answer = read(response).orElse(null);
        if (answer == null || answer.status() == null || response.status() != OK) {
            return new CancellationReply.NoAnswer();
        }
        return switch (answer.status()) {
            case "CNCL" -> CancellationReply.of(Code.CNCL, answer.reasonCode());
            case "RJCR" -> CancellationReply.of(Code.RJCR, answer.reasonCode());
            case "PDCR" -> CancellationReply.of(Code.PDCR, answer.reasonCode());
            default -> new CancellationReply.UnknownCode(answer.status());
        };
    }

    @Override
    public BankRequest toStatusRequest(PaymentId id) {
        return signed("GET", PAYMENTS + "/" + id.value(), "");
    }

    @Override
    public SendReply readSendReply(BankResponse response) {
        AnswerBody answer = read(response).orElse(null);
        if (answer == null || answer.status() == null || response.status() != OK) {
            return new SendReply.NoAnswer();
        }
        return switch (answer.status()) {
            case "ACSC" -> new SendReply.Paid();
            case "RJCT" -> new SendReply.Failed(answer.reasonCode());
            case "PDNG" -> new SendReply.InProgress();
            default -> new SendReply.UnknownCode(answer.status());
        };
    }

    // Something between us and the bank can answer with 404 too. So the bank has to say it in the body.
    @Override
    public StatusReply readStatusReply(BankResponse response) {
        AnswerBody answer = read(response).orElse(null);
        if (answer == null || answer.status() == null || (response.status() != OK && response.status() != NOT_FOUND)) {
            return new StatusReply.NoAnswer();
        }
        return switch (answer.status()) {
            case "ACSC" -> new StatusReply.Paid();
            case "RJCT" -> new StatusReply.Failed(answer.reasonCode());
            case "PDNG" -> new StatusReply.InProgress();
            case "NOT_FOUND" -> new StatusReply.NotFound();
            default -> new StatusReply.UnknownCode(answer.status());
        };
    }

    @Override
    public AnswerReference readReference(BankResponse response) {
        return read(response)
                .map(answer -> new AnswerReference(
                        answer.paymentId(), answer.amount(), answer.currency(), answer.cancellationRequestId()))
                .orElse(new AnswerReference(null, null, null, null));
    }

    private Optional<AnswerBody> read(BankResponse response) {
        try {
            return Optional.ofNullable(json.readValue(response.body(), AnswerBody.class));
        } catch (JacksonException notJson) {
            return Optional.empty();
        }
    }

    private BankRequest signed(String method, String path, String body) {
        // The bank checks the signature with the path that it receives, and its address can begin with one.
        String received = properties.url().getRawPath().replaceAll("/$", "") + path;
        Map<String, String> headers =
                Map.of("Content-Type", "application/json", "X-Signature", signer.sign(method, received, body));
        return new BankRequest(method, path, headers, body);
    }
}
