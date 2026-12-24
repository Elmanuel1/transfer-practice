package com.example.transfers.models.ledger

import com.example.transfers.Samples
import com.example.transfers.models.currency.Currency
import com.example.transfers.models.transfer.BankTransfer
import com.example.transfers.models.quote.Counterparty
import com.example.transfers.models.quote.Price
import com.example.transfers.models.transfer.ScheduledTransfer
import spock.lang.Specification

import static com.example.transfers.models.currency.Currency.*

class TransferMovementSpec extends Specification {

    static final BankTransfer PLAIN = transfer(USD, 300)
    static final BankTransfer CONVERTED = transfer(EUR, 276)

    def "#kind in one currency: #entries, with parent #parent"() {
        expect:
        movement.size() == 1
        movement[0].kind() == kind
        movement[0].id() == "tr:$kind"
        movement[0].parentLedgerTransactionId() == parent
        amounts(movement[0]) == entries

        where:
        movement                         | kind                          | parent    | entries
        TransferMovement.hold(PLAIN)     | LedgerTransactionKind.HOLD    | null      | [acc: -303, bank_clearing_PARTNER_USD: 300, fee_income_USD: 3]
        TransferMovement.post(PLAIN)     | LedgerTransactionKind.POST    | 'tr:HOLD' | [acc: -303, bank_clearing_PARTNER_USD: 300, fee_income_USD: 3]
        TransferMovement.cancel(PLAIN)   | LedgerTransactionKind.CANCEL  | 'tr:HOLD' | [acc: 303, bank_clearing_PARTNER_USD: -300, fee_income_USD: -3]
        TransferMovement.giveBack(PLAIN) | LedgerTransactionKind.REVERSE | 'tr:POST' | [acc: 300, bank_clearing_PARTNER_USD: -300]
    }

    def "between two currencies there is one transaction for each, and our exchange accounts stand between them"() {
        when:
        def (euros, dollars) = TransferMovement.post(CONVERTED)

        then:
        [euros.id(), euros.parentLedgerTransactionId(), amounts(euros)] ==
                ['tr:POST:EUR', 'tr:HOLD:EUR', [exchange_EUR: -276, bank_clearing_PARTNER_EUR: 276]]
        [dollars.id(), dollars.parentLedgerTransactionId(), amounts(dollars)] ==
                ['tr:POST', 'tr:HOLD', [acc: -303, exchange_USD: 300, fee_income_USD: 3]]
    }

    def "a scheduled transfer inside is held in transit, and no bank has a part in it"() {
        given:
        def price = new Price(3, 1, 300, USD)
        def order = Samples.order('acc', 300, new Counterparty.OurAccount('acc_b'), USD)

        expect:
        amounts(TransferMovement.hold(new ScheduledTransfer('tr', Samples.quote(order, price, null)))[0]) ==
                [acc: -303, in_transit_USD: 300, fee_income_USD: 3]
    }

    private static BankTransfer transfer(Currency receivedCurrency, BigDecimal received) {
        def price = new Price(3, 0.92, received, receivedCurrency)
        new BankTransfer.Pending('tr', Samples.quote(Samples.order('acc', 300, Samples.ADA, receivedCurrency), price), price)
    }

    private static Map<String, BigDecimal> amounts(LedgerTransaction transaction) {
        transaction.entries().collectEntries { [it.accountId(), it.amount()] }
    }
}
