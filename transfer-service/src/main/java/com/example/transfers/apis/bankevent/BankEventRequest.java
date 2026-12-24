package com.example.transfers.apis.bankevent;

import com.example.transfers.models.bankevent.BankEvent;
import java.util.Optional;

/** An event in the format of one bank. This is the only place that knows the format. */
interface BankEventRequest {

    /** Empty when the bank reports a step that changes nothing for us. */
    Optional<BankEvent> toEvent();
}
