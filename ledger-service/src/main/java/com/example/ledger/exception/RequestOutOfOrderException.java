package com.example.ledger.exception;

import java.util.List;

public final class RequestOutOfOrderException extends WrongRequestException {

    public RequestOutOfOrderException(String payment, List<String> movements, String request) {
        super("%s has %s, so a %s cannot follow".formatted(payment, movements, request));
    }
}
