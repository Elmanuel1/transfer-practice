package com.example.transfers.apis.request;

import com.example.transfers.exception.TooManyDecimalsException;
import com.example.transfers.models.currency.Currency;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.function.Function;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;

/**
 * Checks the values that one of our apps gets from another. Each app has its own fields, and its own exception for a wrong
 * one.
 */
@RequiredArgsConstructor
public final class RequestValidator<F extends Enum<F>> {

    private static final Pattern ID = Pattern.compile("[A-Za-z0-9_:-]{1,64}");
    // As many digits as the tables hold. BigDecimal itself would also read 1E+999999999, and run out of memory.
    private static final Pattern AMOUNT = Pattern.compile("[0-9]{1,16}(\\.[0-9]{1,3})?");
    private static final Pattern ACCOUNT_NUMBER = Pattern.compile("[A-Za-z0-9]{1,34}");

    private final Function<F, ? extends RuntimeException> refusal;

    public static boolean isId(String value) {
        return ID.matcher(value).matches();
    }

    public void require(boolean valid, F field) {
        if (!valid) {
            throw refusal.apply(field);
        }
    }

    public String matching(F field, Pattern pattern, String value) {
        require(pattern.matcher(value).matches(), field);
        return value;
    }

    public String id(F field, String value) {
        return matching(field, ID, value);
    }

    public String accountNumber(F field, String value) {
        return matching(field, ACCOUNT_NUMBER, value);
    }

    public String text(F field, String value, int maxLength) {
        require(!value.isBlank(), field);
        return textOrBlank(field, value, maxLength);
    }

    // PostgreSQL counts characters, and cannot store a zero character.
    public String textOrBlank(F field, String value, int maxLength) {
        require(value.codePointCount(0, value.length()) <= maxLength && value.indexOf('\0') < 0, field);
        return value;
    }

    /** Finds the constant of an enum by its name. */
    public <E extends Enum<E>> E oneOf(F field, E[] known, String value) {
        return Arrays.stream(known)
                .filter(constant -> constant.name().equals(value))
                .findFirst()
                .orElseThrow(() -> refusal.apply(field));
    }

    public BigDecimal amount(F field, String value, Currency currency) {
        BigDecimal amount = amountOrZero(field, value, currency);
        require(amount.signum() > 0, field);
        return amount;
    }

    public BigDecimal amountOrZero(F field, String value, Currency currency) {
        try {
            return currency.exact(new BigDecimal(matching(field, AMOUNT, value)));
        } catch (TooManyDecimalsException wrong) {
            RuntimeException refused = refusal.apply(field);
            refused.initCause(wrong);
            throw refused;
        }
    }
}
