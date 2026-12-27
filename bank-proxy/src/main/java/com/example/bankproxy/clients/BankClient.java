package com.example.bankproxy.clients;

import com.example.bankproxy.config.BankProxyProperties;
import com.example.bankproxy.models.payment.PaymentId;
import com.example.bankproxy.models.payment.SendReply;
import com.example.bankproxy.models.payment.StatusReply;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Optional;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpMethod;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.lang.CheckReturnValue;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/** Calls the bank. A call that fails or takes too long is an answer too: the bank may have the payment or not. */
@Slf4j
@Component
@CheckReturnValue
public class BankClient {

    private static final int LONGEST_BODY = 64 * 1024;
    private static final int LONGEST_CODE = 40;

    private final BankTranslator translator;
    private final RestClient http;
    private final Duration sendValidFor;

    public BankClient(BankTranslator translator, BankProxyProperties properties) {
        this.translator = translator;
        sendValidFor = properties.sendValidFor();
        JdkClientHttpRequestFactory requests = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(properties.connectTimeout())
                .build());
        requests.setReadTimeout(properties.answerTimeout());
        http = RestClient.builder()
                .baseUrl(properties.url())
                .requestFactory(requests)
                .build();
    }

    public SendReply send(SavedSend send) {
        SendReply reply = send.use(sendValidFor)
                .flatMap(order -> call(order.id(), translator.toSend(order)))
                .map(translator::readSendReply)
                .orElseGet(SendReply.NoAnswer::new);
        if (reply instanceof SendReply.UnknownCode unknown) {
            logUnknownCode(send.claimed().id(), unknown.code());
        }
        return reply;
    }

    public StatusReply findStatus(PaymentId id) {
        StatusReply reply = call(id, translator.toStatusRequest(id))
                .map(translator::readStatusReply)
                .orElseGet(StatusReply.NoAnswer::new);
        if (reply instanceof StatusReply.UnknownCode unknown) {
            logUnknownCode(id, unknown.code());
        }
        return reply;
    }

    private Optional<BankResponse> call(PaymentId id, BankRequest request) {
        try {
            BankResponse response = http.method(HttpMethod.valueOf(request.method()))
                    .uri(request.path())
                    .headers(headers -> request.headers().forEach(headers::set))
                    .body(request.body() == null ? "" : request.body())
                    .exchangeForRequiredValue((sent, received) -> new BankResponse(
                            received.getStatusCode().value(),
                            new String(received.getBody().readNBytes(LONGEST_BODY), StandardCharsets.UTF_8)));
            PaymentId named = translator.readPaymentId(response);
            if (named != null && !named.equals(id)) {
                log.atError().addKeyValue("transfer_id", id.value()).log("The bank was asked about payment {} and answered about another one, so the answer does not count", id);
                return Optional.empty();
            }
            return Optional.of(response);
        } catch (RestClientException failed) {
            log.atWarn().addKeyValue("transfer_id", id.value()).setCause(failed).log("No answer of the bank about payment {}", id);
            return Optional.empty();
        }
    }

    // The code is text from outside, so it can hold anything.
    private static void logUnknownCode(PaymentId id, String code) {
        String printable = code.substring(0, Math.min(code.length(), LONGEST_CODE)).replaceAll("[^A-Za-z0-9_-]", "?");
        log.atError().addKeyValue("transfer_id", id.value()).log("The bank answered with the unknown code {} about payment {}. It counts as in progress", printable, id);
    }
}
