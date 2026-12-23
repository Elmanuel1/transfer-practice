package com.example.transfers.apis.transfer

import com.example.transfers.ApiSpecification

class CurrencyDecimalsApiSpec extends ApiSpecification {

    def "10.01 dollars become #received #currency, rounded down to the decimals of that currency"() {
        given:
        def account = newAccount(100)
        def quoted = createQuote(order(account, 10.01) + [receivedCurrency: currency]).body

        expect:
        "${quoted.receivedAmount}" == received
        bankEvent(createTransfer(quoted.id).body.id, 'SETTLED').status == 200
        balances(account) == [89.88, 89.88]

        where:
        currency | received
        'USD'    | '10.01'
        'EUR'    | '9.20'
        'JPY'    | '1504'
        'KWD'    | '3.073'
    }

    def "a #currency account pays #amount with a fee of #fee, and #refused is refused"() {
        given:
        def (from, to) = [newAccount(1000, currency), newAccount(0, currency)]
        def quoted = quote(from, to, amount, currency).body
        createTransfer(quoted.id)

        expect:
        [quoted.amount, quoted.fee]*.toString() == [amount, fee]*.toString()
        balances(from)[0].toString() == left
        get("/accounts/$from/ledger").body*.amount*.toString() == [entry]
        quote(from, to, refused, currency).with { [it.status, it.body.detail] } == [400, reason]

        where:
        currency | amount | fee   | left      | entry     | refused | reason
        'JPY'    | 150    | 2     | '848'     | '-152'    | 1.5     | 'JPY has 0 decimals, so 1.5 is not an amount'
        'KWD'    | 1.255  | 0.013 | '998.732' | '-1.268'  | 1.2555  | 'amount numeric value out of bounds (<11 digits>.<3 digits> expected)'
        'USD'    | 1.25   | 0.02  | '998.73'  | '-1.27'   | 1.255   | 'USD has 2 decimals, so 1.255 is not an amount'
    }
}
