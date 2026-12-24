package com.example.ledger

import org.postgresql.plugin.AuthenticationPlugin
import org.postgresql.plugin.AuthenticationRequestType

import java.util.concurrent.atomic.AtomicInteger

/** Makes the password when the driver logs in, as a login with AWS IAM does. */
class PasswordAtLogin implements AuthenticationPlugin {

    static final AtomicInteger ASKED = new AtomicInteger()

    @Override
    char[] getPassword(AuthenticationRequestType type) {
        ASKED.incrementAndGet()
        'made-at-login'.toCharArray()
    }
}
