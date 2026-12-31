package com.example.bankproxy.services.message;

import com.example.bankproxy.config.BankProxyProperties;
import com.example.bankproxy.config.PaymentLog;
import com.example.bankproxy.exception.MessageFailedException;
import com.example.bankproxy.models.message.BankMessage;
import com.example.bankproxy.models.payment.Decision;
import com.example.bankproxy.models.payment.Payment;
import com.example.bankproxy.models.payment.PaymentId;
import com.example.bankproxy.models.payment.SavedDecision;
import com.example.bankproxy.repositories.message.MessageRepository;
import com.example.bankproxy.services.payment.PaymentService;
import com.example.transfers.database.Database;
import com.example.transfers.database.DbTransaction;
import java.time.Instant;
import java.util.ArrayList;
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
    private final BankProxyProperties properties;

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
            List<SavedDecision> saved = new ArrayList<>();
            for (BankMessage message : batch) {
                PaymentId paymentId = message.paymentId();
                try {
                    saved.addAll(paymentService.apply(tx, message));
                    if (saved.getLast().decision() instanceof Decision.RecordResult(Payment.Paid _)) {
                        // "Failed" gave no money back yet, because the bank did not confirm it. One of the two is wrong all the same.
                        messageRepository.findLastFailure(paymentId).ifPresent(code -> saved.add(new SavedDecision(
                                paymentId, new Decision.ManualReview("is PAID, and the bank reported %s too".formatted(code)))));
                    }
                } catch (RuntimeException failed) {
                    throw new MessageFailedException(message.id(), failed);
                }
            }
            tx.afterCommit(() -> saved.forEach(paymentLog::log));
            return batch.size();
        });
    }

    @Override
    public void setAside(String messageId) {
        database.inTransaction((DbTransaction tx) -> messageRepository.saveNextTry(tx, messageId, properties.messageRetryAfter()));
    }
}
