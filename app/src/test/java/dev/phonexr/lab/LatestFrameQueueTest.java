package dev.phonexr.lab;

import org.junit.Test;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.Executor;
import static org.junit.Assert.*;

public class LatestFrameQueueTest {
    private static class ManualExecutor implements Executor {
        final ArrayDeque<Runnable> tasks = new ArrayDeque<>();
        public void execute(Runnable task) { tasks.add(task); }
        void run() { while (!tasks.isEmpty()) tasks.remove().run(); }
    }
    @Test public void keepsOnlyLatestWaitingFrameAndDisposesAllExactlyOnce() {
        ManualExecutor executor = new ManualExecutor();
        List<Integer> processed = new ArrayList<>(), disposed = new ArrayList<>();
        LatestFrameQueue<Integer> queue = new LatestFrameQueue<>(executor, processed::add, disposed::add);
        queue.offer(1); queue.offer(2); queue.offer(3);
        assertEquals(1, executor.tasks.size());
        executor.run();
        assertEquals(Arrays.asList(3), processed);
        assertEquals(Arrays.asList(1, 2, 3), disposed);
        assertEquals(2, queue.takeDroppedCount());
        assertEquals(0, queue.takeDroppedCount());
    }
    @Test public void immediatelyProcessesLatestArrivalAfterCurrentInference() {
        ManualExecutor executor = new ManualExecutor();
        List<Integer> processed = new ArrayList<>(), disposed = new ArrayList<>();
        @SuppressWarnings("unchecked") LatestFrameQueue<Integer>[] holder = new LatestFrameQueue[1];
        holder[0] = new LatestFrameQueue<>(executor, value -> {
            processed.add(value);
            if (value == 1) { holder[0].offer(2); holder[0].offer(3); }
        }, disposed::add);
        holder[0].offer(1); executor.run();
        assertEquals(Arrays.asList(1, 3), processed);
        assertEquals(Arrays.asList(2, 1, 3), disposed);
    }
    @Test public void closeDiscardsWaitingAndFutureFramesWithoutProcessing() {
        ManualExecutor executor = new ManualExecutor();
        List<Integer> processed = new ArrayList<>(), disposed = new ArrayList<>();
        LatestFrameQueue<Integer> queue = new LatestFrameQueue<>(executor, processed::add, disposed::add);
        queue.offer(1); queue.close(); queue.close(); queue.offer(2); executor.run();
        assertTrue(processed.isEmpty());
        assertEquals(Arrays.asList(1, 2), disposed);
    }
    @Test public void processingFailureDisposesCurrentAndPendingFrames() {
        ManualExecutor executor = new ManualExecutor();
        List<Integer> disposed = new ArrayList<>();
        @SuppressWarnings("unchecked") LatestFrameQueue<Integer>[] holder = new LatestFrameQueue[1];
        holder[0] = new LatestFrameQueue<>(executor, value -> {
            holder[0].offer(2); throw new IllegalStateException("test");
        }, disposed::add);
        holder[0].offer(1);
        try { executor.run(); fail("exception expected"); } catch (IllegalStateException expected) { }
        assertEquals(Arrays.asList(2, 1), disposed);
    }
    @Test public void rejectedExecutorDoesNotLeakInput() {
        List<Integer> disposed = new ArrayList<>();
        LatestFrameQueue<Integer> queue = new LatestFrameQueue<>(task -> {
            throw new java.util.concurrent.RejectedExecutionException("closed");
        }, value -> fail("must not run"), disposed::add);
        try { queue.offer(1); fail("exception expected"); }
        catch (java.util.concurrent.RejectedExecutionException expected) { }
        queue.offer(2);
        assertEquals(Arrays.asList(1, 2), disposed);
    }
    @Test public void fastProducerCannotCreateAnInferenceBacklog() throws Exception {
        java.util.concurrent.ExecutorService executor = java.util.concurrent.Executors.newSingleThreadExecutor();
        java.util.concurrent.CountDownLatch started = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
        List<Integer> processed = java.util.Collections.synchronizedList(new ArrayList<>());
        List<Integer> disposed = java.util.Collections.synchronizedList(new ArrayList<>());
        LatestFrameQueue<Integer> queue = new LatestFrameQueue<>(executor, value -> {
            processed.add(value);
            if (value == 1) {
                started.countDown();
                try { release.await(); } catch (InterruptedException error) { Thread.currentThread().interrupt(); }
            }
        }, disposed::add);
        try {
            queue.offer(1);
            assertTrue(started.await(5, java.util.concurrent.TimeUnit.SECONDS));
            for (int i = 2; i <= 100; i++) queue.offer(i);
            release.countDown();
            executor.shutdown();
            assertTrue(executor.awaitTermination(5, java.util.concurrent.TimeUnit.SECONDS));
            assertEquals(Arrays.asList(1, 100), processed);
            assertEquals(100, disposed.size());
            assertEquals(100, new java.util.HashSet<>(disposed).size());
        } finally { release.countDown(); queue.close(); executor.shutdownNow(); }
    }
}
