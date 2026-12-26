package com.example.transfers.services.transfer;

import com.example.ledgerclient.clients.LedgerClient;
import com.example.ledgerclient.models.ledger.LedgerAnswer;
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
import com.example.transfers.models.transfer.TransferOutcome;
import com.example.transfers.models.transfer.WaitingTransfer;
import com.example.transfers.repositories.transfer.TransferRepository;
import com.example.transfers.services.quote.QuoteService;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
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
    public Transfer create(String quoteId, Instant now) {
        // The id goes to the bank and stays with the payment. ISO 20022 calls it the UETR: a version 4 UUID.
        String id = UUID.randomUUID().toString();
        Transfer saved = database.inTransaction(tx -> {
            // The lock comes first: a second request for this quote waits here, then finds the transfer of the first.
            Quote quote = quotes.findForUpdate(tx, quoteId);
            return transfers.findByQuoteId(quoteId).orElseGet(() -> {
                Transfer first = Transfer.start(id, quote, now);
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
        Transfer transfer = save(first, answer, now).orElseGet(() -> transfers.findById(id));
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
            TransferOutcome<?> outcome = scheduled.send(rate, now);
            transfers.update(tx, outcome.transfer());
            Object next = outcome.transfer() instanceof WaitingTransfer waiting ? waiting.request() : outcome.transfer().status();
            log.atInfo().addKeyValue("transfer_id", id).log(
                    "The payment date of transfer {} came, next is {}: quoted at {}, the rate is {}",
                    id,
                    next,
                    scheduled.price().exchangeRate(),
                    rate);
        });
    }

    @Override
    public Optional<WaitingTransfer> carryOut(String id, Duration minAge, Instant now) {
        Transfer seen = transfers.findById(id);
        if (seen instanceof FirstRequest first && first.since().plus(minAge).isAfter(now)) {
            throw new RequestTooRecentException(id);
        }
        if (!(seen instanceof WaitingTransfer waiting)) {
            return Optional.empty();
        }
        LedgerAnswer answer = ledger.record(id, LedgerRequestMapper.toRequest(waiting));
        if (answer instanceof LedgerAnswer.NoAnswer(String cause)) {
            throw new LedgerDidNotAnswerException(id, cause);
        }
        return save(waiting, answer, now).map(saved -> waiting);
    }

    @Override
    public Optional<Instant> findOldestWaitingSince(LedgerRequest request) {
        return transfers.findOldestWaitingSince(request);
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

    /** Returns what the transfer became, or nothing when it keeps waiting, or got its answer from another call. */
    private Optional<Transfer> save(WaitingTransfer asked, LedgerAnswer answer, Instant now) {
        return switch (answer) {
            case LedgerAnswer.Recorded ignored ->
                saveIfStillWaiting(asked, waiting -> waiting.recorded(now).transfer());
            case LedgerAnswer.Refused(LedgerAnswer.Reason reason) when asked instanceof FirstRequest first ->
                saveIfStillWaiting(asked, ignored -> first.refused(switch (reason) {
                            case INSUFFICIENT_FUNDS -> INSUFFICIENT_FUNDS;
                            case CLOSED -> CLOSED;
                        })
                        .transfer());
            case LedgerAnswer.Refused(LedgerAnswer.Reason reason) -> keepWaiting(asked, reason.name());
            case LedgerAnswer.Error(String reason) -> keepWaiting(asked, reason);
            case LedgerAnswer.NoAnswer ignored -> Optional.empty();
        };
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
            log.atInfo().addKeyValue("transfer_id", asked.id()).log(
                    "{} of transfer {} got its answer, the transfer is {}", asked.request(), asked.id(), after.status());
            return Optional.of(after);
        });
    }

    // The ledger gives the same answer to a repeat, so a person has to look.
    private static Optional<Transfer> keepWaiting(WaitingTransfer asked, String reason) {
        log.atError().addKeyValue("transfer_id", asked.id()).log(
                "The ledger cannot do {} of transfer {}, which keeps waiting: {}", asked.request(), asked.id(), reason);
        return Optional.empty();
    }
}
