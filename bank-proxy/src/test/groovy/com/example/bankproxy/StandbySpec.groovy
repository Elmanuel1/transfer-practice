package com.example.bankproxy

import com.example.bank.generated.FindReturnsRequest
import com.example.bank.generated.PaymentStatus
import com.example.bankproxy.models.message.BankMessage
import com.example.bankproxy.models.payment.PaymentId
import com.example.bankproxy.models.payment.OriginalTransactionReference
import com.example.bankproxy.models.payment.SendReply
import com.example.bankproxy.services.message.MessageService
import com.example.transfers.database.PostgresServer
import io.grpc.Status
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.simple.JdbcClient
import spock.util.concurrent.PollingConditions

import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

// A payment that only the first server has can be lost with it. So nobody is told of it before the standby has it.
class StandbySpec extends ProxySpecification {

    static final JdbcClient SERVER = JdbcClient.create(PostgresServer.dataSource())

    @Autowired
    MessageService messageService

    def soon = new PollingConditions(timeout: 5, delay: 0.01)

    def cleanup() {
        waitForTheStandby(false)
    }

    def "#what is answered only when the standby has it"() {
        given:
        if (exists) {
            send(payment())
        }
        waitForTheStandby(true)

        when:
        def call = CompletableFuture.supplyAsync { finds ? find(id).first().status : send(payment()).status }

        then:
        soon.eventually { assert waiting().size() == 1 }
        !call.done

        when:
        waitForTheStandby(false)

        then:
        call.get(5, TimeUnit.SECONDS) == PaymentStatus.PAYMENT_STATUS_PENDING

        where:
        what                       | exists | finds
        'a new payment'            | false  | false
        'a repeated payment'       | true   | false
        'a payment that is found'  | true   | true
    }

    def "#what waits for the standby, although it saves nothing"() {
        given:
        jdbc.sql('INSERT INTO bank_messages (message_id, payment_id, code) VALUES (?, ?, ?)').params(id, id, 'ACSC').update()
        waitForTheStandby(true)

        when:
        def call = CompletableFuture.runAsync {
            repeatsMessage ? messageService.save(paid()) : proxy.findReturns(FindReturnsRequest.defaultInstance)
        }

        then:
        soon.eventually { assert waiting().size() == 1 }
        !call.done

        when:
        waitForTheStandby(false)

        then:
        call.get(5, TimeUnit.SECONDS) == null

        where:
        what                                   | repeatsMessage
        'the list of the money that came back' | false
        'a message that the bank sends twice'  | true
    }

    def "when the wait for the standby ends early by #how, the caller is told to try again, and the repeat waits too"() {
        given:
        waitForTheStandby(true)

        when:
        def call = CompletableFuture.supplyAsync { failure { send(payment()) }.code }
        soon.eventually { assert waiting().size() == 1 }
        SERVER.sql("SELECT $how(${waiting().first()})").query(Boolean).single()

        then:
        call.get(5, TimeUnit.SECONDS) == Status.Code.UNAVAILABLE

        when:
        def repeat = CompletableFuture.supplyAsync { send(payment()).status }

        then:
        soon.eventually { assert waiting().size() == 1 }
        !repeat.done

        when:
        waitForTheStandby(false)

        then:
        repeat.get(5, TimeUnit.SECONDS) == PaymentStatus.PAYMENT_STATUS_PENDING

        where:
        how << ['pg_cancel_backend', 'pg_terminate_backend']
    }

    private BankMessage paid() {
        new BankMessage(id, new PaymentId(id), 'ACSC', new OriginalTransactionReference(id, null, null, null), new BankMessage.StatusReport(new SendReply.Paid()))
    }

    private static List<Integer> waiting() {
        SERVER.sql("SELECT pid FROM pg_stat_activity WHERE datname = '$BankDatabase.NAME' AND wait_event = 'SyncRep'".toString())
                .query(Integer).list()
    }

    /** With a standby that nobody has started, each commit that writes waits. */
    private static void waitForTheStandby(boolean wait) {
        def name = wait ? 'standby' : ''
        SERVER.sql("ALTER SYSTEM SET synchronous_standby_names = '$name'".toString()).update()
        SERVER.sql('SELECT pg_reload_conf()').query(Boolean).single()
        new PollingConditions(timeout: 5, delay: 0.01).eventually {
            assert SERVER.sql('SHOW synchronous_standby_names').query(String).single() == name
        }
    }
}
