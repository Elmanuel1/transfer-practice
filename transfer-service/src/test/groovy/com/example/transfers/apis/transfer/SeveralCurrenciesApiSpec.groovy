package com.example.transfers.apis.transfer

import com.example.transfers.ApiSpecification
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource

class SeveralCurrenciesApiSpec extends ApiSpecification {

    static final File RATES = File.createTempFile('rates', '.properties')

    @DynamicPropertySource
    static void rates(DynamicPropertyRegistry registry) {
        registry.add('exchange-rates.file') { RATES.toString() }
    }

    def setupSpec() {
        RATES.text = 'USD.EUR=0.92\nEUR.USD=1.05'
    }

    def cleanupSpec() {
        RATES.delete()
    }

    def "each currency has its own money: spending one leaves the other as it is"() {
        given:
        def account = dollarsAndEuros(100, 100)

        expect:
        createTransfer(createQuote(order(account, 100) + [currency: 'EUR']).body.id).with { [it.status, it.body.detail] } ==
                [422, "Account $account has too little available EUR".toString()]
        createTransfer(createQuote(order(account, 50) + [currency: 'EUR']).body.id).body.status == 'PENDING'
        balances(account, 'USD') == [100, 100]
        balances(account, 'EUR') == [100, 49.5]
    }

    def "money goes from one currency to another inside one account"() {
        given:
        def account = dollarsAndEuros(1000, 0)

        when:
        def transfer = createTransfer(send(account, account, 'USD', 'EUR').body.id).body

        then:
        transfer.status == 'COMPLETED'
        balances(account, 'USD') == [899, 899]
        balances(account, 'EUR') == [92, 92]
        get("/accounts/$account/ledger").body == [
                [transferId: transfer.id, amount: -101, currency: 'USD'], [transferId: transfer.id, amount: 92, currency: 'EUR']]
    }

    def "sending #sent to an account with #held, asked for #asked: #status, received #received"() {
        given:
        def from = dollarsAndEuros(1000, 1000)
        def to = newAccount(0, held[0])
        held.drop(1).each { addBalance(to, 0, it) }

        when:
        def quote = send(from, to, sent, asked)

        then:
        [quote.status, quote.body.receivedCurrency] == [status, received]

        where:
        sent  | held           | asked | status | received
        'USD' | ['EUR']        | null  | 201    | 'EUR'
        'USD' | ['EUR', 'USD'] | null  | 201    | 'USD'
        'EUR' | ['EUR', 'USD'] | null  | 201    | 'EUR'
        'USD' | ['EUR', 'USD'] | 'EUR' | 201    | 'EUR'
        'USD' | ['EUR', 'USD'] | 'JPY' | 422    | null
        'USD' | ['CAD', 'EUR'] | null  | 422    | null
    }

    def "one account cannot send to itself in the same currency"() {
        given:
        def account = dollarsAndEuros(1000, 1000)

        expect:
        send(account, account, 'USD', asked).status == 422

        where:
        asked << [null, 'USD']
    }

    def "one key with another currency is refused"() {
        given:
        def account = dollarsAndEuros(1000, 1000)
        def key = UUID.randomUUID().toString()

        expect:
        createQuote(order(account, 100), key).status == 201
        createQuote(order(account, 100) + [currency: 'EUR'], key).status == 422
    }

    private String dollarsAndEuros(BigDecimal dollars, BigDecimal euros) {
        def account = newAccount(dollars)
        addBalance(account, euros, 'EUR')
        account
    }

    private Reply send(String from, String to, String currency, String received) {
        createQuote([accountId: from, amount: 100, currency: currency, counterparty: [accountId: to], receivedCurrency: received])
    }
}
