package com.example.transfers.services.transfer

import com.example.ledgerclient.clients.LedgerClient
import com.example.ledgerclient.models.ledger.LedgerAnswer
import com.example.ledgerclient.models.ledger.LedgerRequest
import com.example.transfers.Samples
import com.example.transfers.database.Database
import com.example.transfers.database.DbTransaction
import com.example.transfers.exception.InsufficientFundsException
import com.example.transfers.exception.LedgerDidNotAnswerException
import com.example.transfers.models.quote.Counterparty
import com.example.transfers.models.quote.Price
import com.example.transfers.models.transfer.BankRequest
import com.example.transfers.models.transfer.BankTransfer
import com.example.transfers.models.transfer.Cancellation
import com.example.transfers.models.transfer.FirstRequest
import com.example.transfers.models.transfer.ScheduledTransfer
import com.example.transfers.models.transfer.Transfer
import com.example.transfers.models.transfer.TransferStatus
import com.example.transfers.models.transfer.WaitingForBank
import com.example.transfers.models.transfer.WaitingTransfer
import com.example.transfers.repositories.transfer.TransferRepository
import com.example.transfers.services.quote.QuoteService
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.SimpleTransactionStatus
import spock.lang.Specification

import java.time.Duration
import java.time.Instant
import java.time.InstantSource

import static com.example.ledgerclient.models.ledger.LedgerAnswer.Reason.CLOSED
import static com.example.ledgerclient.models.ledger.LedgerAnswer.Reason.INSUFFICIENT_FUNDS
import static com.example.transfers.models.currency.Currency.USD

class TransferServiceSpec extends Specification {

    static final Price PRICE = new Price(3, 1.0, 300, USD)
    static final BankTransfer.InProgress IN_PROGRESS = new BankTransfer.InProgress('tr', Samples.quote(Samples.order('acc', 300), PRICE), PRICE)
    static final Instant NOW = Instant.parse('2026-01-01T00:00:00Z')
    static final InstantSource IN_TIME = InstantSource.fixed(IN_PROGRESS.quote().expiresAt().minusSeconds(1))
    static final Duration LIMIT = Duration.ofMinutes(15)

