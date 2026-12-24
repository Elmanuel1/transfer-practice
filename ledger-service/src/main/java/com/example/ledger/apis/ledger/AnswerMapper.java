package com.example.ledger.apis.ledger;

import com.example.ledger.exception.DifferentAmountsException;
import com.example.ledger.exception.InvalidLedgerRequestException;
import com.example.ledger.exception.RequestOutOfOrderException;
import com.example.ledger.exception.UnknownAccountException;
import com.example.ledger.exception.WrongRequestException;
import com.example.ledger.generated.Answer;
import com.example.ledger.generated.Outcome;
import com.example.ledger.generated.Reason;
import com.example.ledger.models.ledger.LedgerAnswer;
import com.example.ledger.models.ledger.Prepared;
import com.example.transfers.database.Committed;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;

/**
 * A wrong request gets an answer, not a failed call: a caller repeats a failed call. Any other exception fails the call,
 * because a repeat can help.
 */
@Slf4j
final class AnswerMapper {

    private AnswerMapper() {}

    /** The answer to a group of one. */
    static Answer answerOf(Supplier<Committed<Prepared>> work) {
        try {
            return switch (work.get().value().answers().getFirst()) {
                case LedgerAnswer.Recorded _ -> answer(Outcome.OUTCOME_RECORDED, Reason.REASON_UNSPECIFIED);
                case LedgerAnswer.Refused refused ->
                    answer(Outcome.OUTCOME_REFUSED, switch (refused.reason()) {
                        case INSUFFICIENT_FUNDS -> Reason.REASON_INSUFFICIENT_FUNDS;
                        case CLOSED -> Reason.REASON_CLOSED;
                    });
                case LedgerAnswer.Wrong wrong -> error(wrong.cause());
            };
        } catch (WrongRequestException wrong) {
            return error(wrong);
        }
    }

    private static Answer error(WrongRequestException cause) {
        log.warn("A request was not recorded, because the app that sent it is wrong", cause);
        return answer(Outcome.OUTCOME_ERROR, switch (cause) {
            case DifferentAmountsException _ -> Reason.REASON_DIFFERENT_AMOUNTS;
            case UnknownAccountException _ -> Reason.REASON_UNKNOWN_ACCOUNT;
            case InvalidLedgerRequestException _, RequestOutOfOrderException _ -> Reason.REASON_INVALID_REQUEST;
        });
    }

    private static Answer answer(Outcome outcome, Reason reason) {
        return Answer.newBuilder().setOutcome(outcome).setReason(reason).build();
    }
}
