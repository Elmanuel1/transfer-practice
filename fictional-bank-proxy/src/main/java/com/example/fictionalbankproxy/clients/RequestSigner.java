package com.example.fictionalbankproxy.clients;

import com.example.fictionalbankproxy.config.FictionalBankProperties;
import com.example.fictionalbankproxy.exception.SignatureException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Component;

/** Signs the method, the path and the body with HMAC-SHA256, so nobody can change a request or use its signature for another. */
@Component
class RequestSigner {

    private static final String ALGORITHM = "HmacSHA256";

    private final SecretKeySpec key;

    RequestSigner(FictionalBankProperties properties) {
        key = new SecretKeySpec(properties.key().getBytes(StandardCharsets.UTF_8), ALGORITHM);
    }

    String sign(String method, String path, String body) {
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(key);
            String signed = String.join("\n", method, path, body);
            return HexFormat.of().formatHex(mac.doFinal(signed.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException failed) {
            throw new SignatureException(failed);
        }
    }
}