    def repository = Mock(TransferRepository)
    def ledger = Mock(LedgerClient)
    def quotes = Stub(QuoteService) { findForUpdate(*_) >> IN_PROGRESS.quote() }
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
            result = service.create('q', IN_TIME)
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
        'returned as it is'   | IN_PROGRESS
        'returned, rejected'  | new BankTransfer.Rejected('tr', IN_PROGRESS.quote(), PRICE, 'AC01', null)
        'refused'             | new BankTransfer.Rejected('tr', IN_PROGRESS.quote(), PRICE, 'AM04', null)
    }

    def "the ledger is asked while no database transaction is open"() {
        given:
        def openDuringTheCall = null
        repository.findByIdForUpdate(*_) >> new WaitingTransfer.Deliver(IN_PROGRESS, NOW)
        repository.findById(*_) >> new WaitingTransfer.Deliver(IN_PROGRESS, NOW)

        when:
        service.carryOut('tr', Duration.ZERO, LIMIT, NOW)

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
        repository.findByIdForUpdate(*_) >> IN_PROGRESS

        when:
        service.create('q', IN_TIME)

        then:
        1 * ledger.record(*_) >> { duringTheCall = [inserted, open]; new LedgerAnswer.Recorded() }
        duringTheCall == [true, 0]
        open == 0
    }

    def "a customer whose new transfer the ledger answers with #answer gets it #described"() {
        given:
        Transfer row = null

        when:
        def created = service.create('q', IN_TIME)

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
        def waiting = new FirstRequest.Send(IN_PROGRESS, NOW)
        Transfer saved = null

        when:
        def answered = service.carryOut('tr', Duration.ZERO, LIMIT, NOW)

        then:
        answered.get() == waiting
        1 * repository.findById('tr') >> waiting
        1 * ledger.record(*_) >> new LedgerAnswer.Refused(reason)
        1 * repository.findByIdForUpdate(*_) >> waiting
        1 * repository.update(*_) >> { tx, transfer -> saved = transfer }
        saved == new BankTransfer.Rejected('tr', IN_PROGRESS.quote(), PRICE, code, null)

        where:
        reason             | code
        INSUFFICIENT_FUNDS | 'AM04'
        CLOSED             | 'AB03'
    }

    def "a cancellation during the call is not lost when the ledger answers with #answer"() {
        given:
        def asked = new FirstRequest.Send(IN_PROGRESS, NOW)
        Transfer saved = null

        when:
        service.carryOut('tr', Duration.ZERO, LIMIT, NOW)

        then:
        1 * repository.findById('tr') >> asked
        1 * ledger.record('tr', _ as LedgerRequest.Send) >> answer
        1 * repository.findByIdForUpdate(_ as DbTransaction, 'tr') >> asked.cancel(NOW)
        1 * repository.update(_ as DbTransaction, _ as Transfer) >> { tx, transfer -> saved = transfer }
        [saved.class, saved.cancellation()] == [next, cancellation]

        where:
        answer                                       | next                   | cancellation
        new LedgerAnswer.Recorded()                  | WaitingTransfer.Return | Cancellation.REQUESTED
        new LedgerAnswer.Refused(INSUFFICIENT_FUNDS) | BankTransfer.Rejected  | Cancellation.REJECTED
        new LedgerAnswer.Missing()                   | FirstRequest.Send      | Cancellation.REQUESTED
    }

    def "cancelling again saves nothing"() {
        given:
        def cancelled = new FirstRequest.Send(IN_PROGRESS, NOW).cancel(NOW)

        when:
        def after = service.cancel('tr', NOW)

        then:
        after == cancelled
        1 * repository.findByIdForUpdate(_ as DbTransaction, 'tr') >> cancelled
        0 * _
    }

    def "a return that a bank reports during the call is kept, and follows"() {
        given:
        def asked = new WaitingTransfer.Deliver(IN_PROGRESS, NOW)
        Transfer saved = null

        when:
        service.carryOut('tr', Duration.ZERO, LIMIT, NOW)

        then:
        1 * repository.findById('tr') >> asked
        1 * ledger.record(*_) >> new LedgerAnswer.Recorded()
        1 * repository.findByIdForUpdate(*_) >> asked.returned('AC04', NOW)
        1 * repository.update(*_) >> { tx, transfer -> saved = transfer }
        with(saved as WaitingTransfer.Return) {
            before() instanceof BankTransfer.Settled
            reasonCode() == 'AC04'
        }
    }

    def "an answer that comes after the transfer #moved changes nothing"() {
        when:
        def answered = service.carryOut('tr', Duration.ZERO, LIMIT, NOW)

        then:
        answered.empty
        1 * repository.findById('tr') >> new WaitingTransfer.Deliver(IN_PROGRESS, NOW)
        1 * ledger.record(*_) >> new LedgerAnswer.Recorded()
        1 * repository.findByIdForUpdate(*_) >> row
        0 * repository.update(*_)

        where:
        moved                       | row
        'got it from another call'  | new BankTransfer.Settled('tr', IN_PROGRESS.quote(), PRICE, null)
        'waits for its next request' | new WaitingTransfer.Return(new BankTransfer.Settled('tr', IN_PROGRESS.quote(), PRICE, null), null, NOW)
    }

    def "without an answer the transfer keeps waiting, and the caller is told to ask again"() {
        when:
        service.carryOut('tr', Duration.ZERO, LIMIT, NOW)

        then:
        def missing = thrown(LedgerDidNotAnswerException)
        missing.message == 'The ledger did not answer the request of transfer tr: too late'
        1 * repository.findById('tr') >> new WaitingTransfer.Deliver(IN_PROGRESS, NOW)
        1 * ledger.record(*_) >> new LedgerAnswer.NoAnswer('too late')
        0 * repository._
    }

    def "a later request that the ledger answers with #answer keeps waiting, and is not asked again"() {
        when:
        def answered = service.carryOut('tr', Duration.ZERO, LIMIT, NOW)

        then:
        answered.empty
        1 * repository.findById('tr') >> new WaitingTransfer.Deliver(IN_PROGRESS, NOW)
        1 * ledger.record(*_) >> answer
        0 * repository._

        where:
        answer << [new LedgerAnswer.Error('wrong order'), new LedgerAnswer.Refused(INSUFFICIENT_FUNDS), new LedgerAnswer.Refused(CLOSED)]
    }

    def "a #kind request that waits for #minutes minutes is #handled"() {
        when:
        service.carryOut('tr', Duration.ZERO, LIMIT, NOW)

        then:
        1 * repository.findById('tr') >> waiting
        calls * ledger.record(*_) >> new LedgerAnswer.Error('any')

        where:
        kind    | minutes | calls | waiting
        'first' | 15      | 1     | new FirstRequest.Send(IN_PROGRESS, NOW - LIMIT)
        'first' | 16      | 0     | new FirstRequest.Send(IN_PROGRESS, NOW - Duration.ofMinutes(16))
        'later' | 16      | 1     | new WaitingTransfer.Deliver(IN_PROGRESS, NOW - Duration.ofMinutes(16))
        handled = calls ? 'carried out' : 'left to the job'
    }

    def "money that the ledger took for a bank payment of #minutes minutes #described"() {
        given:
        def waiting = new FirstRequest.Send(IN_PROGRESS, NOW - Duration.ofMillis(millis))

        when:
        def saved = service.saveAnswer(waiting, new LedgerAnswer.Recorded(), NOW - LIMIT, NOW)

        then:
        saved.get() == next
        1 * repository.findByIdForUpdate(_ as DbTransaction, 'tr') >> waiting
        1 * repository.update(_ as DbTransaction, next)

        where:
        minutes        | millis              | next
        'exactly 15'   | LIMIT.toMillis()     | new WaitingForBank(IN_PROGRESS, BankRequest.SEND_TO_BANK, NOW)
        'more than 15' | LIMIT.toMillis() + 1 | new WaitingTransfer.Return(IN_PROGRESS, 'AB03', NOW)
        described = next instanceof WaitingForBank ? 'goes to the bank' : 'goes back'
    }

    def "a new bank payment that the ledger took at once goes to the bank, although the database rounds its time down"() {
        given:
        def rounded = IN_PROGRESS.quote().expiresAt().minusSeconds(1)
        FirstRequest.Send saved = null

        when:
        def created = service.create('q', InstantSource.fixed(rounded.plusNanos(999)))

        then:
        created.status() == TransferStatus.IN_PROGRESS
        1 * repository.findByQuoteId('q') >> Optional.empty()
        1 * repository.insert(_ as DbTransaction, _ as FirstRequest.Send) >> { tx, transfer -> saved = transfer }
        1 * ledger.record(_ as String, _ as LedgerRequest.Send) >> new LedgerAnswer.Recorded()
        1 * repository.findByIdForUpdate(_ as DbTransaction, _ as String) >> { new FirstRequest.Send(saved.sent(), rounded) }
        1 * repository.update(_ as DbTransaction, _ as WaitingForBank)
    }

    def "a request that the ledger does not have is saved again as it is"() {
        given:
        def waiting = new WaitingTransfer.Deliver(IN_PROGRESS, NOW)

        when:
        def saved = service.saveAnswer(waiting, new LedgerAnswer.Missing(), NOW - LIMIT, NOW.plusSeconds(400))

        then:
        saved.empty
        1 * repository.findByIdForUpdate(_ as DbTransaction, 'tr') >> waiting
        1 * repository.update(_ as DbTransaction, waiting)
    }

    def "#answer to a request that is not waited for any more changes nothing"() {
        when:
        def saved = service.saveAnswer(new WaitingTransfer.Deliver(IN_PROGRESS, NOW), answer, NOW - LIMIT, NOW)

        then:
        saved.empty
        1 * repository.findByIdForUpdate(*_) >> new WaitingTransfer.Return(new BankTransfer.Settled('tr', IN_PROGRESS.quote(), PRICE, null), null, NOW)
        0 * repository.update(*_)

        where:
        answer << [new LedgerAnswer.Missing(), new LedgerAnswer.Recorded()]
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
