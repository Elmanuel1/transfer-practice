package com.example.transfers.apis.transfer

import com.example.transfers.Samples
import java.time.LocalDate
import java.time.ZoneOffset
import com.example.transfers.ApiSpecification
import org.springframework.test.context.TestPropertySource
import spock.lang.Timeout

// Without a fee, so the amounts show only what the bank does.
@TestPropertySource(properties = 'transfers.fee-rate=0')
class TransferApiSpec extends ApiSpecification {

    def "account #id starts with #expected"() {
        when:
        def account = get("/accounts/$id").body

        then:
        account.keySet() == ['id', 'holder', 'balances'] as Set
        account.balances == expected.collect { currency, amount ->
            [currency: currency, postedBalance: amount, availableBalance: amount]
        }

        where:
        id      | expected
        'acc_1' | [EUR: 200, USD: 1000]
        'acc_2' | [USD: 50]
        'acc_3' | [CAD: 500]
        'acc_4' | [EUR: 200]
    }

    def "a quote moves no money, and the transfer made from it lowers only the available balance"() {
        given:
        def account = newAccount(1000)

        when:
        def quote = createQuote(order(account, 300))

        then:
        quote.status == 201
        quote.body == [id: quote.body.id, accountId: account, amount: 300, currency: 'USD', counterparty: Samples.ADA_JSON,
                       paymentDate: LocalDate.now(ZoneOffset.UTC).toString(), fee: 0, exchangeRate: 1, receivedAmount: 300,
                       receivedCurrency: 'USD', expiresAt: quote.body.expiresAt]
        get("/quotes/${quote.body.id}").body == quote.body
        balances(account) == [1000, 1000]
        "${quote.body.amount}" == '300.00'

        when:
        def reply = createTransfer(quote.body.id)

        then:
        reply.status == 201
        reply.body == [id: reply.body.id, status: 'PENDING', exchangeRate: 1, receivedAmount: 300, quote: quote.body]
        get("/transfers/${reply.body.id}").body == reply.body
        balances(account) == [1000, 700]

        and: "the same quote again gives the same transfer, and holds nothing more"
        createTransfer(quote.body.id).with { [it.status, it.body] } == [201, reply.body]
        balances(account) == [1000, 700]
    }

    def "a transfer can use exactly the available balance, and not one cent more"() {
        given:
        def account = newAccount(1000)

        expect:
        sendOut(account, 1001).status == 422
        sendOut(account, 1000).status == 201
        sendOut(account, 1).status == 422
        balances(account) == [1000, 0]
    }

    def "the same key with the same body returns the first quote, also once it is used"() {
        given:
        def account = newAccount(1000)
        def key = UUID.randomUUID().toString()

        when:
        def first = createQuote(order(account, 600), key)
        def second = createQuote(order(account, 600.00), key)

        then:
        second.status == 201
        second.body == first.body
        createTransfer(first.body.id).status == 201
        createQuote(order(account, 600), key).body == first.body
        balances(account) == [1000, 400]
    }

    def "the same key with another #field is refused"() {
        given:
        def account = newAccount(1000)
        def key = UUID.randomUUID().toString()
        createQuote(order(account, 100), key)

        expect:
        createQuote(order(account, 100) + [(field): value], key).status == 422
        balances(account) == [1000, 1000]

        where:
        field              | value
        'amount'           | 101
        'counterparty'     | Samples.ADA_JSON + [name: 'Grace']
        'counterparty'     | Samples.ADA_JSON + [accountNumber: 'DE1']
        'message'          | 'Invoice 123'
        'paymentDate'      | LocalDate.now(ZoneOffset.UTC).plusDays(2).toString()
        'currency'         | 'CAD'
        'receivedCurrency' | 'EUR'
    }

    def "the same key is refused when the repeat #change #field, also with the value we would fill in"() {
        given:
        def left = order(newAccount(1000), 100)
        def given = left + [(field): value]
        def (first, repeat) = change == 'leaves out' ? [given, left] : [left, given]
        def key = UUID.randomUUID().toString()

        expect:
        createQuote(first, key).status == 201
        createQuote(repeat, key).status == 422
        createQuote(first, key).status == 201

        where:
        [change, [field, value]] << [
                ['leaves out', 'adds'],
                [['receivedCurrency', 'USD'], ['paymentDate', LocalDate.now(ZoneOffset.UTC).toString()], ['maxRateChangePercent', 5]]
        ].combinations()
    }

    def "the same key from two accounts creates one quote for each"() {
        given:
        def first = newAccount(1000)
        def second = newAccount(1000)
        def key = UUID.randomUUID().toString()

        when:
        def replies = [first, second].collect { createQuote(order(it, 100), key) }

        then:
        replies*.status == [201, 201]
        replies*.body*.accountId == [first, second]
        createQuote(order(second, 100), key).body == replies[1].body
        [first, second].collect { balances(it) } == [[1000, 1000], [1000, 1000]]
    }

    def "a key whose request was refused can be used again"() {
        given:
        def account = newAccount(1000)
        def key = UUID.randomUUID().toString()

        expect:
        createQuote(order(account, 500) + [currency: 'CAD'], key).status == 422
        createQuote(order(account, 500), key).status == 201
    }

    def "an unknown account is 404 and another currency is 422"() {
        expect:
        createQuote(order('acc_unknown', 1)).status == 404
        createQuote(order('acc_3', 1)).status == 422
    }

