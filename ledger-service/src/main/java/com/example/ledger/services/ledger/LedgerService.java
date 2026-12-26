package com.example.ledger.services.ledger;

import com.example.ledger.database.WriterLock;
import com.example.ledger.models.ledger.LedgerAnswer;
import com.example.ledger.models.ledger.LedgerQuestion;
import java.util.List;

public interface LedgerService {

    /**
     * The only way a balance changes, and a request to confirm changes none. Saves all requests together, or nothing. The answers are in the order of the questions.
     * The same request again gets the first answer again, and changes nothing. Throws when something else changed the ledger
     * in the meantime. Then the cached balances are gone, and a repeat can help.
     */
    List<LedgerAnswer> answerAll(WriterLock lock, List<LedgerQuestion> questions);
}
