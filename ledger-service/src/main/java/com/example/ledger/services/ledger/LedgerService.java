package com.example.ledger.services.ledger;

import com.example.ledger.database.WriterLock;
import com.example.ledger.models.accountbalance.RememberedBalances;
import com.example.ledger.models.ledger.LedgerAnswer;
import com.example.ledger.models.ledger.LedgerRequest;
import java.util.List;

public interface LedgerService {

    /**
     * The only way a balance changes. Saves all requests together, or nothing. The answers are in the order of the requests.
     * The same request again gets the first answer again, and changes nothing. Throws when something else changed the ledger
     * in the meantime. Then the remembered balances are gone, and a repeat can help.
     */
    List<LedgerAnswer> recordAll(WriterLock lock, RememberedBalances remembered, List<LedgerRequest> requests);
}
