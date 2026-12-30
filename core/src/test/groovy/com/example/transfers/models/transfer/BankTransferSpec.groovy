package com.example.transfers.models.transfer

import com.example.transfers.Samples
import java.time.Instant
import java.time.LocalDate
import com.example.transfers.exception.BankEventNotApplicableException
import com.example.transfers.models.quote.Price
import com.example.transfers.models.quote.Quote
import com.example.transfers.models.quote.QuoteRow
import spock.lang.Specification

import static com.example.transfers.models.bankevent.BankEventType.*

import static com.example.transfers.models.currency.Currency.*

class BankTransferSpec extends Specification {

    static final Price PRICE = new Price(3.00, 1.0, 300, USD)
    static final Quote QUOTE =
            Samples.quote(Samples.order('acc', 300, Samples.ADA, USD, LocalDate.of(2026, 1, 1)), PRICE)

    static final Instant NOW = Instant.parse('2026-01-01T10:00:00Z')

    // These six histories and the thirteen refusals below cover every state against every event type.
    def "#events leaves the transfer #status"() {
        given:
        def transfer = new BankTransfer.InProgress('tr', QUOTE, PRICE)

        when:
        events.each { transfer = recorded(transfer.apply(it, 'AC04', NOW)) }

        then:
        transfer.status() == status

        where:
        events              | status
        []                  | TransferStatus.IN_PROGRESS
        [SETTLED]           | TransferStatus.SETTLED
        [REJECTED]          | TransferStatus.REJECTED
        [SETTLED, RETURNED] | TransferStatus.RETURNED
        [RETURNED]          | TransferStatus.IN_PROGRESS
        [RETURNED, SETTLED] | TransferStatus.RETURNED
    }

    def "a transfer restored from its row is in the same state after #events"() {
        given:
        def transfer = new BankTransfer.InProgress('tr', QUOTE, PRICE)
        events.each { transfer = recorded(transfer.apply(it, 'AC04', NOW)) }

        expect:
        TransferRow.from(transfer).toTransfer(QuoteRow.from(QUOTE).toQuote()) == transfer
        transfer.class == state

        where:
        events              | state
        []                  | BankTransfer.InProgress
        [RETURNED]          | BankTransfer.ReturnedEarly
        [SETTLED]           | BankTransfer.Settled
        [REJECTED]          | BankTransfer.Rejected
        [SETTLED, RETURNED] | BankTransfer.Returned
        [RETURNED, SETTLED] | BankTransfer.Returned
    }

    def "#event on a transfer that is #name asks the ledger for #request"() {
        when:
        def after = before.apply(event, 'AC04', NOW)

        then:
        after == next
        (after instanceof WaitingTransfer ? after.request().name() : 'nothing') == request
        after.status() == before.status()

        where:
        name                    | before                                                    | event    | next                                             | request
        'at the bank'           | new BankTransfer.InProgress('tr', QUOTE, PRICE)              | SETTLED  | new WaitingTransfer.Deliver(before, NOW)         | 'DELIVER'
        'at the bank'           | new BankTransfer.InProgress('tr', QUOTE, PRICE)              | REJECTED | new WaitingTransfer.Return(before, 'AC04', NOW)  | 'RETURN'
        'at the bank'           | new BankTransfer.InProgress('tr', QUOTE, PRICE)              | RETURNED | new BankTransfer.ReturnedEarly('tr', QUOTE, PRICE, 'AC04', null) | 'nothing'
        'returned early'        | new BankTransfer.ReturnedEarly('tr', QUOTE, PRICE, 'AC01', null) | SETTLED | new WaitingTransfer.Deliver(before, NOW)         | 'DELIVER'
        'settled'               | new BankTransfer.Settled('tr', QUOTE, PRICE, null)              | RETURNED | new WaitingTransfer.Return(before, 'AC04', NOW)  | 'RETURN'
    }

    def "#next can never apply after #events"() {
        given:
        def transfer = new BankTransfer.InProgress('tr', QUOTE, PRICE)
        events.each { transfer = recorded(transfer.apply(it, 'AC04', NOW)) }

        when:
        transfer.apply(next, null, NOW)

        then:
        thrown(BankEventNotApplicableException)

        where:
        events              | next
        [SETTLED]           | SETTLED
        [SETTLED]           | REJECTED
        [REJECTED]          | SETTLED
        [REJECTED]          | REJECTED
        [REJECTED]          | RETURNED
        [RETURNED]          | RETURNED
        [RETURNED]          | REJECTED
        [SETTLED, RETURNED] | SETTLED
        [SETTLED, RETURNED] | REJECTED
        [SETTLED, RETURNED] | RETURNED
        [RETURNED, SETTLED] | SETTLED
        [RETURNED, SETTLED] | REJECTED
        [RETURNED, SETTLED] | RETURNED
    }

    // What the transfer is when the ledger did all that it waits for.
    private static Transfer recorded(Transfer transfer) {
        transfer instanceof WaitingTransfer ? recorded(transfer.recorded(NOW)) : transfer
    }
}
