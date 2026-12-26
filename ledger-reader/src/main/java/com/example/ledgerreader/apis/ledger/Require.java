package com.example.ledgerreader.apis.ledger;

import com.example.ledgerreader.exception.InvalidReadException;
import com.example.ledgerreader.exception.InvalidReadException.Field;
import java.util.regex.Pattern;

/** What a value from another app must look like. */
final class Require {

    private static final Pattern ID = Pattern.compile("[A-Za-z0-9_:-]{1,64}");

    private Require() {}

    static String accountId(String value) {
        if (!ID.matcher(value).matches()) {
            throw new InvalidReadException(Field.ACCOUNT_ID);
        }
        return value;
    }

    /** Returns an id after every entry when the caller wants the newest ones. */
    static long beforeId(long value) {
        if (value < 0) {
            throw new InvalidReadException(Field.BEFORE_ID);
        }
        return value == 0 ? Long.MAX_VALUE : value;
    }
}
