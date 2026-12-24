package com.example.ledger.services.ledger;

import com.example.ledger.models.ledger.LedgerRequest;
import com.example.ledger.models.ledger.LedgerAnswer;

public interface LedgerService {

    /** The only way a balance changes. The same request again gets the first answer again, and changes nothing. */
    LedgerAnswer record(LedgerRequest request);
}
