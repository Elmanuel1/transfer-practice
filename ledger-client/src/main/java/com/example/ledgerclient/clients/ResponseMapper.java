package com.example.ledgerclient.clients;

import com.example.ledger.generated.Answer;
import com.example.ledger.generated.ConfirmResponse;
import com.example.ledger.generated.FindBalancesResponse;
import com.example.ledger.generated.FindEntriesResponse;
import com.example.ledger.generated.Outcome;
import com.example.ledgerclient.models.accountbalance.AccountBalance;
import com.example.ledgerclient.models.ledger.LedgerAnswer;
import com.example.ledgerclient.models.ledger.LedgerAnswer.Reason;
import com.example.ledgerclient.models.ledger.LedgerEntry;
import com.example.ledgerclient.models.ledger.RequestToConfirm;
import com.example.transfers.models.currency.Currency;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

final class ResponseMapper {

    private ResponseMapper() {}

    /** The ledger can be newer than this app. An outcome from it that is not known here says nothing about the money. */
    static LedgerAnswer toAnswer(Answer answer) {
        return switch (answer.getOutcome()) {
            case OUTCOME_RECORDED -> new LedgerAnswer.Recorded();
            case OUTCOME_REFUSED -> switch (answer.getReason()) {
                case REASON_INSUFFICIENT_FUNDS -> new LedgerAnswer.Refused(Reason.INSUFFICIENT_FUNDS);
                case REASON_CLOSED -> new LedgerAnswer.Refused(Reason.CLOSED);
                default -> new LedgerAnswer.Error("refused with " + answer.getReason());
            };
            case OUTCOME_ERROR -> new LedgerAnswer.Error(answer.getReason().name());
            case OUTCOME_UNSPECIFIED, OUTCOME_MISSING, UNRECOGNIZED ->
                new LedgerAnswer.NoAnswer(answer.getOutcome().name());
        };
    }

    /** Has an answer for each transfer that was asked for. */
    static Map<String, LedgerAnswer> toAnswers(List<RequestToConfirm> asked, ConfirmResponse response) {
        Map<String, LedgerAnswer> answers = new HashMap<>();
        asked.forEach(request -> answers.put(request.transferId(), new LedgerAnswer.NoAnswer("LEFT_OUT")));
        response.getRequestsList().forEach(confirmed -> answers.replace(
                confirmed.getClientId(),
                confirmed.getAnswer().getOutcome() == Outcome.OUTCOME_MISSING
                        ? new LedgerAnswer.Missing()
                        : toAnswer(confirmed.getAnswer())));
        return answers;
    }

    static List<AccountBalance> toBalances(FindBalancesResponse response) {
        return response.getBalancesList().stream()
                .map(found -> new AccountBalance(
                        Currency.valueOf(found.getCurrency()),
                        new BigDecimal(found.getAmount()),
                        found.hasPostedAmount() ? Optional.of(new BigDecimal(found.getPostedAmount())) : Optional.empty()))
                .toList();
    }

    static List<LedgerEntry> toEntries(FindEntriesResponse response) {
        return response.getEntriesList().stream()
                .map(entry -> new LedgerEntry(
                        entry.getId(),
                        entry.getClientId(),
                        Instant.ofEpochSecond(entry.getTime().getSeconds(), entry.getTime().getNanos()),
                        entry.getDescription(),
                        entry.hasDebit() ? new BigDecimal(entry.getDebit()).negate() : new BigDecimal(entry.getCredit()),
                        Currency.valueOf(entry.getCurrency())))
                .toList();
    }
}
