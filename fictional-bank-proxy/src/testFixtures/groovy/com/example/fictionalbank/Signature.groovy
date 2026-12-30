package com.example.fictionalbank

import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** Proves who sent a request, as the bank and the proxy do for each other. */
class Signature {

    static String of(String key, String... lines) {
        def mac = Mac.getInstance('HmacSHA256')
        mac.init(new SecretKeySpec(key.getBytes('UTF-8'), 'HmacSHA256'))
        mac.doFinal(lines.join('\n').getBytes('UTF-8')).encodeHex().toString()
    }
}
