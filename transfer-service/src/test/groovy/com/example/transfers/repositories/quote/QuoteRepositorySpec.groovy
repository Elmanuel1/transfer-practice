package com.example.transfers.repositories.quote

import com.example.transfers.ApiSpecification
import com.example.transfers.Samples
import com.example.transfers.exception.RequestInProgressException
import com.example.transfers.models.bank.Bank
import com.example.transfers.models.quote.OptionalField
import com.example.transfers.models.quote.Price
import com.example.transfers.models.quote.Quote
import org.springframework.beans.factory.annotation.Autowired

import java.time.Instant
import java.time.LocalDate

import static com.example.transfers.models.currency.Currency.USD

class QuoteRepositorySpec extends ApiSpecification {

    @Autowired
    QuoteRepository quotes

    def "a second quote with the same account and key is refused, and the first one stays"() {
        given:
        def account = newAccount(1000)
        def order = Samples.order(account, 300, Samples.ADA, null, LocalDate.EPOCH)
        def first = new Quote("qt_${UUID.randomUUID()}", 'key', Bank.PARTNER, order, order.omittedFields(), new Price(3, 1.0, 300, USD), Instant.EPOCH)
        def copy = new Quote("qt_${UUID.randomUUID()}", 'key', Bank.PARTNER, order, order.omittedFields(), first.price(), Instant.EPOCH)
        quotes.insert(first)

        when:
        quotes.insert(copy)

        then:
        def refused = thrown(RequestInProgressException)
        refused.message == 'A request with idempotency key key is being handled, send it again'
        with(quotes.findByAccountIdAndIdempotencyKey(account, 'key').get()) {
            id() == first.id()
            omittedFields() == [OptionalField.RECEIVED_CURRENCY, OptionalField.MAX_RATE_CHANGE_PERCENT] as Set
        }
    }
}
