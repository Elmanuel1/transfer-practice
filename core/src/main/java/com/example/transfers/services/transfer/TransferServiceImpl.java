package com.example.transfers.services.transfer;

import com.example.ledgerclient.clients.LedgerClient;
import com.example.ledgerclient.models.ledger.LedgerAnswer;
import com.example.ledgerclient.models.ledger.RequestToConfirm;
import com.example.transfers.clients.LedgerRequestMapper;
import com.example.transfers.database.Database;
import com.example.transfers.database.DbTransaction;
import com.example.transfers.exception.InsufficientFundsException;
import com.example.transfers.exception.LedgerDidNotAnswerException;
import com.example.transfers.exception.RequestTooRecentException;
import com.example.transfers.models.transfer.BankTransfer;
import com.example.transfers.models.transfer.FirstRequest;
import com.example.transfers.models.transfer.LedgerRequest;
import com.example.transfers.models.transfer.ScheduledTransfer;
import com.example.transfers.models.transfer.Transfer;
import com.example.transfers.models.quote.Quote;
import com.example.transfers.models.quote.TransferOrder;
import com.example.transfers.models.transfer.WaitingTransfer;
import com.example.transfers.repositories.transfer.TransferRepository;
import com.example.transfers.services.quote.QuoteService;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Slf4j
@Service
@RequiredArgsConstructor
class TransferServiceImpl implements TransferService {

    // ISO 20022: the sender has less than the amount.
    private static final String INSUFFICIENT_FUNDS = "AM04";
    // ISO 20022: given up because our own system did not do it in time.
    private static final String CLOSED = "AB03";

    private final TransferRepository transfers;
    private final QuoteService quotes;
    private final LedgerClient ledger;
    private final Database database;

    @Override
    public Transfer create(String quoteId, InstantSource clock) {
        // The id goes to the bank and stays with the payment. ISO 20022 calls it the UETR: a version 4 UUID.
        String id = UUID.randomUUID().toString();
        Transfer saved = database.inTransaction(tx -> {
            // The lock comes first: a second request for this quote waits here, then finds the transfer of the first.
            Quote quote = quotes.findForUpdate(tx, quoteId);
            return transfers.findByQuoteId(quoteId).orElseGet(() -> {
                // The wait for the lock counts too. A copy of this request may have been told that the quote has expired.
                Transfer first = Transfer.start(id, quote, clock.instant());
                transfers.insert(tx, first);
                return first;
            });
        });
        if (!(saved instanceof FirstRequest first) || !saved.id().equals(id)) {
            return saved;
        }
        log.atInfo().addKeyValue("transfer_id", id).log("Created transfer {} from quote {} as {}", id, quoteId, saved.status());
        // The transfer is saved. Without an answer it keeps waiting, and transfer-consumer asks the ledger again.
        LedgerAnswer answer = ledger.record(id, LedgerRequestMapper.toRequest(first));
        Transfer transfer = saveAnswer(first, answer, first.since(), first.since()).orElseGet(() -> transfers.findById(id));
        if (transfer instanceof BankTransfer.Rejected rejected && INSUFFICIENT_FUNDS.equals(rejected.reasonCode())) {
            throw new InsufficientFundsException(
                    transfer.order().accountId(), transfer.order().currency().name());
        }
        return transfer;
    }

    @Override
    public List<String> findDue(Instant now) {
        return transfers.findDueIds(TransferOrder.dayOf(now));
    }

    @Override
    public void sendScheduled(String id, Instant now) {
        if (!(transfers.findById(id) instanceof ScheduledTransfer due)) {
            return;
        }
        // Read before the row is locked, so a slow lookup holds nothing up. Without a rate, nothing is sent.
        BigDecimal rate = due.isRepriced() ? quotes.findExchangeRate(due.order(), now) : due.price().exchangeRate();
        database.inTransaction(tx -> {
            // Another copy of the service may have sent it while this one waited for the lock.
            if (!(transfers.findByIdForUpdate(tx, id) instanceof ScheduledTransfer scheduled)) {
                return;
            }
            Transfer sent = scheduled.send(rate, now);
            transfers.update(tx, sent);
            log.atInfo().addKeyValue("transfer_id", id).log(
                    "The payment date of transfer {} came, next is {}: quoted at {}, the rate is {}",
                    id,
                    nextOf(sent),
                    scheduled.price().exchangeRate(),
                    rate);
        });
    }

    @Override
    public Optional<WaitingTransfer> carryOut(String id, Duration minAge, Duration maxAge, Instant now) {
        Transfer seen = transfers.findById(id);
        if (seen instanceof FirstRequest first && first.since().plus(minAge).isAfter(now)) {
            throw new RequestTooRecentException(id);
        }
        if (!(seen instanceof WaitingTransfer waiting)
                || (seen instanceof FirstRequest late && late.since().plus(maxAge).isBefore(now))) {
            return Optional.empty();
        }
        LedgerAnswer answer = ledger.record(id, LedgerRequestMapper.toRequest(waiting));
        if (answer instanceof LedgerAnswer.NoAnswer(String cause)) {
            throw new LedgerDidNotAnswerException(id, cause);
        }
        return saveAnswer(waiting, answer, now.minus(maxAge), now).map(saved -> waiting);
    }

