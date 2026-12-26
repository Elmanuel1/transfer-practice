package com.example.ledger.apis.ledger;

import com.example.ledger.exception.InvalidLedgerRequestException;
import com.example.ledger.exception.InvalidLedgerRequestException.Field;
import com.example.ledger.models.ledger.Amount;
import com.example.ledger.models.ledger.Product;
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

    private static final Pattern ACCOUNT_NUMBER = Pattern.compile("[A-Za-z0-9]{1,34}");

    private static final int MAX_TEXT = 140;

    // A value in the wrong field can be a name or an account number at a bank, and the error goes to the log.
    static final String NOT_SHOWN = "not shown";

    private Require() {}

    static void that(boolean valid, Field field, Object value) {
        if (!valid) {
            throw new InvalidLedgerRequestException(field, String.valueOf(value));
        }
    }

    static boolean isId(String value) {
        return ID.matcher(value).matches();
    }

    static String id(Field field, String value) {
        that(isId(value), field, NOT_SHOWN);
        return value;
    }

    /** Returns the name of a person or a bank. */
    static String text(Field field, String value) {
        that(!value.isBlank() && value.length() <= MAX_TEXT && value.indexOf('\0') < 0, field, NOT_SHOWN);
        return value;
    }

    static String accountNumber(String value) {
        that(ACCOUNT_NUMBER.matcher(value).matches(), Field.RECEIVER_ACCOUNT_NUMBER, NOT_SHOWN);
        return value;
    }

    static Amount amount(String value, Currency currency) {
        Amount amount = amountOrZero(value, currency);
        that(amount.value().signum() > 0, Field.AMOUNT, value);
        return amount;
    }

    static Amount amountOrZero(String value, Currency currency) {
        that(AMOUNT.matcher(value).matches(), Field.AMOUNT, NOT_SHOWN);
        try {
            return new Amount(new BigDecimal(value), currency);
        } catch (TooManyDecimalsException wrong) {
            throw new InvalidLedgerRequestException(Field.AMOUNT, value);
        }
    }

    static Product product(String value) {
        return Arrays.stream(Product.values())
                .filter(known -> known.name().equals(value))
                .findFirst()
                .orElseThrow(() -> new InvalidLedgerRequestException(Field.PRODUCT, NOT_SHOWN));
    }

    static Currency currency(String value) {
        return Arrays.stream(Currency.values())
                .filter(known -> known.name().equals(value))
                .findFirst()
                .orElseThrow(() -> new InvalidLedgerRequestException(Field.CURRENCY, NOT_SHOWN));
    }

    static Bank bank(String value) {
        return Arrays.stream(Bank.values())
                .filter(known -> known.name().equals(value))
                .findFirst()
                .orElseThrow(() -> new InvalidLedgerRequestException(Field.BANK, NOT_SHOWN));
    }
}
