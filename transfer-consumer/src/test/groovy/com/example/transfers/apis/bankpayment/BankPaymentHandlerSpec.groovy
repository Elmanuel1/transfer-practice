package com.example.transfers.apis.bankpayment

import com.example.bankclient.clients.BankProxyClient
import com.example.bankclient.exception.BankProxyFailedException
import com.example.bankclient.models.payment.CancelledBy
import com.example.bankclient.models.payment.PaymentAnswer
import com.example.bankclient.models.payment.PaymentOrder
import com.example.bankclient.models.payment.Receiver
import com.example.bankclient.models.payment.Sender
import com.example.transfers.config.RequestHandler
import com.example.transfers.exception.BankProxyDidNotAnswerException
import com.example.transfers.services.transfer.TransferService
import io.micrometer.core.instrument.MeterRegistry
import org.spockframework.spring.SpringBean
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.annotation.DirtiesContext
import spock.lang.Specification

import java.time.Instant

import static com.example.transfers.WaitingPayment.save
import static com.example.transfers.WaitingPayment.state
import static com.example.transfers.WaitingPayment.version
import static com.example.transfers.models.bank.Bank.NORTH
import static com.example.transfers.models.bank.Bank.PARTNER
import static com.example.transfers.models.currency.Currency.EUR

// The app, with a mock for the proxies of the banks. The ledger is down, because nothing here needs it.
@DirtiesContext
@SpringBootTest(properties = ['spring.kafka.admin.auto-create=false', 'spring.kafka.listener.auto-startup=false',
        'ledger.client.writer-target=static://127.0.0.1:1', 'ledger.client.reader-target=static://127.0.0.1:1'])
class BankPaymentHandlerSpec extends Specification {

    @SpringBean
    BankProxyClient bankProxyClient = Mock()

    @Autowired
    @Qualifier('waitingTransferHandler')
    RequestHandler transfers

    @Autowired
    @Qualifier('partnerPaymentHandler')
    RequestHandler partner

    @Autowired
    @Qualifier('northPaymentHandler')
    RequestHandler north

    @Autowired
    TransferService transferService

    @Autowired
    JdbcClient jdbc

    @Autowired
    MeterRegistry registry

    def "a message #status whose last try got no answer has a counter from the start"() {
        expect:
        registry.get('transfer.requests.exhausted').tag('request', status).counter().count() == 0

        where:
        status << ['IN_PROGRESS', 'PAID', 'NOT_PAID', 'FAILED', 'CANCELLED']
    }

    def "a payment goes to the proxy of its bank with all that the bank needs, and waits for the result"() {
        given:
        def id = save(jdbc, [request: 'SEND_TO_BANK', bank: bank.name()])

        when:
        transfers.handle(id, 'SEND_TO_BANK')

        then:
        1 * bankProxyClient.send(bank, { PaymentOrder order ->
            order.id() == id && order.amount() == 9.20 && order.currency() == EUR && order.message() == 'rent' &&
                    order.sender() == new Sender('acc_1', 'Alice Martin', '12 Pine Street', '10001', 'New York', 'US') &&
                    order.receiver() == new Receiver('Bo', 'DEUTDEFF', 'DE89370400440532013000')
        }) >> new PaymentAnswer.InProgress(false)
        0 * bankProxyClient._
        state(jdbc, id) == ['IN_PROGRESS', 'RESULT', null, null]

        where:
        bank << [PARTNER, NORTH]
    }

    def "a payment that the proxy only saved keeps waiting to be sent, and the row stays as it is"() {
        given:
        def id = save(jdbc, [request: 'SEND_TO_BANK'])
        def before = version(jdbc, id)
        bankProxyClient.send(*_) >> new PaymentAnswer.Pending()

        when:
        transfers.handle(id, 'SEND_TO_BANK')

        then:
        version(jdbc, id) == before
    }

    def "without an answer the message is tried again, and nothing changes"() {
        given:
        def id = save(jdbc, [request: 'SEND_TO_BANK'])
        def before = version(jdbc, id)
        bankProxyClient.send(*_) >> new PaymentAnswer.NoAnswer('DEADLINE_EXCEEDED')

        when:
        transfers.handle(id, 'SEND_TO_BANK')

        then:
        thrown(BankProxyDidNotAnswerException)
        version(jdbc, id) == before
    }

