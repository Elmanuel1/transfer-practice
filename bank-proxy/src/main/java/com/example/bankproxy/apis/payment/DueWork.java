package com.example.bankproxy.apis.payment;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.IntFunction;
import lombok.extern.slf4j.Slf4j;

/**
 * Picks batch after batch of due work until there is none, and does each piece in a thread of its own. It never picks more than
 * calls are free, so a slow bank leaves the rest to other instances.
 */
@Slf4j
class DueWork<T> implements Runnable {

    private final String name;
    private final int batchSize;
    private final IntFunction<List<T>> pick;
    private final Consumer<T> work;
    private final Semaphore freeCalls;
    // One thread picks, so a busy moment leaves the other database connections to the callers and the answers. One more start can
    // wait: it sees all work that was saved until then, so further ones are not needed.
    private final ExecutorService picker = new ThreadPoolExecutor(
            1, 1, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(1), Thread.ofVirtual().factory(), new ThreadPoolExecutor.DiscardPolicy());
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    DueWork(String name, int openCalls, int batchSize, IntFunction<List<T>> pick, Consumer<T> work) {
        this.name = name;
        this.batchSize = batchSize;
        this.pick = pick;
        this.work = work;
        freeCalls = new Semaphore(openCalls);
    }

    void start() {
        picker.execute(this);
    }

    @Override
    public void run() {
        try {
            List<T> batch;
            do {
                int limit = Math.min(batchSize, freeCalls.availablePermits());
                // Without a free call, the end of the next one starts another look.
                batch = limit == 0 || picker.isShutdown() ? List.of() : pick.apply(limit);
                // Only this thread takes them, so there are still as many.
                freeCalls.acquireUninterruptibly(batch.size());
                batch.forEach(piece -> executor.execute(() -> {
                    try {
                        work.accept(piece);
                    } catch (RuntimeException failed) {
                        // What was picked is due again once its claim has run out.
                        log.warn("Could not finish one of the {}. It is tried again", name, failed);
                    } finally {
                        freeCalls.release();
                        start();
                    }
                }));
            } while (!batch.isEmpty());
        } catch (RuntimeException failed) {
            log.warn("Could not pick {}. It is tried again", name, failed);
        }
    }

    /** Stops the search for work, and what was just found is still done. */
    void pickNoMore() {
        picker.shutdown();
    }

    /** Lets the open calls end, with what they save. */
    void awaitOpenCalls(Duration longest) throws InterruptedException {
        long end = System.nanoTime() + longest.toNanos();
        boolean isDone = picker.awaitTermination(longest.toNanos(), TimeUnit.NANOSECONDS);
        executor.shutdown();
        if (!isDone || !executor.awaitTermination(end - System.nanoTime(), TimeUnit.NANOSECONDS)) {
            log.warn("The app stops with open {}. The bank is asked about them later", name);
        }
    }
}
