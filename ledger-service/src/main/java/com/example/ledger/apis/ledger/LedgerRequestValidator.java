package com.example.ledger.apis.ledger;

import com.example.ledger.exception.InvalidLedgerRequestException;
import com.example.ledger.generated.LedgerProto;
import com.example.transfers.apis.request.RequestValidator;
import com.google.protobuf.Message;
import org.springframework.stereotype.Component;

/** Checks a request against the rules in ledger.proto. A wrong one gets an answer and not a failed call, so no interceptor does it. */
@Component
class LedgerRequestValidator {

    private final RequestValidator validator = new RequestValidator(LedgerProto.getDescriptor());

    <Q extends Message> Q requireValid(Q request) {
        validator.findProblem(request).ifPresent(problem -> {
            throw new InvalidLedgerRequestException(problem);
        });
        return request;
    }
}
