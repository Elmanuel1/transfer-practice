package com.example.ledgerclient.clients;

import com.example.ledgerclient.exception.LedgerReadFailedException;
import com.example.ledgerclient.exception.LedgerUnavailableException;
import com.example.ledgerclient.models.accountbalance.AccountBalance;
import com.example.ledgerclient.models.ledger.LedgerAnswer;
import com.example.ledgerclient.models.ledger.LedgerEntry;
import com.example.ledgerclient.models.ledger.LedgerRequest;
import com.example.transfers.config.Metrics;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.util.List;
import java.util.function.Supplier;

/** Does not call a ledger that is down, so nobody waits for it. The money can only have moved when a call was made. */
public class CircuitBreakerLedgerClient implements LedgerClient {

    private final LedgerClient ledger;
    private final CircuitBreaker writer;
    private final CircuitBreaker reader;
    private final CircuitBreaker postedReader;
    private final LedgerCallCounter calls;

    /** Reading the posted balance is slower, so it has a breaker of its own. When that is open, the other reads go on. */
    public CircuitBreakerLedgerClient(
            LedgerClient ledger, CircuitBreaker writer, CircuitBreaker reader, CircuitBreaker postedReader, Metrics metrics) {
        this.ledger = ledger;
        this.writer = writer;
        this.reader = reader;
        this.postedReader = postedReader;
        this.calls = new LedgerCallCounter(metrics);
    }

    @Override
    public LedgerAnswer record(String transferId, LedgerRequest request) {
        try {
            LedgerAnswer answer = call(writer, () -> ledger.record(transferId, request));
            calls.answered(answer);
            return answer;
        } catch (CallNotPermittedException open) {
            calls.notRecorded();
            return new LedgerAnswer.NoAnswer("BREAKER_OPEN");
        }
    }

    @Override
    public List<AccountBalance> findBalances(String accountId) {
        return read(LedgerCallCounter.FIND_BALANCES, reader, () -> ledger.findBalances(accountId));
    }

    @Override
    public List<AccountBalance> findBalancesWithPosted(String accountId) {
        return read(LedgerCallCounter.FIND_POSTED_BALANCES, postedReader, () -> ledger.findBalancesWithPosted(accountId));
    }

    @Override
    public List<LedgerEntry> findEntries(String accountId, long beforeId) {
        return read(LedgerCallCounter.FIND_ENTRIES, reader, () -> ledger.findEntries(accountId, beforeId));
    }

    private <T> T read(String call, CircuitBreaker breaker, Supplier<T> read) {
        try {
            T found = call(breaker, read);
            calls.read(call, LedgerCallCounter.ANSWERED);
            return found;
        } catch (CallNotPermittedException open) {
            calls.read(call, LedgerCallCounter.BREAKER_OPEN);
            throw new LedgerUnavailableException(open);
        } catch (LedgerUnavailableException down) {
            calls.read(call, LedgerCallCounter.NO_ANSWER);
            throw down;
        } catch (LedgerReadFailedException failed) {
            calls.read(call, LedgerCallCounter.ERROR);
            throw failed;
        }
    }

    // The breaker's own executeSupplier forgets a call that ends with an Error of Java. It would wait forever for the result
    // of such a test call, and never let another call through.
    private static <T> T call(CircuitBreaker breaker, Supplier<T> call) {
        breaker.acquirePermission();
        long start = breaker.getCurrentTimestamp();
        try {
            T answer = call.get();
            breaker.onResult(breaker.getCurrentTimestamp() - start, breaker.getTimestampUnit(), answer);
            return answer;
        } catch (RuntimeException | Error failed) {
            breaker.onError(breaker.getCurrentTimestamp() - start, breaker.getTimestampUnit(), failed);
            throw failed;
        }
    }
}
