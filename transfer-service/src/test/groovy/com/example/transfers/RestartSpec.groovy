package com.example.transfers

import com.example.ledger.LedgerAppRunner
import com.example.transfers.database.PostgresServer
import com.example.transfers.models.bank.Bank
import com.example.transfers.models.bankevent.BankEvent
import com.example.transfers.models.bankevent.BankEventType
import com.example.transfers.models.transfer.TransferStatus
import com.example.transfers.services.account.AccountService
import com.example.transfers.services.bankevent.BankEventService
import com.example.transfers.services.quote.QuoteService
import com.example.transfers.services.transfer.TransferService
import org.springframework.boot.SpringApplication
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.jdbc.core.simple.JdbcClient
import spock.lang.Specification

import java.time.Duration
import java.time.Instant
import java.time.InstantSource

class RestartSpec extends Specification {

    def "a waiting return and the key survive a restart"() {
        given:
        def order = SampleData.order('restarted', 300)
        def sameDatabase = (DatabaseOfItsOwn.create('restarted') + LedgerAppRunner.addresses()).collect { name, value -> "--$name=$value".toString() }
        def before = start(sameDatabase)
        JdbcClient.create(PostgresServer.dataSource('restarted'))
                .sql("INSERT INTO accounts (id, bank, user_id) VALUES ('restarted', 'PARTNER', 'user_1')").update()
        LedgerAppRunner.openAccount('restarted', [USD: 1000])
        def quote = before.getBean(QuoteService).create('key', order, Instant.now())
        def transfer = before.getBean(TransferService).create(quote.id(), InstantSource.system())
        before.getBean(BankEventService).receive(new BankEvent(Bank.PARTNER, 'return', transfer.id(), BankEventType.RETURNED, 'AC04'), Instant.now())
        before.close()

        when:
        def after = start(sameDatabase)
        after.getBean(BankEventService).receive(new BankEvent(Bank.PARTNER, 'settle', transfer.id(), BankEventType.SETTLED, null), Instant.now())
        2.times { after.getBean(TransferService).carryOut(transfer.id(), Duration.ZERO, Duration.ofDays(1), Instant.now()) }

        then:
        after.getBean(QuoteService).create('key', order, Instant.now()).id() == quote.id()
        after.getBean(TransferService).create(quote.id(), InstantSource.system()).with { [it.status(), it.reasonCode()] } == [TransferStatus.RETURNED, 'AC04']
        after.getBean(AccountService).findWithPosted('restarted').balances()*.posted()*.get() == [997]
        after.getBean(AccountService).findEntries('restarted')*.amount() == [300, -3, -300]

        cleanup:
        after?.close()
    }

    private ConfigurableApplicationContext start(List<String> sameDatabase) {
        SpringApplication.run(TransferServiceApplication, ['--server.port=0', *sameDatabase] as String[])
    }
}
