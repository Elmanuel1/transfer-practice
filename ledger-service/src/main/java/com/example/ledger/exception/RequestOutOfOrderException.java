package com.example.ledger.exception;

import com.example.transfers.models.ledger.LedgerTransactionKind;
import java.util.List;

public final class RequestOutOfOrderException extends WrongRequestException {

    public RequestOutOfOrderException(String transferId, String request, List<LedgerTransactionKind> recorded) {
        super("Transfer %s has %s, so a %s cannot follow".formatted(transferId, recorded, request));
    }
}
