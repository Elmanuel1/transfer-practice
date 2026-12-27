package com.example.ledger

class PingSpec extends LedgerSpecification {

    def "a caller may send a ping every 5 seconds, also without a call"() {
        expect:
        PingCaller.areAllowed(port)
    }
}
