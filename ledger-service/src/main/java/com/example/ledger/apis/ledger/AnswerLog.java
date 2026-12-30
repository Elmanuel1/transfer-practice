package com.example.ledger.apis.ledger;

import build.buf.validate.ValidateProto;
import com.example.ledger.exception.InvalidLedgerRequestException;
import com.example.ledger.exception.UnansweredException;
import com.example.ledger.generated.RecordRequest;
import com.example.ledger.models.ledger.LedgerAnswer;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;

/** Writes one line for each answer. */
@Slf4j
final class AnswerLog {

    static final String TRANSFER_ID = "transfer_id";

    // The rule of ledger.proto.
    private static final Pattern ID = Pattern.compile(RecordRequest.getDescriptor()
            .findFieldByNumber(RecordRequest.CLIENT_ID_FIELD_NUMBER)
            .getOptions()
            .getExtension(ValidateProto.field)
            .getString()
            .getPattern());

    private AnswerLog() {}

    static void write(String call, RecordRequest request, LedgerAnswer answer) {
        String asked = request.getRequestCase().name();
        String id = transferId(request);
        switch (answer) {
            case LedgerAnswer.Recorded _ -> log.atInfo().addKeyValue(TRANSFER_ID, id).log("Recorded {} of {}", asked, id);
            case LedgerAnswer.Refused refused ->
                log.atInfo().addKeyValue(TRANSFER_ID, id).log("Refused {} of {}, because of {}", asked, id, refused.reason());
            case LedgerAnswer.Missing _ -> log.atInfo().addKeyValue(TRANSFER_ID, id).log("The ledger does not have {} of {}", asked, id);
            case LedgerAnswer.Wrong wrong ->
                log.atWarn().addKeyValue(TRANSFER_ID, id).setCause(wrong.cause()).log("{} of {} of {} is an error, and a repeat cannot help", call, asked, id);
            case LedgerAnswer.Unanswered(UnansweredException cause) ->
                log.atDebug().addKeyValue(TRANSFER_ID, id).log("No answer for {} of {}: {}", asked, id, cause.getReason());
            case LedgerAnswer.Unanswered(Throwable cause) ->
                log.atError().addKeyValue(TRANSFER_ID, id).setCause(cause).log("The ledger failed on {} of {}", asked, id);
        }
    }

    // A wrong one can be anything, such as an email address, so it is not shown.
    static String transferId(RecordRequest request) {
        return ID.matcher(request.getClientId()).matches() ? request.getClientId() : InvalidLedgerRequestException.NOT_SHOWN;
    }
}
