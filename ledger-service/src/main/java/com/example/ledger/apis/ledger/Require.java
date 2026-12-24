package com.example.ledger.apis.ledger;

import com.example.ledger.exception.InvalidLedgerRequestException;
import com.example.ledger.exception.InvalidLedgerRequestException.Field;
import com.example.transfers.exception.TooManyDecimalsException;
import com.example.transfers.models.bank.Bank;
import com.example.transfers.models.currency.Currency;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.regex.Pattern;

/** What a value from another app must look like. */
final class Require {

    private static final Pattern ID = Pattern.compile("[A-Za-z0-9_:-]{1,64}");

    // As many digits as the tables hold. BigDecimal itself would also read 1E+999999999, and run out of memory.
    private static final Pattern AMOUNT = Pattern.compile("[0-9]{1,16}(\\.[0-9]{1,3})?");

    private Require() {}

    static void that(boolean valid, Field field, Object value) {
        if (!valid) {
            throw new InvalidLedgerRequestException(field, String.valueOf(value));
        }
    }

    static String id(Field field, String value) {
        that(ID.matcher(value).matches(), field, value);
        return value;
    }

    static BigDecimal amount(String value, Currency currency) {
        BigDecimal amount = amountOrZero(value, currency);
        that(amount.signum() > 0, Field.AMOUNT, value);
        return amount;
    }

    static BigDecimal amountOrZero(String value, Currency currency) {
        that(AMOUNT.matcher(value).matches(), Field.AMOUNT, value);
        try {
            return currency.exact(new BigDecimal(value));
        } catch (TooManyDecimalsException wrong) {
            throw new InvalidLedgerRequestException(Field.AMOUNT, value);
        }
    }

    static Currency currency(String value) {
        return Arrays.stream(Currency.values())
                .filter(known -> known.name().equals(value))
                .findFirst()
                .orElseThrow(() -> new InvalidLedgerRequestException(Field.CURRENCY, value));
    }

    static Bank bank(String value) {
        return Arrays.stream(Bank.values())
                .filter(known -> known.name().equals(value))
                .findFirst()
                .orElseThrow(() -> new InvalidLedgerRequestException(Field.BANK, value));
    }
}
