package com.example.transfers.services.transfer;

import com.example.transfers.database.Database;
import com.example.transfers.database.DbTransaction;
import com.example.transfers.models.accountbalance.AccountBalance;
import com.example.transfers.models.transfer.ScheduledTransfer;
import com.example.transfers.models.transfer.Transfer;
import com.example.transfers.models.quote.Quote;
import com.example.transfers.models.quote.TransferOrder;
import com.example.transfers.models.transfer.TransferOutcome;
import com.example.transfers.repositories.transfer.TransferRepository;
import com.example.transfers.services.accountbalance.AccountBalanceService;
import com.example.transfers.services.ledger.LedgerService;
import com.example.transfers.services.quote.QuoteService;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Slf4j
@Service
@RequiredArgsConstructor
class TransferServiceImpl implements TransferService {

    private final TransferRepository transfers;
    private final AccountBalanceService balances;
    private final QuoteService quotes;
    private final LedgerService ledger;
    private final Database database;

    @Override
    public Transfer create(String quoteId, Instant now) {
        return database.inTransaction(tx -> {
            // The lock comes first: a second request for this quote waits here, then finds the transfer of the first.
            Quote quote = quotes.findForUpdate(tx, quoteId);
            Optional<Transfer> earlier = transfers.findByQuoteId(quoteId);
            if (earlier.isPresent()) {
                return earlier.get();
            }
            // The id goes to the bank and stays with the payment. ISO 20022 calls it the UETR: a version 4 UUID.
            TransferOutcome<?> outcome = Transfer.start(UUID.randomUUID().toString(), quote, now);
            transfers.insert(tx, outcome.transfer());
            moveMoney(tx, outcome);
            log.atInfo().addKeyValue("transfer_id", outcome.transfer().id()).log(
                    "Created transfer {} from quote {} as {}",
                    outcome.transfer().id(),
                    quoteId,
                    outcome.transfer().status());
            return outcome.transfer();
        });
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
            if (transfers.findByIdForUpdate(tx, id) instanceof ScheduledTransfer scheduled) {
                TransferOutcome<?> outcome = scheduled.send(rate);
                save(tx, outcome);
                log.atInfo().addKeyValue("transfer_id", id).log(
                        "Scheduled transfer {} is {}: quoted at {}, the rate is {}",
                        id,
                        outcome.transfer().status(),
                        scheduled.price().exchangeRate(),
                        rate);
            }
        });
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
    public void save(DbTransaction tx, TransferOutcome<?> outcome) {
        transfers.update(tx, outcome.transfer());
        moveMoney(tx, outcome);
    }

    private void moveMoney(DbTransaction tx, TransferOutcome<?> outcome) {
        List<AccountBalance> locked = balances.findAllForUpdate(tx, outcome.transfer().customerBalances());
        ledger.record(tx, locked, outcome.ledgerTransactions());
    }
}
