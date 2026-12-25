package com.example.ledger.apis.ledger

import org.springframework.context.ApplicationContext

class QueueLength {

    static int of(ApplicationContext app) {
        app.getBean(LedgerQueue).@pending.size()
    }
}
