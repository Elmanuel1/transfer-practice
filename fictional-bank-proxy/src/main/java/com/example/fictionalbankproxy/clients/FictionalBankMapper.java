package com.example.fictionalbankproxy.clients;

import com.example.bankproxy.clients.BankRequest;
import com.example.bankproxy.clients.BankResponse;
import com.example.bankproxy.clients.ReferencedReply;
import com.example.bankproxy.config.BankProxyProperties;
import com.example.bankproxy.models.payment.BankReply;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/** What all requests to the fictional bank share: JSON, and a signature on each request. */
@Slf4j
@Component
@RequiredArgsConstructor
class FictionalBankMapper {

    private final JsonMapper json;
    private final BankSignature signature;
    private final BankProxyProperties properties;

    BankRequest toRequest(String method, String path, @Nullable Object body) {
        String written = body == null ? "" : json.writeValueAsString(body);
        // The bank checks the signature with the path that it receives, and its address can begin with one.
        String received = properties.url().getRawPath().replaceAll("/$", "") + path;
        Map<String, String> headers =
                Map.of("Content-Type", "application/json", "X-Signature", signature.sign(method, received, written));
        return new BankRequest(method, path, headers, written);
    }

    /** Gives no answer for another HTTP status than these, and for a body that is not JSON. */
    <R extends BankReply> ReferencedReply<R> readReply(BankResponse response, Set<Integer> statuses, Function<StatusBody, R> toReply) {
        try {
            StatusBody body = Objects.requireNonNullElse(json.readValue(response.body(), StatusBody.class), StatusBody.EMPTY);
            return new ReferencedReply<>(body.toReference(), toReply.apply(statuses.contains(response.status()) ? body : StatusBody.EMPTY));
        } catch (JacksonException unreadable) {
            // The text of the error can quote the bank, so only its type goes into the log.
            log.debug("A response of the bank cannot be read: {}", unreadable.getClass().getSimpleName());
            return new ReferencedReply<>(StatusBody.EMPTY.toReference(), toReply.apply(StatusBody.EMPTY));
        }
    }
}
