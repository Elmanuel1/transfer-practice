package com.example.bankproxy.clients;

import com.example.bankproxy.config.BankProxyProperties;
import com.example.bankproxy.exception.InvalidMessageException;
import com.example.bankproxy.exception.InvalidSignatureException;
import com.example.bankproxy.exception.MessageTooLargeException;
import com.example.bankproxy.models.message.BankMessage;
import com.example.bankproxy.models.message.BankMessage.CancellationReport;
import com.example.bankproxy.models.message.BankMessage.Content;
import com.example.bankproxy.models.message.BankMessage.ReturnReport;
import com.example.bankproxy.models.message.BankMessage.StatusReport;
import com.example.bankproxy.models.payment.BankCancellationStatus;
import com.example.bankproxy.models.payment.CancellationReply;
import com.example.bankproxy.models.payment.PaymentId;
import com.example.bankproxy.models.payment.SendReply;
import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.time.Instant;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;

/** Lets only messages through that the bank signed a short time ago. Nothing in a message is read before that is sure. */
@Component
@RequiredArgsConstructor
public class BankMessageReader {

    private static final int LONGEST_BODY = 64 * 1024;
    /** What the table can save, without anything that could begin a new line in the log. */
    private static final Pattern MESSAGE_ID = Pattern.compile("[!-~]{1,255}");

    private static final Pattern PAYMENT_ID = Pattern.compile("[!-~]{1,64}");

    private final BankTranslator translator;
    private final BankProxyProperties properties;

    public BankMessage read(HttpHeaders headers, InputStream stream) throws IOException {
        byte[] body = stream.readNBytes(LONGEST_BODY + 1);
        if (body.length > LONGEST_BODY) {
            throw new MessageTooLargeException(LONGEST_BODY);
        }
        Duration age = Duration.between(translator.verify(headers, body), Instant.now());
        if (age.abs().compareTo(properties.messageValidFor()) > 0) {
            throw new InvalidSignatureException();
        }
        BankMessage message = translator.readMessage(body);
        PaymentId id = message.paymentId();
        if (!MESSAGE_ID.matcher(message.id()).matches() || !PAYMENT_ID.matcher(id.value()).matches()) {
            throw new InvalidMessageException();
        }
        Content content =
                switch (message.content()) {
                    case StatusReport(SendReply.UnknownCode unknown) -> {
                        BankCode.logUnknown(id, unknown.code());
                        yield message.content();
                    }
                    case CancellationReport(CancellationReply.UnknownCode unknown) -> {
                        BankCode.logUnknown(id, unknown.code());
                        yield message.content();
                    }
                    case CancellationReport(CancellationReply.Received(BankCancellationStatus(var code, String reason))) ->
                        new CancellationReport(CancellationReply.of(code, BankCode.knownReason(reason, id)));
                    case ReturnReport(String reason) -> new ReturnReport(BankCode.knownReason(reason, id));
                    case StatusReport _, CancellationReport _ -> message.content();
                };
        return new BankMessage(message.id(), id, BankCode.printable(message.code()), message.reference(), content);
    }
}
