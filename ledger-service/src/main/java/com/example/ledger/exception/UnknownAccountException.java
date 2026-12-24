package com.example.ledger.exception;

import java.util.Set;

public class UnknownAccountException extends RuntimeException {

    public UnknownAccountException(Set<String> accountIds) {
        super("The ledger has no account, or no balance in this currency, for %s".formatted(accountIds));
    }
}
