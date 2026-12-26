package com.example.transfers.config;

import java.time.Duration;
import java.time.Instant;
import lombok.extern.slf4j.Slf4j;

/** Reports the requests that a person has to look at, and then asks for every request that waits for long. */
@Slf4j
class ConfirmJob implements Job {

    private final ConfirmHandler handler;
    private final ConfirmProperties properties;

    ConfirmJob(ConfirmHandler handler, ConfirmProperties properties, Metrics metrics) {
        this.handler = handler;
        this.properties = properties;
        for (String request : handler.requests()) {
            metrics.value(
                    "transfer.requests.overdue",
                    "Requests that wait for longer than their limit, so a person has to look",
                    () -> countOverdue(request, Instant.now()),
                    "request",
                    request);
        }
    }

    @Override
    public String name() {
        return "manual-confirm";
    }

    @Override
    public Duration every() {
        return properties.every();
    }

    /** Two instances at once are safe: both get the same answers, and each is saved once. */
    @Override
    public WithoutRedis withoutRedis() {
        return WithoutRedis.RUN;
    }

    @Override
    public void run() {
        Instant now = Instant.now();
        int overdue = handler.requests().stream().mapToInt(request -> countOverdue(request, now)).sum();
        if (overdue > 0) {
            log.atError().addKeyValue("overdue", overdue).log("{} requests wait for longer than their limit, a person has to look", overdue);
        }
        handler.confirm(now.minus(properties.after()), now.minus(properties.takeMoneyLimit()), properties.size());
    }

    private int countOverdue(String request, Instant now) {
        Instant limitForTheJob = now.minus(properties.timeForJob());
        return handler.countOverdue(
                request, limitForTheJob.minus(properties.takeMoneyLimit()), limitForTheJob.minus(properties.recordResultLimit()));
    }
}
