package com.example.ledger.services.ledger;

import com.example.ledger.database.WriterLock;
import com.example.ledger.models.ledger.LedgerResult;
import com.example.ledger.models.ledger.LedgerCommand;
import java.util.List;

public interface LedgerService {

    /**
     * The only way a balance changes, and a request to confirm changes none. Saves all requests together, or nothing. The results are in the order of the commands.
     * The same request again gets the first result again, and changes nothing. Throws when something else changed the ledger
     * in the meantime. Then the cached balances are gone, and a repeat can help.
     */
    List<LedgerResult> processAll(WriterLock lock, List<LedgerCommand> commands);
}
