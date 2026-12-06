package dev.phonexr.lab;

import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/** One running item and at most one waiting item. New input replaces stale waiting input. */
public final class LatestFrameQueue<T> implements AutoCloseable {
    private final Executor executor;
    private final Consumer<T> process, dispose;
    private final AtomicInteger dropped = new AtomicInteger();
    private T pending;
    private boolean scheduled, closed;

    public LatestFrameQueue(Executor executor, Consumer<T> process, Consumer<T> dispose) {
        this.executor = executor;
        this.process = process;
        this.dispose = dispose;
    }

    public void offer(T value) {
        T replaced;
        boolean launch = false;
        synchronized (this) {
            if (closed) replaced = value;
            else {
                replaced = pending;
                pending = value;
                if (!scheduled) { scheduled = true; launch = true; }
            }
        }
        if (replaced != null) { dropped.incrementAndGet(); dispose.accept(replaced); }
        if (launch) {
            try { executor.execute(this::drain); }
            catch (RuntimeException error) { close(); throw error; }
        }
    }

    private void drain() {
        while (true) {
            T next;
            synchronized (this) {
                next = pending;
                pending = null;
                if (next == null) { scheduled = false; return; }
            }
            try { process.accept(next); }
            catch (RuntimeException | Error error) { close(); throw error; }
            finally { dispose.accept(next); }
        }
    }

    public int takeDroppedCount() { return dropped.getAndSet(0); }

    @Override public void close() {
        T remaining;
        synchronized (this) { closed = true; remaining = pending; pending = null; }
        if (remaining != null) dispose.accept(remaining);
    }
}
