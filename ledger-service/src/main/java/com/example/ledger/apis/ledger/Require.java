package com.example.ledger.apis.ledger;

import com.example.ledger.exception.InvalidLedgerRequestException;
import com.example.ledger.exception.InvalidLedgerRequestException.Field;
import java.util.regex.Pattern;

final class Require {

    private static final Pattern ID = Pattern.compile("[A-Za-z0-9_:-]{1,80}");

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
}
