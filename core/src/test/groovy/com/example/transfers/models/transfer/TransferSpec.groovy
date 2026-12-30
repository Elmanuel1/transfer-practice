package com.example.transfers.models.transfer

import com.example.transfers.SampleData
import com.example.transfers.exception.QuoteExpiredException
import com.example.transfers.models.bank.Bank
import com.example.transfers.models.quote.Counterparty
import com.example.transfers.models.quote.Price
import spock.lang.Specification

import java.time.Instant

import static com.example.transfers.models.currency.Currency.EUR

class TransferSpec extends Specification {

    static final Instant EXPIRY = Instant.parse('2026-01-01T00:00:30Z')

    def "a quote can be used until the moment it expires, and then with bank #bank it asks the ledger to #request"() {
        given:
        def order = SampleData.order('a', 100, new Counterparty.OurAccount('acc_b'), EUR)
        def quote = SampleData.quote(order, new Price(1.00, 0.92, 92, EUR), bank, EXPIRY)

        expect:
        Transfer.start('tr', quote, EXPIRY.minusMillis(1)).with { [it.request(), it.status()] } == [request, TransferStatus.PENDING]

        when:
        quote.requireNotExpired(EXPIRY.minusMillis(1))

        then:
        noExceptionThrown()

        when:
        quote.requireNotExpired(EXPIRY)

        then:
        thrown(QuoteExpiredException)

        where:
        bank         | request
        null         | LedgerRequest.PAY
        Bank.PARTNER | LedgerRequest.SEND
    }
}
