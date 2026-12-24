package com.example.transfers

import com.example.transfers.models.currency.Currency
import com.example.transfers.models.bank.Bank
import com.example.transfers.models.bankevent.BankEvent
import com.example.transfers.models.bankevent.BankEventType
import com.example.transfers.models.transfer.TransferStatus
import com.example.transfers.services.accountbalance.AccountBalanceService
import com.example.transfers.services.ledger.LedgerService
import com.example.transfers.services.quote.QuoteService
import com.example.transfers.services.bankevent.BankEventService
import com.example.transfers.services.transfer.TransferService
import org.springframework.boot.SpringApplication
import org.springframework.context.ConfigurableApplicationContext
import spock.lang.Specification
import spock.lang.TempDir

import java.nio.file.Path
import java.time.Instant

class RestartSpec extends Specification {

    @TempDir
    Path folder

    def "a waiting return, the balances and the key survive a restart"() {
        given:
        def order = Samples.order('acc_1', 300)
        def before = start()
        def quote = before.getBean(QuoteService).create('key', order, Instant.now())
        def transfer = before.getBean(TransferService).create(quote.id(), Instant.now())
        before.getBean(BankEventService).receive(new BankEvent(Bank.PARTNER, 'return', transfer.id(), BankEventType.RETURNED, 'AC04'))
        before.close()

        when:
        def after = start()
        after.getBean(BankEventService).receive(new BankEvent(Bank.PARTNER, 'settle', transfer.id(), BankEventType.SETTLED, null))

        then:
        after.getBean(QuoteService).create('key', order, Instant.now()).id() == quote.id()
        after.getBean(TransferService).create(quote.id(), Instant.now()).with { [it.status(), it.reasonCode()] } == [TransferStatus.RETURNED, 'AC04']
        after.getBean(AccountBalanceService).findAll('acc_1').find { it.currency() == Currency.USD }.posted() == 997
        after.getBean(LedgerService).findPosted('acc_1')*.amount() == [300, -303]

        cleanup:
        after?.close()
    }

    private ConfigurableApplicationContext start() {
        // A database of its own, also when the other tests run on PostgreSQL.
        SpringApplication.run(TransferServiceApplication, '--server.port=0', '--spring.flyway.placeholders.stored=',
                '--spring.datasource.username=sa', '--spring.datasource.password=',
                "--spring.datasource.url=jdbc:h2:file:$folder/transfers;MODE=PostgreSQL;WRITE_DELAY=0".toString())
    }
}
