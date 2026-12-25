package com.example.ledger

import java.sql.Connection
import java.util.concurrent.atomic.AtomicInteger

/** Another driver for the same kind of URL. */
class OtherDriver extends org.postgresql.Driver {

    static final AtomicInteger OPENED = new AtomicInteger()

    @Override
    Connection connect(String url, Properties settings) {
        OPENED.incrementAndGet()
        super.connect(url, settings)
    }
}
