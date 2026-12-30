package com.example.transfers.models.quote

import com.example.transfers.SampleData
import com.example.transfers.exception.AmountTooSmallException
import spock.lang.Specification

import static com.example.transfers.models.currency.Currency.EUR

class PriceSpec extends Specification {

    def "a fee rate of #feeRate and an exchange rate of #rate on #amount: fee #fee, received #received"() {
        given:
        def price = price(feeRate, rate, amount)

        expect:
        price.fee() == fee
        price.receivedAmount() == received

        where:
        feeRate | rate | amount | fee  | received
        0.01    | 1.0  | 1.00   | 0.01 | 1.00
        0.01    | 0.92 | 1.01   | 0.02 | 0.92
        0.01    | 1.36 | 0.01   | 0.01 | 0.01
        0.025   | 0.92 | 10.00  | 0.25 | 9.20
        0       | 0.92 | 10.00  | 0    | 9.20
    }

    def "an amount of #amount at #rate, which converts to less than the receiver can get, is refused"() {
        when:
        price(0.01, rate, amount)

        then:
        def refused = thrown(AmountTooSmallException)
        refused.message.endsWith('converts to less than the smallest amount of EUR')

        where:
        amount | rate
        0.01   | 0.92
        100    | 0
        100    | -1
    }

    private static Price price(BigDecimal feeRate, BigDecimal rate, BigDecimal amount) {
        Price.of(SampleData.order('a', amount, new Counterparty.OurAccount('acc_b'), EUR), rate, feeRate)
    }
}
