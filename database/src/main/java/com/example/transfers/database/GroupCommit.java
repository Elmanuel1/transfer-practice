package com.example.transfers.database;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

/**
 * Saves what comes at the same moment in one transaction. So however many threads have something to save, they need one
 * connection, and wait for one commit. When a transaction fails, it fails for all that is in it.
 */
public final class GroupCommit<T, R> implements Runnable {

    private record Waiting<T, R>(T value, CompletableFuture<R> saved) {}

    private final int batchSize;
    private final Function<List<T>, List<R>> save;
    private final BlockingQueue<Waiting<T, R>> waiting = new LinkedBlockingQueue<>();
    // One more run can wait: it finds all values that came until it starts, so further ones are not needed.
    private final ExecutorService saver = new ThreadPoolExecutor(
            1, 1, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(1), Thread.ofVirtual().factory(), new ThreadPoolExecutor.DiscardPolicy());

    /** The save gets at most so many values, and returns a result for each, in the same order. */
    public GroupCommit(int batchSize, Function<List<T>, List<R>> save) {
        this.batchSize = batchSize;
        this.save = save;
    }

    /** Waits until the value is saved. */
    public R save(T value) {
        CompletableFuture<R> saved = new CompletableFuture<>();
        waiting.add(new Waiting<>(value, saved));
        saver.execute(this);
        return saved.join();
    }

    @Override
    public void run() {
        List<Waiting<T, R>> batch = new ArrayList<>();
        while (waiting.drainTo(batch, batchSize) > 0) {
            try {
                List<R> results = save.apply(batch.stream().map(Waiting::value).toList());
                for (int i = 0; i < batch.size(); i++) {
                    batch.get(i).saved().complete(results.get(i));
                }
            } catch (RuntimeException | Error failed) {
                batch.forEach(value -> value.saved().completeExceptionally(failed));
            }
            batch.clear();
        }
    }
}
