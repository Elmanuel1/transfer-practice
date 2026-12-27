package com.example.bankproxy.apis.payment;

import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;

/**
 * Takes one piece of due work after the other until there is none. Each piece that it takes starts one more thread, up to the
 * limit, so a long list is worked on by many and an empty one costs a single look.
 */
@Slf4j
class DueWork<T> implements Runnable {

    private final String name;
    private final Supplier<Optional<T>> take;
    private final Consumer<T> work;
    private final Semaphore free;
    // Only one thread looks for work, so a busy moment leaves the other database connections to the callers and the answers.
    private final ReentrantLock taking = new ReentrantLock();
    private final ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();

    DueWork(String name, int limit, Supplier<Optional<T>> take, Consumer<T> work) {
        this.name = name;
        this.take = take;
        this.work = work;
        free = new Semaphore(limit);
    }

    void start() {
        if (!free.tryAcquire()) {
            return;
        }
        try {
            threads.execute(this);
        } catch (RejectedExecutionException stopped) {
            log.debug("The app stops, so it takes no more {}", name);
        }
    }

    @Override
    public void run() {
        try {
            Optional<T> next = takeNext();
            while (next.isPresent()) {
                start();
                work.accept(next.get());
                next = takeNext();
            }
        } catch (RuntimeException failed) {
            // What was taken is due again once its claim has run out.
            log.warn("Could not finish one of the {}. It is tried again", name, failed);
        } finally {
            free.release();
        }
    }

    private Optional<T> takeNext() {
        taking.lock();
        try {
            return threads.isShutdown() ? Optional.empty() : take.get();
        } finally {
            taking.unlock();
        }
    }

    void takeNoMore() {
        taking.lock();
        try {
            threads.shutdown();
        } finally {
            taking.unlock();
        }
    }

    /** Lets the open calls end, with what they save. */
    void awaitOpenCalls(Duration longest) throws InterruptedException {
        if (!threads.awaitTermination(longest.toMillis(), TimeUnit.MILLISECONDS)) {
            log.warn("The app stops with open {}. The bank is asked about them later", name);
        }
    }
}
