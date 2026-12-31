package com.example.bankproxy.services.message;

import com.example.bankproxy.config.PaymentLog;
import com.example.bankproxy.exception.MessageFailedException;
import com.example.bankproxy.models.message.BankMessage;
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
    private final MessageRepository messageRepository;
    private final PaymentService paymentService;
    private final PaymentLog paymentLog;

    // The answer waits for the standby in any case, because the bank does not send the message again after it.
    @Override
    public void save(BankMessage message) {
        if (!database.inTransaction((DbTransaction tx) -> messageRepository.insert(tx, message))) {
            log.debug("Message {} is saved already", message.id());
        }
    }

    @Override
    public Optional<Instant> findOldestUnprocessed() {
        return messageRepository.findOldestUnprocessed();
    }

    // The messages count as processed only together with what they changed. After a crash, they are processed again.
    @Override
    public int processNext(int limit) {
        return database.inTransaction((DbTransaction tx) -> {
            List<BankMessage> batch = messageRepository.claimNextMessages(tx, limit);
            for (BankMessage message : batch) {
                PaymentId paymentId = message.paymentId();
                try {
                    if (paymentService.apply(tx, message)) {
                        // "Failed" gave no money back yet, because the bank did not confirm it. One of the two is wrong all the same.
                        messageRepository.findLastFailure(paymentId).ifPresent(code -> tx.afterCommit(() ->
                                paymentLog.rejectReport(paymentId, "is PAID, and the bank reported %s too".formatted(code))));
                    }
                } catch (RuntimeException failed) {
                    throw new MessageFailedException(message.id(), failed);
                }
            }
            return batch.size();
        });
    }
}
