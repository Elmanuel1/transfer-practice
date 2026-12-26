package com.example.ledger.apis.ledger

import org.springframework.context.ApplicationContext

/** How many requests wait whose caller has not gone. */
class QueueLength {

    static int of(ApplicationContext app) {
        app.getBean(LedgerQueue).@pending.count { it.isWaiting() }
    }
}
