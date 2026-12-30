package com.example.transfers.apis.request

import com.example.transfers.models.currency.Currency
import spock.lang.Specification

import java.util.regex.Pattern

class RequestValidatorSpec extends Specification {

    enum Field { NAME, AMOUNT }

    static final String EURO_NOTE = '\uD83D\uDCB6'

    def validator = new RequestValidator<Field>({ Field field -> new IllegalStateException(field.name()) })

    def "a valid #check is returned as it came"() {
        expect:
        validator."$check"(*arguments) == arguments[1]

        where:
        check           | arguments
        'id'            | [Field.NAME, 'acc_1:a-B']
        'id'            | [Field.NAME, 'a' * 64]
        'accountNumber' | [Field.NAME, 'GB29NWBK60161331926819']
        'accountNumber' | [Field.NAME, '1' * 34]
        'text'          | [Field.NAME, 'Zoë', 3]
        'text'          | [Field.NAME, EURO_NOTE * 3, 3]
        'textOrBlank'   | [Field.NAME, '  ', 3]
        'textOrBlank'   | [Field.NAME, '', 3]
    }

    def "a wrong #check is refused with its field"() {
        when:
        validator."$check"(*arguments)

        then:
        def refused = thrown(IllegalStateException)
        refused.message == arguments[0].name()

        where:
        check           | arguments
        'id'            | [Field.NAME, '']
        'id'            | [Field.NAME, 'a' * 65]
        'id'            | [Field.NAME, 'not an id']
        'accountNumber' | [Field.NAME, '']
        'accountNumber' | [Field.NAME, '1' * 35]
        'accountNumber' | [Field.NAME, 'GB29 NWBK']
        'text'          | [Field.NAME, ' ', 3]
        'text'          | [Field.NAME, 'four', 3]
        'text'          | [Field.NAME, EURO_NOTE * 4, 3]
        'text'          | [Field.NAME, 'a\0b', 3]
        'textOrBlank'   | [Field.NAME, 'four', 3]
        'matching'      | [Field.NAME, Pattern.compile('[A-Z]{2}'), 'ng']
        'oneOf'         | [Field.NAME, Currency.values(), 'usd']
        'amount'        | [Field.AMOUNT, '0.00', Currency.USD]
        'amount'        | [Field.AMOUNT, '10.505', Currency.USD]
        'amount'        | [Field.AMOUNT, '-1', Currency.USD]
        'amount'        | [Field.AMOUNT, '1E+999999999', Currency.USD]
        'amount'        | [Field.AMOUNT, '1' * 17, Currency.USD]
        'amountOrZero'  | [Field.AMOUNT, '', Currency.USD]
        'amountOrZero'  | [Field.AMOUNT, '0.5', Currency.JPY]
    }

    def "an amount gets the decimals of its currency"() {
        expect:
        validator."$check"(Field.AMOUNT, value, currency).toPlainString() == expected

        where:
        check          | value | currency     || expected
        'amount'       | '10'  | Currency.USD || '10.00'
        'amount'       | '1.5' | Currency.KWD || '1.500'
        'amountOrZero' | '0'   | Currency.JPY || '0'
    }

    def "a value that matches a pattern is returned"() {
        expect:
        validator.matching(Field.NAME, Pattern.compile('[A-Z]{2}'), 'NG') == 'NG'
    }

    def "the refusal of an amount with too many decimals says which amount it was"() {
        when:
        validator.amount(Field.AMOUNT, '1.234', Currency.USD)

        then:
        def refused = thrown(IllegalStateException)
        refused.cause.message.contains('1.234')
    }

    def "a constant is found by its name"() {
        expect:
        validator.oneOf(Field.NAME, Currency.values(), 'KWD') == Currency.KWD
    }
}
