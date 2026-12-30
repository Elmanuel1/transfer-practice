package com.example.fictionalbankproxy.clients;

import com.example.fictionalbankproxy.config.FictionalBankProperties;
import com.example.fictionalbankproxy.exception.SignatureException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * HMAC-SHA256, with one key for each direction. So nobody can change a request or a message, or use its signature for another one.
 */
@Component
@RequiredArgsConstructor
class BankSignature {

    private static final String ALGORITHM = "HmacSHA256";

    private final FictionalBankProperties properties;

    String sign(String method, String path, String body) {
        return hmac(properties.key(), String.join("\n", method, path, ""), body.getBytes(StandardCharsets.UTF_8));
    }

    /** Takes as long for a wrong signature as for a right one, so that nobody can guess it piece by piece. */
    boolean isFromBank(String signature, String time, byte[] body) {
        byte[] expected = hmac(properties.webhookKey(), time + "\n", body).getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(expected, signature.getBytes(StandardCharsets.UTF_8));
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
