package com.example.ledger.apis.ledger

import org.springframework.context.ApplicationContext

class QueueLength {

    static int of(ApplicationContext app) {
        app.getBean(LedgerQueue).@pending.size()
    }

    static int cancelled(ApplicationContext app) {
        app.getBean(LedgerQueue).@pending.count { it.call().isCancelled() }
    }
}
