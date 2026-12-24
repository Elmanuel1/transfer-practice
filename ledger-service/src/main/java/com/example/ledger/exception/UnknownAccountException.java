package com.example.ledger.exception;

import com.example.transfers.models.accountbalance.AccountBalanceId;
import java.util.Set;

public class UnknownAccountException extends RuntimeException {

    public UnknownAccountException(Set<AccountBalanceId> ids) {
        super("The ledger has no account in this currency for %s".formatted(ids));
    }
}
