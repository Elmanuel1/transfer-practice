package com.example.transfers.services.waitingtransfer

import com.example.ledgerclient.clients.LedgerClient
import com.example.ledgerclient.models.ledger.LedgerResult
import com.example.transfers.SampleData
import com.example.transfers.models.quote.Price
import com.example.transfers.models.transfer.BankTransfer
import com.example.transfers.models.transfer.FirstRequest
import com.example.transfers.models.transfer.WaitingTransfer
import com.example.transfers.repositories.waitingtransfer.WaitingTransferRepository
import spock.lang.Specification

import java.time.Duration
import java.time.Instant

import static com.example.transfers.models.currency.Currency.USD

class WaitingTransferServiceSpec extends Specification {

    static final Price PRICE = new Price(3, 1.0, 300, USD)
    static final BankTransfer.InProgress IN_PROGRESS = new BankTransfer.InProgress('tr', SampleData.quote(SampleData.order('acc', 300), PRICE), PRICE)
    static final Instant NOW = Instant.parse('2026-01-01T00:00:00Z')
    static final Duration LIMIT = Duration.ofMinutes(15)

    def ledgerClient = Mock(LedgerClient)
    def waitingTransferService = new WaitingTransferServiceImpl(Stub(WaitingTransferRepository), ledgerClient)

    def "#request is #described when the ledger does not have it"() {
        given:
        def limit = NOW - LIMIT
        def answers = [tr: new LedgerResult.Missing()]

        when:
        def confirmed = waitingTransferService.confirm([waiting], limit)

        then:
        confirmed == answers
        1 * ledgerClient.confirm({ asked -> asked*.transferId() == ['tr'] && asked*.closeIfMissing() == [closed] }) >> answers

        where:
        request                                | closed | waiting
        'a first request of 15 minutes'        | false  | new FirstRequest.Send(IN_PROGRESS, NOW - LIMIT)
        'a first request of over 15 minutes'   | true   | new FirstRequest.Send(IN_PROGRESS, NOW - LIMIT.plusMillis(1))
        'a later request of a day'             | false  | new WaitingTransfer.Deliver(IN_PROGRESS, NOW - Duration.ofDays(1))
        described = closed ? 'closed' : 'left open'
    }
}
