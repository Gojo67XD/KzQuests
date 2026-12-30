package dev.kz.quests.core;

import java.util.ArrayDeque;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * One database thread. Writes run in submission order and are retried until the database
 * comes back. Reads and claims run after pending writes and fail fast while it is down.
 */
public final class DbWorker {
    public interface Op<T> { T run(Storage s) throws Exception; }

    private record Task<T>(String what, Op<T> op, Consumer<T> ok, Consumer<Exception> fail) {
        void run(Storage s) throws Exception {
            T result = op.run(s);
            if (ok != null) ok.accept(result);
        }
    }

    private final Storage storage;
    private final BiConsumer<String, Exception> errors;
    private final ArrayDeque<Task<?>> writes = new ArrayDeque<>();
    private final ArrayDeque<Task<?>> reads = new ArrayDeque<>();
    private final Thread thread;
    private boolean closing;
    private long deadline;

    public DbWorker(Storage storage, BiConsumer<String, Exception> errors) {
        this.storage = storage;
        this.errors = errors;
        this.thread = new Thread(this::loop, "KzQuests-DB");
        thread.setDaemon(true);
        thread.start();
    }

    public synchronized <T> void write(String what, Op<T> op, Consumer<T> ok) {
        if (closing) {
            errors.accept("write after shutdown dropped: " + what, null);
            return;
        }
        writes.add(new Task<>(what, op, ok, null));
        notifyAll();
    }

    public synchronized <T> void read(String what, Op<T> op, Consumer<T> ok, Consumer<Exception> fail) {
        if (closing) return;
        reads.add(new Task<>(what, op, ok, fail));
        notifyAll();
    }

    private void loop() {
        int attempts = 0;
        long lastLog = 0;
        while (true) {
            Task<?> task;
            boolean isWrite;
            synchronized (this) {
                while (writes.isEmpty() && reads.isEmpty() && !closing) {
                    try { wait(); } catch (InterruptedException e) { return; }
                }
                if (writes.isEmpty() && reads.isEmpty()) break;
                isWrite = !writes.isEmpty();
                task = isWrite ? writes.peek() : reads.poll();
            }
            try {
                task.run(storage);
                if (isWrite) {
                    synchronized (this) { writes.poll(); }
                    attempts = 0;
                }
            } catch (Exception e) {
                if (!isWrite) {
                    errors.accept(task.what(), e);
                    if (task.fail() != null) task.fail().accept(e);
                    continue;
                }
                attempts++;
                if (System.currentTimeMillis() - lastLog > 30_000) {
                    lastLog = System.currentTimeMillis();
                    errors.accept(task.what() + " (will retry)", e);
                }
                // A write that keeps failing on a working connection is broken, not waiting.
                if (attempts >= 10 && storage.healthy()) {
                    errors.accept("GIVING UP on " + task.what(), e);
                    synchronized (this) { writes.poll(); }
                    attempts = 0;
                    continue;
                }
                synchronized (this) {
                    for (Task<?> r; (r = reads.poll()) != null; ) {
                        if (r.fail() != null) r.fail().accept(e);
                    }
                    if (closing && System.currentTimeMillis() > deadline) break;
                    try { wait(Math.min(5000, 250L * attempts)); } catch (InterruptedException x) { return; }
                }
            }
        }
        synchronized (this) {
            writes.forEach(t -> errors.accept("NOT SAVED at shutdown: " + t.what(), null));
        }
        storage.close();
    }

    /** Flushes queued writes, waiting at most {@code timeoutMillis}. */
    public void shutdown(long timeoutMillis) {
        synchronized (this) {
            closing = true;
            reads.clear();
            deadline = System.currentTimeMillis() + timeoutMillis;
            notifyAll();
        }
        try {
            thread.join(timeoutMillis + 1000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        if (thread.isAlive()) errors.accept("database thread did not finish; data may be unsaved", null);
    }
}
