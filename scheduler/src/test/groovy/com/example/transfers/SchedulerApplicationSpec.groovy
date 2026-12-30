package com.example.transfers

import com.example.ledger.LedgerAppRunner
import com.example.transfers.models.transfer.TransferStatus
import com.example.transfers.services.quote.QuoteService
import com.example.transfers.services.transfer.TransferService
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import spock.lang.Specification
import spock.util.concurrent.PollingConditions

import java.time.Instant
import java.time.InstantSource
import java.time.temporal.ChronoUnit

import static com.example.transfers.models.quote.TransferOrder.dayOf

@SpringBootTest(properties = 'transfers.send-due-every=100ms')
class SchedulerApplicationSpec extends Specification {

    @DynamicPropertySource
    static void ledger(DynamicPropertyRegistry settings) {
        LedgerAppRunner.useIn(settings)
    }

    @Autowired
    JdbcClient jdbc

    @Autowired
    QuoteService quotes

    @Autowired
    TransferService transfers

    def "the running app sends a transfer whose payment date has come, and leaves a later one"() {
        given: "one created yesterday for today, and one for tomorrow"
        def now = Instant.now()
        def yesterday = now.minus(1, ChronoUnit.DAYS)
        def due = scheduled(yesterday, now)
        def later = scheduled(now, now.plus(1, ChronoUnit.DAYS))

        expect:
        new PollingConditions(timeout: 10).eventually {
            assert transfers.find(due).status() == TransferStatus.IN_PROGRESS
        }
        transfers.find(later).status() == TransferStatus.SCHEDULED
        LedgerComparison.agree(jdbc, LedgerAppRunner.JDBC)
    }

    private String scheduled(Instant createdAt, Instant paidAt) {
        def order = SampleData.order('acc_1', 10, SampleData.ADA, null, dayOf(paidAt))
        def quote = quotes.create(UUID.randomUUID().toString(), order, createdAt)
        transfers.create(quote.id(), InstantSource.fixed(createdAt)).id()
    }
}
