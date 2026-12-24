package com.example.ledger.models.accountbalance

import com.example.transfers.models.accountbalance.AccountBalance
import com.example.transfers.models.accountbalance.AccountBalanceId
import com.example.transfers.models.currency.Currency
import spock.lang.Specification

class RememberedBalancesSpec extends Specification {

    def balances = new RememberedBalances(3)

    def "it says which ones are missing, and keeps the newest of each"() {
        when:
        balances.addAll([balance('a', 1), balance('b', 2)])
        balances.addAll([balance('a', 3)])

        then:
        balances.missing(ids('a', 'b', 'c')) == ids('c')
        balances.of(ids('a', 'c')) == [balance('a', 3)]

        when:
        balances.clear()

        then:
        balances.missing(ids('a', 'b')) == ids('a', 'b')
    }

    def "with too many, those that were used the longest ago go first, and none that a batch has just asked for"() {
        given:
        balances.addAll([balance('a', 1), balance('b', 1), balance('c', 1)])

        when:
        def missing = balances.missing(ids('a', 'new'))
        balances.addAll([balance('new', 1)])

        then:
        missing == ids('new')
        balances.missing(ids('a', 'b', 'c', 'new')) == ids('b')
    }

    private static AccountBalance balance(String account, BigDecimal posted) {
        new AccountBalance(ids(account).first(), posted, 0.0)
    }

    private static Set<AccountBalanceId> ids(String... accounts) {
        accounts.collect { new AccountBalanceId(it, Currency.USD) } as Set
    }
}