    def "one that #what is not sent"() {
        given:
        def id = save(jdbc, row)

        when:
        transfers.handle(id, message)

        then:
        0 * bankProxyClient._

        where:
        what                             | message        | row
        'waits for more than 10 minutes' | 'SEND_TO_BANK' | [request: 'SEND_TO_BANK', minutes: 11]
        'is at the bank already'         | 'SEND_TO_BANK' | [request: 'RESULT']
        'is waiting for its result'      | 'RESULT'       | [request: 'RESULT']
        'waits for the ledger by now'    | 'SEND_TO_BANK' | [request: 'DELIVER']
        'waits for nothing'              | 'RESULT'       | [status: 'SETTLED']
    }

    def "a customer cancels one that waits for #request: the proxy is asked, and #answer ends as #after"() {
        given:
        def id = save(jdbc, [request: request])

        when:
        transferService.cancel(id, Instant.now())

        then:
        state(jdbc, id) == ['IN_PROGRESS', request, 'REQUESTED', null]

        when:
        transfers.handle(id, request)

        then:
        (request == 'RESULT' ? 1 : 0) * bankProxyClient.find(PARTNER, [id]) >> [(id): new PaymentAnswer.InProgress(false)]
        1 * bankProxyClient.requestCancellation(PARTNER, id, { it == 9.20 }, EUR) >> answer
        0 * bankProxyClient._
        state(jdbc, id) == after

        where:
        request        | answer                                           || after
        'SEND_TO_BANK' | new PaymentAnswer.Cancelled(CancelledBy.CUSTOMER) || ['IN_PROGRESS', 'RETURN', 'REQUESTED', null]
        'RESULT'       | new PaymentAnswer.Cancelled(CancelledBy.CUSTOMER) || ['IN_PROGRESS', 'RETURN', 'REQUESTED', null]
        'RESULT'       | new PaymentAnswer.InProgress(false)              || ['IN_PROGRESS', 'RESULT', 'REQUESTED', null]
        'RESULT'       | new PaymentAnswer.InProgress(true)               || ['IN_PROGRESS', 'RESULT', 'REJECTED', null]
        'RESULT'       | new PaymentAnswer.Paid()                         || ['IN_PROGRESS', 'DELIVER', 'REJECTED', null]
        'RESULT'       | new PaymentAnswer.NotPaid('AC04')                || ['IN_PROGRESS', 'RETURN', 'REJECTED', 'AC04']
    }

    def "a customer cancels one that was given to the proxy, and it says #answer: nothing is cancelled, and it is #after"() {
        given:
        def id = save(jdbc, [request: 'RESULT', wish: 'REQUESTED'])

        when:
        transfers.handle(id, 'RESULT')

        then:
        1 * bankProxyClient.find(PARTNER, [id]) >> [(id): answer]
        0 * bankProxyClient._
        state(jdbc, id) == after

        where:
        answer                             || after
        new PaymentAnswer.Missing()        || ['IN_PROGRESS', 'RESULT', 'REQUESTED', null]
        new PaymentAnswer.Pending()        || ['IN_PROGRESS', 'RESULT', 'REQUESTED', null]
        new PaymentAnswer.Paid()           || ['IN_PROGRESS', 'DELIVER', 'REJECTED', null]
        new PaymentAnswer.InProgress(true) || ['IN_PROGRESS', 'RESULT', 'REJECTED', null]
    }

