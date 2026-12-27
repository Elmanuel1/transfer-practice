package com.example.ledgerreader

import com.example.ledger.PingCaller

class PingSpec extends ReaderSpecification {

    def "a caller may send a ping every 5 seconds, also without a call"() {
        expect:
        PingCaller.areAllowed(port)
    }
}