    @Override
    public Optional<Instant> findOldestWaitingSince(LedgerRequest request) {
        return transfers.findOldestWaitingSince(request);
    }

    @Override
    public Optional<Instant> findOldestDueSince(Instant now) {
        return transfers.findOldestDueDate(TransferOrder.dayOf(now)).map(TransferOrder::startOf);
    }

    @Override
    public Optional<Instant> findOldestAtBankSince() {
        return transfers.findOldestAtBankSince();
    }

    @Override
    public Transfer find(String id) {
        return transfers.findById(id);
    }

    @Override
    public Transfer findForUpdate(DbTransaction tx, String id) {
        return transfers.findByIdForUpdate(tx, id);
    }

    @Override
    public void update(DbTransaction tx, Transfer transfer) {
        transfers.update(tx, transfer);
    }

    @Override
    public List<WaitingTransfer> findWaiting(Instant since, String afterId, int size) {
        return transfers.findWaiting(since, afterId, size);
    }

    @Override
    public Map<String, LedgerAnswer> confirm(List<WaitingTransfer> waiting, Instant closeBefore) {
        return ledger.confirm(waiting.stream()
                .map(transfer -> new RequestToConfirm(
                        transfer.id(),
                        LedgerRequestMapper.toRequest(transfer),
                        transfer instanceof FirstRequest && transfer.since().isBefore(closeBefore)))
                .toList());
    }

    @Override
    public int countWaiting(LedgerRequest request, Instant takesMoneyBefore, Instant recordsResultBefore) {
        return transfers.countWaiting(request, takesMoneyBefore, recordsResultBefore);
    }

    @Override
    public Optional<Transfer> saveAnswer(WaitingTransfer asked, LedgerAnswer answer, Instant closeBefore, Instant now) {
        Optional<Transfer> saved = switch (answer) {
            case LedgerAnswer.Recorded ignored ->
                saveIfStillWaiting(
                        asked,
                        // The time that was asked with. The database rounds the one of a new transfer, so that can be before its own limit.
                        waiting -> asked.since().isBefore(closeBefore)
                                ? waiting.recordedLate(CLOSED, now)
                                : waiting.recorded(now));
            case LedgerAnswer.Refused(LedgerAnswer.Reason reason) when asked instanceof FirstRequest first ->
                saveIfStillWaiting(asked, ignored -> first.refused(switch (reason) {
                            case INSUFFICIENT_FUNDS -> INSUFFICIENT_FUNDS;
                            case CLOSED -> CLOSED;
                        }));
            case LedgerAnswer.Refused(LedgerAnswer.Reason reason) -> keepWaiting(asked, reason.name());
            case LedgerAnswer.Error(String reason) -> keepWaiting(asked, reason);
            case LedgerAnswer.Missing ignored -> {
                log.atInfo().addKeyValue("transfer_id", asked.id()).log(
                        "The ledger does not have {} of transfer {}, so transfer-consumer sends it again", asked.request(), asked.id());
                // Debezium sends every row that is saved, also one with the same values.
                saveIfStillWaiting(asked, waiting -> waiting);
                yield Optional.empty();
            }
            case LedgerAnswer.NoAnswer ignored -> Optional.empty();
        };
        saved.ifPresent(after -> log.atInfo().addKeyValue("transfer_id", asked.id()).log(
                "{} of transfer {} got its answer, next is {}", asked.request(), asked.id(), nextOf(after)));
        return saved;
    }

    private Optional<Transfer> saveIfStillWaiting(WaitingTransfer asked, Function<WaitingTransfer, Transfer> change) {
        return database.inTransaction(tx -> {
            // Another call may have saved the answer already. A return that came during the call is in the row, and is kept.
            if (!(transfers.findByIdForUpdate(tx, asked.id()) instanceof WaitingTransfer waiting)
                    || waiting.request() != asked.request()) {
                return Optional.empty();
            }
            Transfer after = change.apply(waiting);
            transfers.update(tx, after);
            return Optional.of(after);
        });
    }

    private static Object nextOf(Transfer transfer) {
        return transfer instanceof WaitingTransfer waiting ? waiting.request() : transfer.status();
    }

    // The ledger gives the same answer to a repeat, so a person has to look.
    private static Optional<Transfer> keepWaiting(WaitingTransfer asked, String reason) {
        log.atError().addKeyValue("transfer_id", asked.id()).log(
                "The ledger cannot do {} of transfer {}, which keeps waiting: {}", asked.request(), asked.id(), reason);
        return Optional.empty();
    }
}
