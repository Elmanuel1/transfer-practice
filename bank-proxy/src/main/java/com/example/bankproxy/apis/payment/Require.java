package com.example.bankproxy.apis.payment;

import com.example.bankproxy.exception.InvalidPaymentException;
import com.example.bankproxy.exception.InvalidPaymentException.Field;
import com.example.bankproxy.models.payment.PersonalData;
import com.example.transfers.exception.TooManyDecimalsException;
import com.example.transfers.models.currency.Currency;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.regex.Pattern;

/** What a value from another app must look like. */
final class Require {

    private static final Pattern ID = Pattern.compile("[A-Za-z0-9_:-]{1,64}");
    // As many digits as the table holds. BigDecimal itself would also read 1E+999999999, and run out of memory.
    private static final Pattern AMOUNT = Pattern.compile("[0-9]{1,16}(\\.[0-9]{1,3})?");
    private static final Pattern COUNTRY = Pattern.compile("[A-Z]{2}");
    private static final Pattern BIC = Pattern.compile("[A-Z0-9]{4}[A-Z]{2}[A-Z0-9]{2}([A-Z0-9]{3})?");
    private static final Pattern ACCOUNT_NUMBER = Pattern.compile("[A-Za-z0-9]{1,34}");

    private Require() {}

    static void that(boolean valid, Field field) {
        if (!valid) {
            throw new InvalidPaymentException(field);
        }
    }

    static String id(Field field, String value) {
        that(ID.matcher(value).matches(), field);
        return value;
    }

    static PersonalData text(Field field, String value, int maxLength) {
        that(!value.isBlank() && fits(value, maxLength), field);
        return new PersonalData(value);
    }

    /** A customer can send one with only spaces. */
    static PersonalData message(String value, int maxLength) {
        that(fits(value, maxLength), Field.MESSAGE);
        return new PersonalData(value);
    }

    // PostgreSQL counts characters, and cannot store a zero character.
    private static boolean fits(String value, int maxLength) {
        return value.codePointCount(0, value.length()) <= maxLength && value.indexOf('\0') < 0;
    }

    static String country(String value) {
        that(COUNTRY.matcher(value).matches(), Field.SENDER_COUNTRY);
        return value;
    }

    static String bank(String value) {
        that(BIC.matcher(value).matches(), Field.RECEIVER_BANK);
        return value;
    }

    static PersonalData accountNumber(String value) {
        that(ACCOUNT_NUMBER.matcher(value).matches(), Field.RECEIVER_ACCOUNT_NUMBER);
        return new PersonalData(value);
    }

    static Currency currency(String value) {
        return Arrays.stream(Currency.values())
                .filter(known -> known.name().equals(value))
                .findFirst()
                .orElseThrow(() -> new InvalidPaymentException(Field.CURRENCY));
    }

    static BigDecimal amount(String value, Currency currency) {
        that(AMOUNT.matcher(value).matches(), Field.AMOUNT);
        try {
            BigDecimal amount = currency.exact(new BigDecimal(value));
            that(amount.signum() > 0, Field.AMOUNT);
            return amount;
        } catch (TooManyDecimalsException wrong) {
            throw new InvalidPaymentException(Field.AMOUNT);
        }
    }
}
