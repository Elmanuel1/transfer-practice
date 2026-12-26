package com.example.transfers.services.ledger

import com.example.transfers.Samples
import com.example.transfers.database.DbTransaction
import com.example.transfers.models.accountbalance.AccountBalance
import com.example.transfers.models.accountbalance.AccountBalanceId
import com.example.transfers.models.ledger.LedgerAnswer
import com.example.transfers.models.ledger.TransferMovement
import com.example.transfers.models.transfer.BankTransfer
import com.example.transfers.models.quote.Price
import com.example.transfers.repositories.ledger.LedgerRepository
import com.example.transfers.services.account.AccountService
import com.example.transfers.services.accountbalance.AccountBalanceService
import spock.lang.Specification

import static com.example.transfers.models.currency.Currency.*

class LedgerServiceSpec extends Specification {

    static final Price PRICE = new Price(3, 1.0, 300, USD)
    static final BankTransfer TRANSFER = new BankTransfer.Pending(
            'tr', Samples.quote(Samples.order('acc', 300), PRICE), PRICE)

    def tx = new DbTransaction()
    def repository = Mock(LedgerRepository)
    def balances = Mock(AccountBalanceService)
    def ledger = new LedgerServiceImpl(repository, Stub(AccountService), balances)

    def "several transactions save the balance once and are inserted together"() {
        given:
        def transactions = TransferMovement.post(TRANSFER) + TransferMovement.giveBack(TRANSFER)

        when:
        def answer = ledger.record(tx, [Samples.balance(1000, 303)], transactions)

        then:
        1 * balances.save(tx, Samples.balance(997, 0))
        1 * repository.insertAll(tx, transactions)
        0 * _
        answer == new LedgerAnswer.Recorded()
    }

    def "with too little money on one balance, no balance is saved"() {
        given: "a balance that is fine comes first"
        def fine = new AccountBalance(new AccountBalanceId('another', USD), 0, 0)

        when:
        def answer = ledger.record(tx, [fine, Samples.balance(302, 0)], TransferMovement.hold(TRANSFER))

        then:
        0 * _
        answer == new LedgerAnswer.InsufficientFunds(new AccountBalanceId('acc', USD))
    }

    def "an event that moves no money touches neither the balance nor the ledger"() {
        when:
        ledger.record(tx, [Samples.balance(1000, 303)], [])

        then:
        0 * _
    }
}
