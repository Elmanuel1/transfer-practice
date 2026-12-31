package com.example.transfers.services.transfer;

import com.example.ledgerclient.clients.LedgerClient;
import com.example.ledgerclient.models.ledger.LedgerResult;
import com.example.transfers.clients.LedgerRequestMapper;
import com.example.transfers.database.Database;
import com.example.transfers.database.DbTransaction;
import com.example.transfers.exception.InsufficientFundsException;
import com.example.transfers.exception.LedgerDidNotAnswerException;
import com.example.transfers.exception.RequestTooRecentException;
import com.example.transfers.models.transfer.BankTransfer;
import com.example.transfers.models.transfer.FirstRequest;
import com.example.transfers.models.transfer.ScheduledTransfer;
import com.example.transfers.models.transfer.Transfer;
import com.example.transfers.models.quote.Quote;
import com.example.transfers.models.quote.TransferOrder;
import com.example.transfers.models.transfer.WaitingForBank;
import com.example.transfers.models.transfer.WaitingTransfer;
import com.example.transfers.repositories.transfer.TransferRepository;
import com.example.transfers.services.quote.QuoteService;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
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

    private final TransferRepository transferRepository;
    private final QuoteService quoteService;
    private final LedgerClient ledgerClient;
    private final Database database;

    @Override
    public Transfer create(String quoteId, InstantSource clock) {
        // The id goes to the bank and stays with the payment. ISO 20022 calls it the UETR: a version 4 UUID.
        String id = UUID.randomUUID().toString();
        Quote quote = quoteService.find(quoteId);
        Transfer created = Transfer.start(id, quote, clock.instant());
        Transfer saved = database.inTransaction(tx -> {
            if (!transferRepository.insert(tx, created)) {
                return transferRepository.findByQuoteId(tx, quoteId).orElseThrow();
            }
            // The insert waits for another request for this quote. That one may have been told that the quote has expired.
            quote.requireNotExpired(clock.instant());
            return created;
        });
        if (!(saved instanceof FirstRequest first) || !saved.id().equals(id)) {
            return saved;
        }
        log.atInfo().addKeyValue("transfer_id", id).log("Created transfer {} from quote {} as {}", id, quoteId, saved.status());
        // The transfer is saved. Without an answer it keeps waiting, and transfer-consumer asks the ledger again.
        LedgerResult result = ledgerClient.record(id, LedgerRequestMapper.toRequest(first));
        Transfer transfer = saveResult(first, result, first.since(), first.since()).orElseGet(() -> transferRepository.findById(id));
        if (transfer instanceof BankTransfer.Rejected rejected && INSUFFICIENT_FUNDS.equals(rejected.reasonCode())) {
            throw new InsufficientFundsException(
                    transfer.order().accountId(), transfer.order().currency().name());
        }
        return transfer;
    }

    @Override
    public List<String> findDue(Instant now) {
        return transferRepository.findDueIds(TransferOrder.dayOf(now));
    }

    @Override
    public void sendScheduled(String id, Instant now) {
        if (!(transferRepository.findById(id) instanceof ScheduledTransfer due)) {
            return;
        }
        // Read before the row is locked, so a slow lookup holds nothing up. Without a rate, nothing is sent.
        BigDecimal rate = due.isRepriced() ? quoteService.findExchangeRate(due.order(), now) : due.price().exchangeRate();
        database.inTransaction(tx -> {
            // Another copy of the service may have sent it while this one waited for the lock.
            if (!(transferRepository.findByIdForUpdate(tx, id) instanceof ScheduledTransfer scheduled)) {
                return;
            }
            Transfer sent = scheduled.send(rate, now);
            transferRepository.update(tx, sent);
            tx.afterCommit(() -> log.atInfo().addKeyValue("transfer_id", id).log(
                    "The payment date of transfer {} came, next is {}: quoted at {}, the rate is {}",
                    id,
                    nextOf(sent),
                    scheduled.price().exchangeRate(),
                    rate));
        });
    }

    @Override
    public Transfer cancel(String id, Instant now) {
        return database.inTransaction(tx -> {
            Transfer transfer = transferRepository.findByIdForUpdate(tx, id);
            Transfer after = transfer.cancel(now);
            if (!after.equals(transfer)) {
                transferRepository.update(tx, after);
                tx.afterCommit(() -> log.atInfo().addKeyValue("transfer_id", id).log(
                        "The customer cancels transfer {}, which is {}: {}, next is {}", id, transfer.status(), after.cancellation(), nextOf(after)));
            }
            return after;
        });
    }

    @Override
    public Optional<WaitingTransfer> carryOut(String id, Duration minAge, Duration maxAge, Instant now) {
        Transfer seen = transferRepository.findById(id);
        if (seen instanceof FirstRequest first && first.since().plus(minAge).isAfter(now)) {
            throw new RequestTooRecentException(id);
        }
        if (!(seen instanceof WaitingTransfer waiting)
                || (seen instanceof FirstRequest late && late.since().plus(maxAge).isBefore(now))) {
            return Optional.empty();
        }
        LedgerResult result = ledgerClient.record(id, LedgerRequestMapper.toRequest(waiting));
        if (result instanceof LedgerResult.NoAnswer(String cause)) {
            throw new LedgerDidNotAnswerException(id, cause);
        }
        return saveResult(waiting, result, now.minus(maxAge), now).map(saved -> waiting);
    }

    @Override
    public Optional<Instant> findOldestDueSince(Instant now) {
        return transferRepository.findOldestDueDate(TransferOrder.dayOf(now)).map(TransferOrder::startOf);
    }

    @Override
    public Transfer find(String id) {
        return transferRepository.findById(id);
    }

    @Override
    public Transfer findForUpdate(DbTransaction tx, String id) {
        return transferRepository.findByIdForUpdate(tx, id);
    }

    @Override
    public void update(DbTransaction tx, Transfer transfer) {
        transferRepository.update(tx, transfer);
    }

    @Override
    public Optional<Transfer> saveResult(WaitingTransfer asked, LedgerResult result, Instant closeBefore, Instant now) {
        Optional<Transfer> saved = switch (result) {
            case LedgerResult.Recorded ignored ->
                saveIfStillWaiting(
                        asked,
                        // The time that was asked with. The database rounds the one of a new transfer, so that can be before its own limit.
                        waiting -> asked.since().isBefore(closeBefore)
                                ? waiting.recordedLate(CLOSED, now)
                                : waiting.recorded(now));
            case LedgerResult.Refused(LedgerResult.Reason reason) when asked instanceof FirstRequest ->
                // The row, and not what was asked: the customer may have cancelled during the call.
                saveIfStillWaiting(asked, waiting -> ((FirstRequest) waiting).refused(switch (reason) {
                            case INSUFFICIENT_FUNDS -> INSUFFICIENT_FUNDS;
                            case CLOSED -> CLOSED;
                        }));
            case LedgerResult.Refused(LedgerResult.Reason reason) -> keepWaiting(asked, reason.name());
            case LedgerResult.Error(String reason) -> keepWaiting(asked, reason);
            case LedgerResult.Missing ignored -> {
                log.atInfo().addKeyValue("transfer_id", asked.id()).log(
                        "The ledger does not have {} of transfer {}, so transfer-consumer sends it again", asked.request(), asked.id());
                // Debezium sends every row that is saved, also one with the same values.
                saveIfStillWaiting(asked, waiting -> waiting);
                yield Optional.empty();
            }
            case LedgerResult.NoAnswer ignored -> Optional.empty();
        };
        saved.ifPresent(after -> log.atInfo().addKeyValue("transfer_id", asked.id()).log(
                "{} of transfer {} got its answer, next is {}", asked.request(), asked.id(), nextOf(after)));
        return saved;
    }

    private Optional<Transfer> saveIfStillWaiting(WaitingTransfer asked, Function<WaitingTransfer, Transfer> change) {
        return database.inTransaction(tx -> {
            // Another call may have saved the answer already. A return that came during the call is in the row, and is kept.
            if (!(transferRepository.findByIdForUpdate(tx, asked.id()) instanceof WaitingTransfer waiting)
                    || waiting.request() != asked.request()) {
                return Optional.empty();
            }
            Transfer after = change.apply(waiting);
            transferRepository.update(tx, after);
            return Optional.of(after);
        });
    }

    private static Object nextOf(Transfer transfer) {
        return switch (transfer) {
            case WaitingTransfer waiting -> waiting.request();
            case WaitingForBank waiting -> waiting.request();
            default -> transfer.status();
        };
    }

    // The ledger gives the same answer to a repeat, so a person has to look.
    private static Optional<Transfer> keepWaiting(WaitingTransfer asked, String reason) {
        log.atError().addKeyValue("transfer_id", asked.id()).log(
                "The ledger cannot do {} of transfer {}, which keeps waiting: {}", asked.request(), asked.id(), reason);
        return Optional.empty();
    }
}
