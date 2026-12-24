package com.example.ledger.exception;

import com.example.transfers.models.accountbalance.AccountBalanceId;
import java.util.Set;

public final class UnknownAccountException extends WrongRequestException {

    private static final int MAX_LOGGED = 3;

    public UnknownAccountException(Set<AccountBalanceId> ids) {
        super("The ledger does not know %d of the accounts, such as %s".formatted(ids.size(), ids.stream().limit(MAX_LOGGED).toList()));
    }
}
