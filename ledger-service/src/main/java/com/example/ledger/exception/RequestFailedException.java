package com.example.ledger.exception;

import lombok.Getter;

/** Java itself failed on this request, such as with a stack that is used up. Nothing of its batch is saved. */
@Getter
public final class RequestFailedException extends WrongRequestException {

    /** Which request of the batch it was, counted from 0. */
    private final int index;

    public RequestFailedException(String clientId, int index, Error cause) {
        super("The ledger failed on the request of " + clientId);
        initCause(cause);
        this.index = index;
    }
}
