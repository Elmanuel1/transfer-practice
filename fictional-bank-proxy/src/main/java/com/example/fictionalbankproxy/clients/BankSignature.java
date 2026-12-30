package com.example.fictionalbankproxy.clients;

import com.example.bankproxy.clients.BankSignatureVerifier;
import com.example.bankproxy.config.BankProxyProperties;
import com.example.fictionalbankproxy.config.FictionalBankProperties;
import com.example.fictionalbankproxy.exception.SignatureException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;

/**
 * HMAC-SHA256, with one key for each direction. So nobody can change a request or a message, or use its signature for another one.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class BankSignature implements BankSignatureVerifier {

    private static final String ALGORITHM = "HmacSHA256";

    private final FictionalBankProperties properties;
    private final BankProxyProperties proxyProperties;

    String sign(String method, String path, String body) {
        return hmac(properties.key(), String.join("\n", method, path, ""), body.getBytes(StandardCharsets.UTF_8));
    }

    @Override
    public boolean isValid(HttpHeaders headers, byte[] body) {
        String time = headers.getFirst("X-Signature-Time");
        String signature = headers.getFirst("X-Signature");
        if (time == null || signature == null) {
            return false;
        }
        byte[] expected = hmac(properties.webhookKey(), time + "\n", body).getBytes(StandardCharsets.UTF_8);
        // Takes as long for a wrong signature as for a right one, so that nobody can guess it piece by piece.
        if (!MessageDigest.isEqual(expected, signature.getBytes(StandardCharsets.UTF_8))) {
            return false;
        }
        try {
            Duration age = Duration.between(Instant.ofEpochSecond(Long.parseLong(time)), Instant.now());
            return age.abs().compareTo(proxyProperties.messageValidFor()) <= 0;
        } catch (NumberFormatException | DateTimeException noTime) {
            log.warn("The bank signed a message, and its time cannot be read", noTime);
            return false;
        }
    }

    private static String hmac(String key, String start, byte[] body) {
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), ALGORITHM));
            mac.update(start.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(mac.doFinal(body));
        } catch (GeneralSecurityException failed) {
            throw new SignatureException(failed);
        }
    }
}
