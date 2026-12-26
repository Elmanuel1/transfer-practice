package com.example.transfers.services.transfer

import com.example.ledgerclient.clients.LedgerClient
import com.example.ledgerclient.models.ledger.LedgerAnswer
import com.example.ledgerclient.models.ledger.LedgerRequest
import com.example.transfers.Samples
import com.example.transfers.database.Database
import com.example.transfers.exception.InsufficientFundsException
import com.example.transfers.exception.LedgerDidNotAnswerException
import com.example.transfers.models.bankevent.BankEventType
import com.example.transfers.models.quote.Counterparty
import com.example.transfers.models.quote.Price
import com.example.transfers.models.transfer.BankTransfer
import com.example.transfers.models.transfer.FirstRequest
import com.example.transfers.models.transfer.ScheduledTransfer
import com.example.transfers.models.transfer.Transfer
import com.example.transfers.models.transfer.WaitingTransfer
import com.example.transfers.repositories.transfer.TransferRepository
import com.example.transfers.services.quote.QuoteService
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.SimpleTransactionStatus
import spock.lang.Specification

import java.time.Duration
import java.time.Instant

import static com.example.ledgerclient.models.ledger.LedgerAnswer.Reason.CLOSED
import static com.example.ledgerclient.models.ledger.LedgerAnswer.Reason.INSUFFICIENT_FUNDS
import static com.example.transfers.models.currency.Currency.USD

class TransferServiceSpec extends Specification {

    static final Price PRICE = new Price(3, 1.0, 300, USD)
    static final BankTransfer.Pending PENDING = new BankTransfer.Pending('tr', Samples.quote(Samples.order('acc', 300), PRICE), PRICE)
    static final Instant NOW = Instant.parse('2026-01-01T00:00:00Z')

    def repository = Mock(TransferRepository)
    def ledger = Mock(LedgerClient)
    def quotes = Stub(QuoteService) { findForUpdate(*_) >> PENDING.quote() }
    int open = 0
    def transactions = Stub(PlatformTransactionManager) {
        getTransaction(*_) >> { open++; new SimpleTransactionStatus() }
        commit(*_) >> { open-- }
        rollback(*_) >> { open-- }
    }
    def service = new TransferServiceImpl(repository, quotes, ledger, new Database(transactions))

    def "a new transfer that another app carried out first is #answer, whatever this call was told"() {
        given:
        def result = null

        when:
        try {
            result = service.create('q', PENDING.quote().expiresAt().minusSeconds(1))
        } catch (InsufficientFundsException refused) {
            result = refused.class
        }

        then:
        result == (answer == 'refused' ? InsufficientFundsException : found)
        1 * repository.findByQuoteId('q') >> Optional.empty()
        1 * repository.insert(*_) >> { tx, transfer -> assert transfer instanceof FirstRequest.Send }
        1 * ledger.record(*_) >> new LedgerAnswer.Recorded()
        1 * repository.findByIdForUpdate(*_) >> found
        1 * repository.findById(*_) >> found
        0 * repository.update(*_)

        where:
        answer                | found
        'returned as it is'   | PENDING
        'returned, rejected'  | new BankTransfer.Rejected('tr', PENDING.quote(), PRICE, 'AC01')
        'refused'             | new BankTransfer.Rejected('tr', PENDING.quote(), PRICE, 'AM04')
    }

    def "the ledger is asked while no database transaction is open"() {
        given:
        def openDuringTheCall = null
        repository.findByIdForUpdate(*_) >> new WaitingTransfer.Deliver(PENDING, NOW)
        repository.findById(*_) >> new WaitingTransfer.Deliver(PENDING, NOW)

        when:
        service.carryOut('tr', Duration.ZERO, NOW)

        then:
        1 * ledger.record('tr', _ as LedgerRequest.Deliver) >> { openDuringTheCall = open; new LedgerAnswer.Recorded() }
        openDuringTheCall == 0
        open == 0
    }

    def "a new transfer is saved before the ledger is asked, and no transaction is open then"() {
        given:
        def duringTheCall = null
        def inserted = false
        repository.findByQuoteId('q') >> Optional.empty()
        repository.insert(*_) >> { inserted = true }
        repository.findByIdForUpdate(*_) >> PENDING

        when:
        service.create('q', PENDING.quote().expiresAt().minusSeconds(1))

        then:
        1 * ledger.record(*_) >> { duringTheCall = [inserted, open]; new LedgerAnswer.Recorded() }
        duringTheCall == [true, 0]
        open == 0
    }

