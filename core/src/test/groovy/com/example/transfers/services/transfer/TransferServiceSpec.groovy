package com.example.transfers.services.transfer

import com.example.transfers.Samples
import com.example.transfers.database.Database
import com.example.transfers.exception.InsufficientFundsException
import com.example.transfers.models.accountbalance.AccountBalanceId
import com.example.transfers.models.ledger.LedgerAnswer
import com.example.transfers.models.quote.Price
import com.example.transfers.models.transfer.BankTransfer
import com.example.transfers.models.transfer.WaitingTransfer
import com.example.transfers.repositories.transfer.TransferRepository
import com.example.transfers.services.accountbalance.AccountBalanceService
import com.example.transfers.services.ledger.LedgerService
import com.example.transfers.services.quote.QuoteService
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.SimpleTransactionStatus
import spock.lang.Specification

import java.time.Duration
import java.time.Instant

import static com.example.transfers.models.currency.Currency.USD

class TransferServiceSpec extends Specification {

    static final Price PRICE = new Price(3, 1.0, 300, USD)
    static final BankTransfer.Pending PENDING = new BankTransfer.Pending('tr', Samples.quote(Samples.order('acc', 300), PRICE), PRICE)

    def "a later request is never refused: with too little money it fails and keeps waiting"() {
        given:
        def waiting = new WaitingTransfer.Deliver(PENDING, Instant.now())
        def repository = Mock(TransferRepository)
        def ledger = Stub(LedgerService) {
            record(*_) >> new LedgerAnswer.InsufficientFunds(new AccountBalanceId('acc', USD))
        }
        def transactions = Mock(PlatformTransactionManager)
        def service = new TransferServiceImpl(
                repository, Stub(AccountBalanceService), Stub(QuoteService), ledger, new Database(transactions))

        when:
        service.carryOut('tr', Duration.ZERO, Instant.now())

        then:
        thrown(InsufficientFundsException)
        1 * repository.findById('tr') >> waiting
        1 * repository.findByIdForUpdate(*_) >> waiting
        0 * repository.update(*_)
        1 * transactions.getTransaction(*_) >> new SimpleTransactionStatus()
        1 * transactions.rollback(*_)
        0 * transactions.commit(*_)
    }
}