    def "the message #status of a proxy is only a hint: #answer is what counts, and the transfer is #after"() {
        given:
        def id = save(jdbc, [request: 'RESULT'])

        when:
        partner.handle(id, status)

        then:
        1 * bankProxyClient.find(PARTNER, [id]) >> [(id): answer]
        0 * bankProxyClient._
        state(jdbc, id) == after

        where:
        status        | answer                                                   || after
        'PAID'        | new PaymentAnswer.Paid()                                 || ['IN_PROGRESS', 'DELIVER', null, null]
        'IN_PROGRESS' | new PaymentAnswer.Paid()                                 || ['IN_PROGRESS', 'DELIVER', null, null]
        'NOT_PAID'    | new PaymentAnswer.NotPaid('AC04')                        || ['IN_PROGRESS', 'RETURN', null, 'AC04']
        'FAILED'      | new PaymentAnswer.NotPaid('AC04')                        || ['IN_PROGRESS', 'RETURN', null, 'AC04']
        'CANCELLED'   | new PaymentAnswer.Cancelled(CancelledBy.TIME_LIMIT)       || ['IN_PROGRESS', 'RETURN', null, 'AB03']
        'CANCELLED'   | new PaymentAnswer.Cancelled(CancelledBy.BANK_UNAVAILABLE) || ['IN_PROGRESS', 'RETURN', null, 'AB07']
        'CANCELLED'   | new PaymentAnswer.Cancelled(CancelledBy.NOT_FOUND)        || ['IN_PROGRESS', 'RETURN', null, 'AB06']
        'CANCELLED'   | new PaymentAnswer.Cancelled(null)                        || ['IN_PROGRESS', 'RETURN', null, null]
        'CANCELLED'   | new PaymentAnswer.Cancelled(CancelledBy.CUSTOMER)         || ['IN_PROGRESS', 'RETURN', 'REQUESTED', null]
        'PAID'        | new PaymentAnswer.Pending()                              || ['IN_PROGRESS', 'RESULT', null, null]
    }

    def "a result that arrives while the transfer still waits to be sent is accepted: #answer ends as #after"() {
        given:
        def id = save(jdbc, [request: 'SEND_TO_BANK'])

        when:
        partner.handle(id, status)

        then:
        1 * bankProxyClient.find(PARTNER, [id]) >> [(id): answer]
        0 * bankProxyClient._
        state(jdbc, id) == after

        where:
        status      | answer                                             || after
        'PAID'      | new PaymentAnswer.Paid()                           || ['IN_PROGRESS', 'DELIVER', null, null]
        'NOT_PAID'  | new PaymentAnswer.NotPaid('AC04')                  || ['IN_PROGRESS', 'RETURN', null, 'AC04']
        'CANCELLED' | new PaymentAnswer.Cancelled(CancelledBy.NOT_FOUND) || ['IN_PROGRESS', 'RETURN', null, 'AB06']
    }

    def "a proxy that says only that it has the payment, or that speaks of one that waits for nothing, is not asked"() {
        given:
        def waiting = save(jdbc, [request: 'SEND_TO_BANK', bank: 'NORTH'])
        def settled = save(jdbc, [status: 'SETTLED', bank: 'NORTH'])

        when:
        north.handle(waiting, 'PENDING')
        north.handle(settled, 'PAID')

        then:
        0 * bankProxyClient._
    }

    def "the same message twice saves one result"() {
        given:
        def id = save(jdbc, [request: 'RESULT'])
        bankProxyClient.find(PARTNER, [id]) >> [(id): new PaymentAnswer.Paid()]
        partner.handle(id, 'PAID')
        def after = version(jdbc, id)

        when:
        partner.handle(id, 'PAID')

        then:
        version(jdbc, id) == after
    }

    def "a customer who cancels while the proxy answers keeps the wish, and the result stands"() {
        given:
        def id = save(jdbc, [request: 'RESULT'])
        bankProxyClient.find(PARTNER, [id]) >> {
            transferService.cancel(id, Instant.now())
            [(id): new PaymentAnswer.Paid()]
        }

        when:
        partner.handle(id, 'PAID')

        then:
        state(jdbc, id) == ['IN_PROGRESS', 'DELIVER', 'REJECTED', null]
    }

    def "a result that the proxy cannot give now is asked for again"() {
        given:
        def id = save(jdbc, [request: 'RESULT'])
        bankProxyClient.find(*_) >> { throw new BankProxyFailedException(PARTNER, new IllegalStateException('down')) }

        when:
        partner.handle(id, 'PAID')

        then:
        thrown(BankProxyFailedException)
        state(jdbc, id) == ['IN_PROGRESS', 'RESULT', null, null]
    }

    def "each bank has a topic of its own"() {
        expect:
        [partner, north]*.topic() == ['partner.public.payments', 'north.public.payments']
        [partner, north].every { it.delays() == transfers.delays() }
    }
}
