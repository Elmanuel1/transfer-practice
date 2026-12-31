package com.example.bankproxy.apis.message;

import com.example.bankproxy.models.message.UnprocessedMessage;
import com.example.bankproxy.models.payment.PaymentId;
import com.example.bankproxy.services.message.MessageService;
import java.util.HashSet;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/** Goes through all messages once, so those that fail hold up no other payment. */
@Slf4j
@RequiredArgsConstructor
class MessageRun {

    private final MessageService messages;
    private final Set<PaymentId> waiting = new HashSet<>();

    // A payment stays in the set when its message fails, or when another instance has it. Its later messages wait for the next run too.
    void process(UnprocessedMessage message) {
        if (!waiting.add(message.paymentId())) {
            return;
        }
        try {
            if (messages.process(message.id())) {
                waiting.remove(message.paymentId());
            }
        } catch (RuntimeException failed) {
            log.warn("Could not process message {} of the bank. It is tried again", message.id(), failed);
        }
    }
}
