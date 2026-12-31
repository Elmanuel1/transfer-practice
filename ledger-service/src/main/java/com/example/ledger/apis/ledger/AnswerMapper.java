package com.example.ledger.apis.ledger;

import com.example.ledger.exception.DifferentAmountsException;
import com.example.ledger.exception.InvalidLedgerRequestException;
import com.example.ledger.exception.RequestFailedException;
import com.example.ledger.exception.RequestOutOfOrderException;
import com.example.ledger.exception.UnknownAccountException;
import com.example.ledger.generated.Answer;
import com.example.ledger.generated.Outcome;
import com.example.ledger.generated.Reason;
import com.example.ledger.models.ledger.LedgerResult;

final class AnswerMapper {

    private AnswerMapper() {}

    static Answer toAnswer(LedgerResult result) {
        return switch (result) {
            case LedgerResult.Recorded _ -> answer(Outcome.OUTCOME_RECORDED, Reason.REASON_UNSPECIFIED);
            case LedgerResult.Refused refused ->
                answer(Outcome.OUTCOME_REFUSED, switch (refused.reason()) {
                    case INSUFFICIENT_FUNDS -> Reason.REASON_INSUFFICIENT_FUNDS;
                    case CLOSED -> Reason.REASON_CLOSED;
                });
            case LedgerResult.Missing _ -> answer(Outcome.OUTCOME_MISSING, Reason.REASON_UNSPECIFIED);
            case LedgerResult.Unanswered _ -> answer(Outcome.OUTCOME_UNSPECIFIED, Reason.REASON_UNSPECIFIED);
            case LedgerResult.WrongRequest wrong ->
                answer(Outcome.OUTCOME_ERROR, switch (wrong.cause()) {
                    case DifferentAmountsException _ -> Reason.REASON_DIFFERENT_AMOUNTS;
                    case UnknownAccountException _ -> Reason.REASON_UNKNOWN_ACCOUNT;
                    case InvalidLedgerRequestException _, RequestFailedException _, RequestOutOfOrderException _ -> Reason.REASON_INVALID_REQUEST;
                });
        };
    }

    private static Answer answer(Outcome outcome, Reason reason) {
        return Answer.newBuilder().setOutcome(outcome).setReason(reason).build();
    }
}