    def "an invalid body is 400: #body"() {
        expect:
        post('/quotes', body, ['Idempotency-Key': UUID.randomUUID().toString()]).status == 400

        where:
        body << [
                '{}',
                'not json',
                '{"amount":1,"currency":"USD","counterparty":{"name":"Ada","accountNumber":"DE1","bank":"DEUTDEFF"}}',
                '{"accountId":"acc_1","currency":"USD","counterparty":{"name":"Ada","accountNumber":"DE1","bank":"DEUTDEFF"}}',
                '{"accountId":"acc_1","amount":0,"currency":"USD","counterparty":{"name":"Ada","accountNumber":"DE1","bank":"DEUTDEFF"}}',
                '{"accountId":"acc_1","amount":10000000000.01,"currency":"USD","counterparty":{"name":"Ada","accountNumber":"DE1","bank":"DEUTDEFF"}}',
                '{"accountId":"acc_1","amount":9223372036854775807,"currency":"USD","counterparty":{"name":"Ada","accountNumber":"DE1","bank":"DEUTDEFF"}}',
                '{"accountId":"acc_1","amount":1,"currency":"USD","counterparty":{"name":"Ada","accountNumber":"DE1","bank":"DEUTDEFF"},"receivedCurrency":"eur"}',
                '{"accountId":"acc_1","amount":-5,"currency":"USD","counterparty":{"name":"Ada","accountNumber":"DE1","bank":"DEUTDEFF"}}',
                '{"accountId":"acc_1","amount":10.555,"currency":"USD","counterparty":{"name":"Ada","accountNumber":"DE1","bank":"DEUTDEFF"}}',
                '{"accountId":"acc_1","amount":"10","currency":"USD","counterparty":{"name":"Ada","accountNumber":"DE1","bank":"DEUTDEFF"}}',
                '{"accountId":"acc_1","amount":1,"currency":"usd","counterparty":{"name":"Ada","accountNumber":"DE1","bank":"DEUTDEFF"}}',
                '{"accountId":"acc_1","amount":1,"currency":"XYZ","counterparty":{"name":"Ada","accountNumber":"DE1","bank":"DEUTDEFF"}}',
                '{"accountId":"acc_1","amount":1,"currency":4,"counterparty":{"name":"Ada","accountNumber":"DE1","bank":"DEUTDEFF"}}',
                '{"accountId":"acc_1","amount":1,"currency":"4","counterparty":{"name":"Ada","accountNumber":"DE1","bank":"DEUTDEFF"}}',
                '{"accountId":"acc_1","amount":1,"currency":"USD","counterparty":"Ada"}',
                '{"accountId":"acc_1","amount":1,"currency":"USD","counterparty":{}}',
                '{"accountId":"acc_1","amount":1,"currency":"USD","counterparty":{"name":"A\\u0000","accountNumber":"DE1","bank":"DEUTDEFF"}}',
                '{"accountId":"acc_1","amount":1,"currency":"USD","counterparty":{"name":"Ada"}}',
                '{"accountId":"acc_1","amount":1,"currency":"USD","counterparty":{"name":" ","accountNumber":"DE1","bank":"DEUTDEFF"}}',
                '{"accountId":"acc_1","amount":1,"currency":"USD","counterparty":{"name":"Ada","accountNumber":"DE 1","bank":"DEUTDEFF"}}',
                '{"accountId":"acc_1","amount":1,"currency":"USD","counterparty":{"name":"Ada","accountNumber":"DE1","bank":"Deutsche"}}',
                '{"accountId":"acc_1","amount":1,"currency":"USD","counterparty":{"accountId":"acc_2","name":"Ada","accountNumber":"DE1","bank":"DEUTDEFF"}}',
                '{"accountId":"acc_1","amount":1,"currency":"USD","counterparty":{"accountId":"acc_2"},"paymentDate":"tomorrow"}',
                """{"accountId":"acc_1","amount":1,"currency":"USD","counterparty":{"accountId":"acc_2"},"message":"${'m' * 141}"}""",
        ]
    }

    // A check that tries every split of the text takes over 10 seconds for this one.
    @Timeout(5)
    def "a very long name with a line break at the end is refused at once"() {
        expect:
        createQuote(order('acc_1', 1) + [counterparty: Samples.ADA_JSON + [name: 'a' * 40_000 + '\n']]).status == 400
    }

    def "a missing or blank key is 400"() {
        expect:
        post('/quotes', order('acc_1', 1)).status == 400
        createQuote(order('acc_1', 1), ' ').status == 400
    }

    def "a transfer without a quote id is 400: #body"() {
        expect:
        post('/transfers', body).status == 400

        where:
        body << ['{}', 'not json', '{"quoteId":null}', '{"quoteId":" "}', '{"quoteId":"a\\u0000"}']
    }

    def "an unknown quote, transfer or account is 404"() {
        expect:
        get('/quotes/qt_unknown').status == 404
        createTransfer('qt_unknown').status == 404
        get('/transfers/tr_unknown').status == 404
        get('/accounts/acc_unknown').status == 404
    }

    def "a refused request names every field that is wrong"() {
        expect:
        createQuote(order('acc_1', 0) + [counterparty: [name: 'Ada']]).body.detail.with {
            it.contains('amount must be greater than 0') &&
                    it.contains('counterparty.receiver must be either an accountId, or a name, an accountNumber and a bank')
        }
        createQuote(order('acc_1', 1), 'k' * 256).body.detail == 'Idempotency-Key must have at most 255 characters'
    }
}
