package com.example.transfers.models.ledger

import com.example.transfers.exception.UnbalancedLedgerException
import spock.lang.Specification

import static com.example.transfers.models.currency.Currency.*

class LedgerTransactionSpec extends Specification {

    def "a transaction that does not add up to zero in one currency cannot be built: #entries"() {
        when:
        new LedgerTransaction('id', 'tr', LedgerTransactionKind.HOLD, null, USD, entries)

        then:
        thrown(UnbalancedLedgerException)

        where:
        entries << [
                [],
                [new LedgerEntry('acc', -300, USD)],
                [new LedgerEntry('acc', -300, USD), new LedgerEntry('bank_clearing_USD', 299, USD)],
                [new LedgerEntry('acc', -300, USD), new LedgerEntry('bank_clearing_CAD', 300, CAD)],
        ]
    }
}
