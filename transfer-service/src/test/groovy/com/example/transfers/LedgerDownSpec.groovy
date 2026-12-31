package com.example.transfers

import com.example.transfers.models.bank.Bank
import com.example.transfers.models.quote.Counterparty
import com.example.transfers.models.quote.Price
import com.example.transfers.models.quote.Quote
import com.example.transfers.repositories.quote.QuoteRepository
import io.micrometer.core.instrument.MeterRegistry
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.annotation.DirtiesContext
import org.springframework.test.context.TestPropertySource

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

import static com.example.transfers.models.currency.Currency.USD

// What customers see while nothing answers for the ledger.
@DirtiesContext
@TestPropertySource(properties = [
        'spring.grpc.client.channel.ledger-writer.target=static://127.0.0.1:1',
        'spring.grpc.client.channel.ledger-reader.target=static://127.0.0.1:1'])
class LedgerDownSpec extends ApiSpecification {

    @Autowired
    QuoteRepository quoteRepository

    @Autowired
    MeterRegistry registry

    def "an account cannot be read, and an account that does not exist is still 404"() {
        expect:
        [get('/accounts/acc_1'), get('/accounts/acc_1/ledger'), createQuote(order('acc_1', 10))].each {
            assert [it.status, it.body.detail] == [503, 'The account cannot be read now, try again later']
        }
        [get('/accounts/unknown'), get('/accounts/unknown/ledger'), createQuote(order('unknown', 10))]*.status.unique() == [404]
    }

    def "a transfer #route is saved as #status, waits, is not refused, and the customer sees #shown"() {
        given:
        def order = SampleData.order('acc_1', 10, receiver, USD, LocalDate.now(ZoneOffset.UTC).plusDays(days))
        def quote = new Quote("qt_${UUID.randomUUID()}", UUID.randomUUID().toString(), bank, order, order, new Price(0.10, 1.0, 10, USD), Instant.now().plusSeconds(60))
        quoteRepository.insert(quote)
        def calls = registry.get('ledger.calls').tags('call', 'Record', 'result', 'no_answer').counter()
        def before = calls.count()

        when:
        def reply = createTransfer(quote.id())

        then:
        reply.with { [it.status, it.body.status, it.body.failure] } == [201, shown, null]
        createTransfer(quote.id()).body == reply.body
        jdbc.sql('SELECT status, waiting_for FROM transfers WHERE id = ?').param(reply.body.id).query().singleRow() == [status: status, waiting_for: request]

        and: "the second time is only a look at the transfer"
        calls.count() == before + 1

        where:
        route            | receiver                              | bank         | days | status      | shown         | request
        'inside'         | new Counterparty.OurAccount('acc_2')  | null         | 0    | 'PENDING'   | 'IN_PROGRESS' | 'PAY'
        'through a bank' | SampleData.ADA                           | Bank.PARTNER | 0    | 'PENDING'   | 'IN_PROGRESS' | 'SEND'
        'for later'      | SampleData.ADA                           | Bank.PARTNER | 2    | 'SCHEDULED' | 'SCHEDULED'   | 'SEND'
    }
}
