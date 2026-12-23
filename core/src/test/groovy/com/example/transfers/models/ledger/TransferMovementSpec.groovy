package com.example.transfers.models.ledger

import com.example.transfers.Samples
import com.example.transfers.models.currency.Currency
import com.example.transfers.models.transfer.BankTransfer
import com.example.transfers.models.quote.Price
import spock.lang.Specification

import static com.example.transfers.models.currency.Currency.*

class TransferMovementSpec extends Specification {

    static final BankTransfer PLAIN = transfer(USD, 300)
    static final BankTransfer CONVERTED = transfer(EUR, 276)

    def "#kind in one currency: #entries, resolving #resolves"() {
        expect:
        movement.size() == 1
        movement[0].kind() == kind
        movement[0].id() == "tr:$kind"
        movement[0].resolvesId() == resolves
        amounts(movement[0]) == entries

        where:
        movement                         | kind                          | resolves  | entries
        TransferMovement.hold(PLAIN)     | LedgerTransactionKind.HOLD    | null      | [acc: -303, bank_clearing_USD: 300, fee_income_USD: 3]
        TransferMovement.post(PLAIN)     | LedgerTransactionKind.POST    | 'tr:HOLD' | [acc: -303, bank_clearing_USD: 300, fee_income_USD: 3]
        TransferMovement.cancel(PLAIN)   | LedgerTransactionKind.CANCEL  | 'tr:HOLD' | [acc: 303, bank_clearing_USD: -300, fee_income_USD: -3]
        TransferMovement.giveBack(PLAIN) | LedgerTransactionKind.REVERSE | 'tr:POST' | [acc: 300, bank_clearing_USD: -300]
    }

    def "between two currencies there is one transaction for each, and our exchange accounts stand between them"() {
        when:
        def (euros, dollars) = TransferMovement.post(CONVERTED)

        then:
        [euros.id(), euros.resolvesId(), amounts(euros)] ==
                ['tr:POST:EUR', 'tr:HOLD:EUR', [exchange_EUR: -276, bank_clearing_EUR: 276]]
        [dollars.id(), dollars.resolvesId(), amounts(dollars)] ==
                ['tr:POST', 'tr:HOLD', [acc: -303, exchange_USD: 300, fee_income_USD: 3]]
    }

    private static BankTransfer transfer(Currency receivedCurrency, BigDecimal received) {
        def price = new Price(3, 0.92, received, receivedCurrency)
        new BankTransfer.Pending('tr', Samples.quote(Samples.order('acc', 300, Samples.ADA, receivedCurrency), price), price)
    }

    private static Map<String, BigDecimal> amounts(LedgerTransaction transaction) {
        transaction.entries().collectEntries { [it.accountId(), it.amount()] }
    }
}
