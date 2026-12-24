package com.example.ledger.services.ledger;

import com.example.ledger.database.WriterLock;
import com.example.ledger.models.ledger.LedgerRequest;
import com.example.ledger.models.ledger.Prepared;
import com.example.transfers.database.Committed;
import java.util.List;

public interface LedgerService {

    /**
     * The only way a balance changes. All of the group is saved, or nothing. The same request again gets the first answer
     * again, and changes nothing. Throws when something else changed the ledger in the meantime, and then a repeat can help.
     */
    Committed<Prepared> recordAll(WriterLock lock, List<LedgerRequest> requests);
}
