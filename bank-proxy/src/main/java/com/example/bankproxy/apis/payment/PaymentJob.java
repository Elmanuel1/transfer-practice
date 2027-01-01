package com.example.bankproxy.apis.payment;

import com.example.bankproxy.config.BankProxyProperties;
import com.example.bankproxy.models.payment.CompletedRequest;
import com.example.bankproxy.services.payment.PaymentService;
import com.example.transfers.database.GroupCommit;
import java.time.Duration;
import java.util.List;
import java.util.function.Function;
import java.util.function.IntFunction;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;

// The reply says which job has the payment next. All of it runs in the background, so nobody who gives us a payment waits for the bank.
/** Makes one kind of request to the bank for each payment that it is due for, and saves the reply. */
abstract class PaymentJob<T> implements DisposableBean {

    private final DueWork<T> dueWork;
    private final Duration claimFor;

    PaymentJob(
            String name,
            PaymentService paymentService,
            BankProxyProperties properties,
            IntFunction<List<T>> pick,
            Function<T, CompletedRequest> callBank) {
        GroupCommit<CompletedRequest, CompletedRequest> replies = new GroupCommit<>(properties.batchSize(), batch -> {
            paymentService.saveReplies(batch);
            return batch;
        });
        dueWork = new DueWork<>(name, properties.openCalls(), properties.batchSize(), pick, due -> replies.save(callBank.apply(due)));
        claimFor = properties.claimFor();
    }

    @Scheduled(fixedDelayString = "${bank-proxy.poll-every}")
    void start() {
        dueWork.start();
    }

    // All jobs stop at this event, so their open calls end at the same time, and not one job after the other.
    @EventListener(ContextClosedEvent.class)
    void stop() {
        dueWork.shutdown();
    }

    @Override
    public void destroy() throws InterruptedException {
        // Later than that, another instance takes the payment.
        dueWork.awaitTermination(claimFor);
    }
}
