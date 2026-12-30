package com.example.ledgerreader.apis.ledger;

import com.example.ledgerreader.exception.InvalidReadException;
import com.example.ledgerreader.exception.InvalidReadException.Field;
import com.example.transfers.apis.request.RequestValidator;
import java.util.regex.Pattern;

final class RequestMapper {

    // The entries of our own accounts name the people of all payments. The table accounts keeps these ids for them.
    private static final Pattern OUR_OWN_ACCOUNT =
            Pattern.compile("in_transit|fee_income|exchange|(bank_clearing_|outside_).*");

    private static final RequestValidator<Field> VALIDATOR = new RequestValidator<>(InvalidReadException::new);

    private RequestMapper() {}

    static String toAccountId(String value) {
        VALIDATOR.require(!OUR_OWN_ACCOUNT.matcher(value).matches(), Field.ACCOUNT_ID);
        return VALIDATOR.id(Field.ACCOUNT_ID, value);
    }

    /** Returns an id after every entry when the caller wants the newest ones. */
    static long toBeforeId(long value) {
        VALIDATOR.require(value >= 0, Field.BEFORE_ID);
        return value == 0 ? Long.MAX_VALUE : value;
    }
}
