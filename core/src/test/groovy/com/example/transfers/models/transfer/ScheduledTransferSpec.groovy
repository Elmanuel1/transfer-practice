package com.example.transfers.models.transfer

import com.example.transfers.Samples
import com.example.transfers.models.currency.Currency
import com.example.transfers.models.quote.Price
import spock.lang.Specification

import java.time.LocalDate

import static com.example.transfers.models.currency.Currency.*
import static com.example.transfers.models.transfer.TransferStatus.*

class ScheduledTransferSpec extends Specification {

    def "quoted at 0.92 with a limit of #limit%, a rate of #rate on the day: #status, received #received"() {
        when:
        def sent = scheduled(limit).send(rate).transfer()

        then:
        [sent.status(), sent.price().exchangeRate(), sent.price().receivedAmount()] == [status, used, received]
        sent.price().fee() == 1
        sent.quote().price().exchangeRate() == 0.92

        where:
        limit | rate     | status    | used   | received
        5     | 0.8924   | PENDING   | 0.8924 | 89.24
        5     | 0.874    | PENDING   | 0.874  | 87.40
        5     | 0.873999 | CANCELLED | 0.92   | 92
        5     | 1.50     | PENDING   | 1.50   | 150
        0     | 0.92     | PENDING   | 0.92   | 92
        0     | 0.919999 | CANCELLED | 0.92   | 92
        null  | 0.10     | PENDING   | 0.92   | 92
    }

    def "a limit changes nothing without a conversion"() {
        given:
        def transfer = scheduled(5, 100, USD, 1.0, 100)

        expect:
        !transfer.quote().isRepriced()
        transfer.send(0.10).transfer().price() == transfer.price()
    }

    def "within the limit, but converted to less than one cent, it is cancelled"() {
        expect:
        scheduled(50, 0.01, EUR, 1.0, 0.01).send(0.99).transfer().status() == CANCELLED
    }

    private static ScheduledTransfer scheduled(
            BigDecimal limit, BigDecimal amount = 100, Currency to = EUR, BigDecimal rate = 0.92, BigDecimal received = 92) {
        def order = Samples.order('a', amount, Samples.ADA, to, LocalDate.parse('2026-01-04'), limit)
        new ScheduledTransfer('tr', Samples.quote(order, new Price(1.00, rate, received, to)))
    }
}
