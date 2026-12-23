package com.example.transfers.services.transfer;

import com.example.transfers.database.Database;
import com.example.transfers.database.DbTransaction;
import com.example.transfers.models.account.Balance;
import com.example.transfers.models.transfer.ScheduledTransfer;
import com.example.transfers.models.transfer.Transfer;
import com.example.transfers.models.quote.Quote;
import com.example.transfers.models.quote.TransferOrder;
import com.example.transfers.models.transfer.TransferOutcome;
import com.example.transfers.repositories.transfer.TransferRepository;
import com.example.transfers.services.account.AccountService;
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
    private final AccountService accounts;
    private final QuoteService quotes;
    private final LedgerService ledger;
    private final Database database;

    @Override
    public Transfer create(String quoteId, Instant now) {
        Quote asked = quotes.find(quoteId);
        // A repeat needs no rate, so it also works when there are no rates.
        Optional<Transfer> known = transfers.findByQuoteId(quoteId);
        if (known.isPresent()) {
            return known.get();
        }
        BigDecimal rate = asked.order().isForLater(now) ? asked.price().exchangeRate() : findRateToSendAt(asked);
        return database.inTransaction(tx -> {
            // The lock comes first: a second request for this quote waits here, then finds the transfer of the first.
            Quote quote = quotes.findForUpdate(tx, quoteId);
            Optional<Transfer> earlier = transfers.findByQuoteId(quoteId);
            if (earlier.isPresent()) {
                return earlier.get();
            }
            // The id goes to the bank and stays with the payment. ISO 20022 calls it the UETR: a version 4 UUID.
            TransferOutcome<?> outcome = Transfer.start(UUID.randomUUID().toString(), quote, rate, now);
            transfers.insert(tx, outcome.transfer());
            moveMoney(tx, outcome);
            log.info(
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
    public void sendScheduled(String id) {
        if (!(transfers.findById(id) instanceof ScheduledTransfer due)) {
            return;
        }
        BigDecimal rate = findRateToSendAt(due.quote());
        database.inTransaction(tx -> {
            // Another copy of the service may have sent it while this one waited for the lock.
            if (transfers.findByIdForUpdate(tx, id) instanceof ScheduledTransfer scheduled) {
                TransferOutcome<?> outcome = scheduled.send(rate);
                save(tx, outcome);
                log.info(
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

    // Called before a row is locked, so a slow rate provider holds nothing up. Without a rate, nothing is sent.
    private BigDecimal findRateToSendAt(Quote quote) {
        return quote.isRepriced() ? quotes.findExchangeRate(quote.order()) : quote.price().exchangeRate();
    }

    private void moveMoney(DbTransaction tx, TransferOutcome<?> outcome) {
        List<Balance> locked = accounts.findBalancesForUpdate(tx, outcome.transfer().customerBalances());
        ledger.record(tx, locked, outcome.ledgerTransactions());
    }
}
