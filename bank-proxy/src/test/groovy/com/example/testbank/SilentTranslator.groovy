package com.example.testbank

import com.example.bankproxy.clients.BankTranslator
import org.springframework.stereotype.Component

/** For the tests that call no bank. */
@Component
class SilentTranslator {

    @Delegate
    BankTranslator nothing = {} as BankTranslator
}