    def "a customer whose new transfer the ledger answers with #answer gets it #described"() {
        given:
        Transfer row = null

        when:
        def created = service.create('q', PENDING.quote().expiresAt().minusSeconds(1))

        then:
        described == (created instanceof FirstRequest.Send ? 'waiting' : [created.status().name(), created.reasonCode()])
        1 * repository.findByQuoteId('q') >> Optional.empty()
        1 * repository.insert(*_) >> { tx, transfer -> row = transfer }
        1 * ledger.record(*_) >> answer
        (0..1) * repository.findByIdForUpdate(*_) >> { row }
        (0..1) * repository.update(*_) >> { tx, transfer -> row = transfer }
        (0..1) * repository.findById(*_) >> { row }
        created == row

        where:
        answer                              | described
        new LedgerAnswer.Error('wrong')     | 'waiting'
        new LedgerAnswer.NoAnswer('late')   | 'waiting'
        new LedgerAnswer.Refused(CLOSED)    | ['REJECTED', 'AB03']
    }

    def "a first request that the ledger refuses with #reason is rejected with #code"() {
        given:
        def waiting = new FirstRequest.Send(PENDING, NOW)
        Transfer saved = null

        when:
        def answered = service.carryOut('tr', Duration.ZERO, NOW)

        then:
        answered.get() == waiting
        1 * repository.findById('tr') >> waiting
        1 * ledger.record(*_) >> new LedgerAnswer.Refused(reason)
        1 * repository.findByIdForUpdate(*_) >> waiting
        1 * repository.update(*_) >> { tx, transfer -> saved = transfer }
        saved == new BankTransfer.Rejected('tr', PENDING.quote(), PRICE, code)

        where:
        reason             | code
        INSUFFICIENT_FUNDS | 'AM04'
        CLOSED             | 'AB03'
    }

    def "a return that a bank reports during the call is kept, and follows"() {
        given:
        def asked = new WaitingTransfer.Deliver(PENDING, NOW)
        Transfer saved = null

        when:
        service.carryOut('tr', Duration.ZERO, NOW)

        then:
        1 * repository.findById('tr') >> asked
        1 * ledger.record(*_) >> new LedgerAnswer.Recorded()
        1 * repository.findByIdForUpdate(*_) >> asked.apply(BankEventType.RETURNED, 'AC04', NOW)
        1 * repository.update(*_) >> { tx, transfer -> saved = transfer }
        with(saved as WaitingTransfer.Return) {
            before() instanceof BankTransfer.Settled
            reasonCode() == 'AC04'
        }
    }

    def "an answer that comes after the transfer #moved changes nothing"() {
        when:
        def answered = service.carryOut('tr', Duration.ZERO, NOW)

        then:
        answered.empty
        1 * repository.findById('tr') >> new WaitingTransfer.Deliver(PENDING, NOW)
        1 * ledger.record(*_) >> new LedgerAnswer.Recorded()
        1 * repository.findByIdForUpdate(*_) >> row
        0 * repository.update(*_)

        where:
        moved                       | row
        'got it from another call'  | new BankTransfer.Settled('tr', PENDING.quote(), PRICE)
        'waits for its next request' | new WaitingTransfer.Return(new BankTransfer.Settled('tr', PENDING.quote(), PRICE), null, NOW)
    }

    def "without an answer the transfer keeps waiting, and the caller is told to ask again"() {
        when:
        service.carryOut('tr', Duration.ZERO, NOW)

        then:
        def missing = thrown(LedgerDidNotAnswerException)
        missing.message == 'The ledger did not answer the request of transfer tr: too late'
        1 * repository.findById('tr') >> new WaitingTransfer.Deliver(PENDING, NOW)
        1 * ledger.record(*_) >> new LedgerAnswer.NoAnswer('too late')
        0 * repository._
    }

    def "a later request that the ledger answers with #answer keeps waiting, and is not asked again"() {
        when:
        def answered = service.carryOut('tr', Duration.ZERO, NOW)

        then:
        answered.empty
        1 * repository.findById('tr') >> new WaitingTransfer.Deliver(PENDING, NOW)
        1 * ledger.record(*_) >> answer
        0 * repository._

        where:
        answer << [new LedgerAnswer.Error('wrong order'), new LedgerAnswer.Refused(INSUFFICIENT_FUNDS), new LedgerAnswer.Refused(CLOSED)]
    }

    def "on the payment date, a transfer that only waits from now on does not ask the ledger"() {
        given:
        def quote = Samples.quote(Samples.order('acc', 300, new Counterparty.OurAccount('other')), PRICE, null)

        when:
        service.sendScheduled('tr', NOW)

        then:
        1 * repository.findById(*_) >> new ScheduledTransfer('tr', quote)
        1 * repository.findByIdForUpdate(*_) >> new ScheduledTransfer('tr', quote)
        1 * repository.update(*_) >> { tx, transfer -> assert transfer instanceof WaitingTransfer.DeliverInside }
        0 * ledger._
    }
}
