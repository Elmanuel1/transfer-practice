package com.example.transfers.apis.transfer

import com.example.transfers.ApiSpecification
import com.example.transfers.database.Database
import com.example.transfers.database.DbTransaction
import com.example.transfers.models.transfer.CompletedTransfer
import com.example.transfers.models.transfer.HeldTransfer
import com.example.transfers.models.transfer.WaitingTransfer
import com.example.transfers.repositories.transfer.TransferRepository
import com.example.transfers.services.quote.QuoteService
import com.example.transfers.services.transfer.TransferService
import org.springframework.beans.factory.annotation.Autowired

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.function.Consumer
import java.util.function.Function

// No app makes a transfer wait yet, so these tests save one that does.
class WaitingTransferApiSpec extends ApiSpecification {

    static final Instant SINCE = Instant.parse('2026-01-04T10:00:00Z')

    @Autowired
    TransferRepository repository

    @Autowired
    TransferService transfers

    @Autowired
    QuoteService quotes

    @Autowired
    Database database

    def "a new transfer that waits is read as it was saved, and its quote finds it again"() {
        given:
        def (from, to) = [newAccount(1000), newAccount(0)]
        def quoteId = quote(from, to, 10).body.id
        def id = UUID.randomUUID().toString()

        when:
        def waiting = database.inTransaction({ tx ->
            def quote = quotes.findForUpdate(tx, quoteId)
            def pay = new WaitingTransfer.Pay(new CompletedTransfer(id, quote, quote.price()), SINCE)
            repository.insert(tx, pay)
            pay
        } as Function<DbTransaction, WaitingTransfer>)

        then:
        transfers.find(id) == waiting
        [get("/transfers/$id"), createTransfer(quoteId)].every { it.body.id == id && it.body.status == 'PENDING' && !it.body.failure }
        [from, to].collect { balances(it) } == [[1000, 1000], [0, 0]]
    }

    def "a bank event for a transfer that waits is 409 and changes nothing, and the answer of the ledger ends the wait"() {
        given:
        def account = newAccount(1000)
        def id = pendingTransfer(account, 100)
        def before = balances(account)
        def waiting = makeWait(id)

        expect:
        transfers.find(id) == waiting
        bankEvent(id, 'SETTLED').status == 409
        transfers.find(id) == waiting
        balances(account) == before

        when:
        database.inTransaction({ tx -> transfers.save(tx, waiting.recorded(Instant.now())) } as Consumer<DbTransaction>)

        then:
        get("/transfers/$id").body.status == 'SETTLED'
        jdbc.sql('SELECT waiting_for, waiting_since FROM transfers WHERE id = ?').param(id).query().singleRow().values() as List == [null, null]
        balances(account) == [before[1], before[1]]
    }

    def "a scheduled transfer that waits is not sent again"() {
        given:
        def later = LocalDate.now(ZoneOffset.UTC).plusDays(2).toString()
        def quoteId = createQuote(order(newAccount(1000), 100) + [counterparty: [accountId: newAccount(0)], paymentDate: later]).body.id
        def id = createTransfer(quoteId).body.id
        def waiting = makeWait(id)

        when:
        transfers.sendScheduled(id, Instant.now())

        then:
        transfers.find(id) == waiting
    }

    private WaitingTransfer makeWait(String id) {
        def held = transfers.find(id) as HeldTransfer
        def waiting = new WaitingTransfer.Deliver(held, held.price(), SINCE)
        database.inTransaction({ tx -> repository.update(tx, waiting) } as Consumer<DbTransaction>)
        waiting
    }
}
