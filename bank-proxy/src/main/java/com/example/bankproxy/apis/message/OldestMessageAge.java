package com.example.bankproxy.apis.message;

import com.example.bankproxy.services.message.MessageService;
import com.example.transfers.config.Metrics;
import java.time.Instant;
import org.springframework.stereotype.Component;

// The bank does not send a saved message again, so only this shows one that is stuck.
/** Reports how long the oldest message waits to be processed. */
@Component
class OldestMessageAge {

    OldestMessageAge(MessageService messageService, Metrics metrics) {
        metrics.age(
                "bank.messages.oldest.age",
                "Time that the oldest message of the bank waits to be processed",
                () -> messageService.findOldestUnprocessed().orElseGet(Instant::now));
    }
}
