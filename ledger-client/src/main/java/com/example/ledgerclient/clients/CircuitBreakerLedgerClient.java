package com.example.ledgerclient.clients;

import com.example.ledgerclient.exception.LedgerReadFailedException;
import com.example.ledgerclient.exception.LedgerUnavailableException;
import com.example.ledgerclient.models.accountbalance.AccountBalance;
import com.example.ledgerclient.models.ledger.LedgerEntry;
import com.example.ledgerclient.models.ledger.LedgerRequest;
import com.example.ledgerclient.models.ledger.LedgerResult;
import com.example.ledgerclient.models.ledger.RequestToConfirm;
import com.example.transfers.clients.ServiceBreaker;
import com.example.transfers.config.Metrics;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/** Does not call a ledger that is down, so nobody waits for it. The money can only have moved when a call was made. */
public class CircuitBreakerLedgerClient implements LedgerClient {

    private final LedgerClient ledgerClient;
    private final ServiceBreaker writer;
    private final ServiceBreaker reader;
    private final ServiceBreaker postedReader;
    private final LedgerCallCounter calls;

    /** Reading the posted balance is slower, so it has a breaker of its own. When that is open, the other reads go on. */
    public CircuitBreakerLedgerClient(
            LedgerClient ledgerClient, ServiceBreaker writer, ServiceBreaker reader, ServiceBreaker postedReader, Metrics metrics) {
        this.ledgerClient = ledgerClient;
        this.writer = writer;
        this.reader = reader;
        this.postedReader = postedReader;
        this.calls = new LedgerCallCounter(metrics);
    }

    @Override
    public LedgerResult record(String transferId, LedgerRequest request) {
        try {
            LedgerResult result = writer.call(() -> ledgerClient.record(transferId, request));
            calls.answered(LedgerCallCounter.RECORD, result);
            return result;
        } catch (CallNotPermittedException open) {
            calls.count(LedgerCallCounter.RECORD, LedgerCallCounter.BREAKER_OPEN, 1);
            return new LedgerResult.NoAnswer("BREAKER_OPEN");
        }
    }

    /** Has no breaker. It is called seldom, and has to see when the ledger is back. */
    @Override
    public Map<String, LedgerResult> confirm(List<RequestToConfirm> requests) {
        try {
            Map<String, LedgerResult> results = ledgerClient.confirm(requests);
            results.values().forEach(result -> calls.answered(LedgerCallCounter.CONFIRM, result));
            return results;
        } catch (LedgerUnavailableException down) {
            calls.count(LedgerCallCounter.CONFIRM, LedgerCallCounter.NO_ANSWER, requests.size());
            throw down;
        }
    }

    @Override
    public List<AccountBalance> findBalances(String accountId) {
        return read(LedgerCallCounter.FIND_BALANCES, reader, () -> ledgerClient.findBalances(accountId));
    }

    @Override
    public List<AccountBalance> findBalancesWithPosted(String accountId) {
        return read(LedgerCallCounter.FIND_POSTED_BALANCES, postedReader, () -> ledgerClient.findBalancesWithPosted(accountId));
    }

    @Override
    public List<LedgerEntry> findEntries(String accountId, long beforeId) {
        return read(LedgerCallCounter.FIND_ENTRIES, reader, () -> ledgerClient.findEntries(accountId, beforeId));
    }

    private <T> T read(String call, ServiceBreaker breaker, Supplier<T> read) {
        try {
            T found = breaker.call(read);
            calls.count(call, LedgerCallCounter.ANSWERED, 1);
            return found;
        } catch (CallNotPermittedException open) {
            calls.count(call, LedgerCallCounter.BREAKER_OPEN, 1);
            throw new LedgerUnavailableException(open);
        } catch (LedgerUnavailableException down) {
            calls.count(call, LedgerCallCounter.NO_ANSWER, 1);
            throw down;
        } catch (LedgerReadFailedException failed) {
            calls.count(call, LedgerCallCounter.ERROR, 1);
            throw failed;
        }
    }
}
