package com.example.ledgerclient.clients;

import com.example.ledgerclient.exception.LedgerReadFailedException;
import com.example.ledgerclient.exception.LedgerUnavailableException;
import com.example.ledgerclient.models.accountbalance.AccountBalance;
import com.example.ledgerclient.models.ledger.LedgerAnswer;
import com.example.ledgerclient.models.ledger.LedgerEntry;
import com.example.ledgerclient.models.ledger.LedgerRequest;
import com.example.ledgerclient.models.ledger.RequestToConfirm;
import java.util.List;
import java.util.Map;

/** Calls the ledger over the network, so never while a database transaction is open. */
public interface LedgerClient {

    /** Asks once, and never throws because the ledger is down. The same request again gets the first answer again. */
    LedgerAnswer record(String transferId, LedgerRequest request);

    /**
     * Asks what the ledger has for requests that got no answer. It moves no money. At most 100, and one for each transfer.
     * Returns an answer for each transfer id: one that the ledger left out is there without an answer.
     *
     * @throws LedgerUnavailableException when the whole call gets no answer
     */
    Map<String, LedgerAnswer> confirm(List<RequestToConfirm> requests);

    /**
     * One for each currency of the account, without the posted amount.
     *
     * @throws LedgerUnavailableException when the ledger does not answer, as do the other reads
     * @throws LedgerReadFailedException when it answers with an error or something unknown, as do the other reads
     */
    List<AccountBalance> findBalances(String accountId);

    /** Slower, because the ledger reads all entries of the account. */
    List<AccountBalance> findBalancesWithPosted(String accountId);

    /** One page of a statement, newest first: the entries before this one, or the newest for zero. The last page is empty. */
    List<LedgerEntry> findEntries(String accountId, long beforeId);
}
