package com.example.transfers

class SimultaneousRequestsSpec extends ApiSpecification {

    def "transfers at the same moment never hold more than the available balance"() {
        given:
        def account = newAccount(1000)

        when:
        def replies = atTheSameMoment { sendOut(account, 300) }

        then:
        replies*.status.countBy { it } == [201: 3, 422: REQUESTS - 3]
        balances(account) == [1000, 91]
    }

    def "exchanges in both directions inside one account at the same moment all finish"() {
        given:
        def account = newAccount(1000)
        addBalance(account, 1000, 'EUR')
        def quotes = (1..REQUESTS).collect {
            def (sent, received) = it % 2 ? ['USD', 'EUR'] : ['EUR', 'USD']
            createQuote([accountId: account, amount: 10, currency: sent, counterparty: [accountId: account], receivedCurrency: received]).body
        }

        when:
        def replies = atTheSameMoment { createTransfer(quotes[it].id) }

        then:
        replies*.status.unique() == [201]
        def received = { currency -> quotes.findAll { it.receivedCurrency == currency }*.receivedAmount.sum() }
        balances(account, 'USD') == [1000 - 101 + received('USD')] * 2
        balances(account, 'EUR') == [1000 - 101 + received('EUR')] * 2
    }

    def "one key sent many times at the same moment creates one quote"() {
        given:
        def account = newAccount(1000)
        def key = UUID.randomUUID().toString()

        when:
        def replies = atTheSameMoment { createQuote(order(account, 300), key) }
        def again = createQuote(order(account, 300), key)

        then: 'a copy gets the quote, or a 409 that asks to send it again'
        replies.every { it.status == 409 || it.body == again.body }
        replies*.status.contains(201)
        again.status == 201
        jdbc.sql('SELECT COUNT(*) FROM quotes WHERE account_id = ?').params(account).query(Long).single() == 1
    }

    def "one key sent for different accounts at the same moment creates one quote for each"() {
        given:
        def accounts = (1..REQUESTS).collect { newAccount(1000) }
        def key = UUID.randomUUID().toString()

        when:
        def replies = atTheSameMoment { createQuote(order(accounts[it], 300), key) }

        then:
        replies*.status.unique() == [201]
        replies*.body*.accountId == accounts
    }

    def "one event delivered many times at the same moment applies once"() {
        given:
        def account = newAccount(1000)
        def transfer = pendingTransfer(account, 300)
        def eventId = UUID.randomUUID().toString()

        when:
        def replies = atTheSameMoment { bankEvent(transfer, 'SETTLED', eventId) }

        then:
        replies*.status.unique() == [200]
        balances(account) == [697, 697]
        get("/accounts/$account/ledger").body*.amount == [-303]
    }

    def "one event id used for many transfers at the same moment counts for one of them"() {
        given:
        def account = newAccount(10_000)
        def pending = (1..REQUESTS).collect { pendingTransfer(account, 100) }
        def eventId = UUID.randomUUID().toString()

        when:
        def replies = atTheSameMoment { bankEvent(pending[it], 'SETTLED', eventId) }

        then:
        replies*.status.countBy { it } == [200: 1, 409: REQUESTS - 1]
        get("/accounts/$account/ledger").body*.amount == [-101]
    }

    def "a settlement and a rejection at the same moment: one wins and the other is refused"() {
        given:
        def account = newAccount(1000)
        def transfer = pendingTransfer(account, 300)

        when:
        def replies = atTheSameMoment { bankEvent(transfer, it % 2 ? 'SETTLED' : 'REJECTED') }

        then:
        replies*.status.countBy { it } == [200: 1, 409: REQUESTS - 1]
        balances(account)*.intValue() in [[697, 697], [1000, 1000]]
    }

    def "events and new transfers on one account at the same moment keep the balance right"() {
        given:
        def account = newAccount(10_000)
        def pending = (1..REQUESTS).collect { pendingTransfer(account, 100) }

        when:
        def replies = atTheSameMoment { it % 2 ? bankEvent(pending[it], 'SETTLED') : sendOut(account, 100) }

        then:
        replies*.status.countBy { it } == [200: REQUESTS / 2, 201: REQUESTS / 2]
        balances(account) == [8990, 6970]
        get("/accounts/$account/ledger").body*.amount.sum() == -1010
    }

    def "internal transfers in opposite directions at the same moment all succeed"() {
        given:
        def first = newAccount(10_000)
        def second = newAccount(10_000)

        when:
        def replies = atTheSameMoment { it % 2 ? moveMoney(first, second, 100) : moveMoney(second, first, 100) }

        then:
        replies*.status.unique() == [201]
        balances(first) == [9990, 9990]
        balances(second) == [9990, 9990]
    }

    def "one quote used many times at the same moment moves the money once"() {
        given:
        def from = newAccount(1000)
        def to = newAccount(0)
        def quote = quote(from, to, 100).body.id

        when:
        def replies = atTheSameMoment { createTransfer(quote) }

        then:
        replies*.status.unique() == [201]
        replies*.body*.id.unique().size() == 1

        and: 'a copy can get the transfer while the first request still moves its money'
        replies*.body*.status.every { it in ['PENDING', 'COMPLETED'] }
        createTransfer(quote).body.status == 'COMPLETED'
        balances(from) == [899, 899]
        balances(to) == [100, 100]
    }

    def "internal and bank transfers at the same moment never spend more than the available balance"() {
        given:
        def account = newAccount(1000)
        def other = newAccount(0)

        when:
        def replies = atTheSameMoment { it % 2 ? moveMoney(account, other, 300) : sendOut(account, 300) }

        then:
        replies*.status.count { it != 422 } == 3
        balances(account)[1] == 91
    }
}
