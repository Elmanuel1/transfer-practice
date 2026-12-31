package com.example.bankproxy.services.message;

import com.example.bankproxy.config.PaymentLog;
import com.example.bankproxy.models.message.BankMessage;
import com.example.bankproxy.models.message.UnprocessedMessage;
import com.example.bankproxy.models.payment.PaymentId;
import com.example.bankproxy.repositories.message.MessageRepository;
import com.example.bankproxy.services.payment.PaymentService;
import com.example.transfers.database.Database;
import com.example.transfers.database.DbTransaction;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Slf4j
@Service
@RequiredArgsConstructor
class MessageServiceImpl implements MessageService {

    private final Database database;
    private final MessageRepository messages;
    private final PaymentService payments;
    private final PaymentLog paymentLog;

    // The answer waits for the standby in any case, because the bank does not send the message again after it.
    @Override
    public void save(BankMessage message) {
        if (!database.inTransaction((DbTransaction tx) -> messages.insert(tx, message))) {
            log.debug("Message {} is saved already", message.id());
        }
    }

    @Override
    public long findNewestUnprocessed() {
        return messages.findNewestUnprocessed();
    }

    @Override
    public List<UnprocessedMessage> findUnprocessed(long afterId, long newestId, int limit) {
        return messages.findUnprocessed(afterId, newestId, limit);
    }

    @Override
    public Optional<Instant> findOldestUnprocessed() {
        return messages.findOldestUnprocessed();
    }

    // The message counts as processed only together with what it changed. After a crash, it is processed again.
    @Override
    public boolean process(long id) {
        return database.inTransaction((DbTransaction tx) -> {
            Optional<BankMessage> next = messages.updateProcessedSkipLocked(tx, id);
            if (next.isEmpty()) {
                return false;
            }
            PaymentId paymentId = next.get().paymentId();
            if (payments.apply(tx, next.get())) {
                // "Failed" gave no money back yet, because the bank did not confirm it. One of the two is wrong all the same.
                messages.findLastFailure(paymentId).ifPresent(code -> tx.afterCommit(() ->
                        paymentLog.rejectReport(paymentId, "is PAID, and the bank reported %s before".formatted(code))));
            }
            return true;
        });
    }
}
