package com.example.transfers.models.transfer

import com.example.transfers.Samples
import com.example.transfers.exception.QuoteExpiredException
import com.example.transfers.models.bank.Bank
import com.example.transfers.models.quote.Counterparty
import com.example.transfers.models.quote.Price
import spock.lang.Specification

import java.time.Instant

import static com.example.transfers.models.currency.Currency.EUR

class TransferSpec extends Specification {

    static final Instant EXPIRY = Instant.parse('2026-01-01T00:00:30Z')

    def "a quote can be used until the moment it expires, and then with bank #bank the transfer is #status"() {
        given:
        def order = Samples.order('a', 100, new Counterparty.OurAccount('acc_b'), EUR)
        def quote = Samples.quote(order, new Price(1.00, 0.92, 92, EUR), bank, EXPIRY)

        expect:
        Transfer.start('tr', quote, 1.0, EXPIRY.minusMillis(1)).transfer().status() == status

        when:
        Transfer.start('tr', quote, 1.0, EXPIRY)

        then:
        thrown(QuoteExpiredException)

        where:
        bank         | status
        null         | TransferStatus.COMPLETED
        Bank.PARTNER | TransferStatus.PENDING
    }
}
