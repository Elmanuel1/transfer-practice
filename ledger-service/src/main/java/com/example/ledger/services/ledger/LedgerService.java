package com.example.ledger.services.ledger;

import com.example.ledger.models.step.Step;
import com.example.ledger.models.step.StepAnswer;

public interface LedgerService {

    /** The only way a balance changes. The same step again gets the first answer again, and changes nothing. */
    StepAnswer record(Step step);
}
