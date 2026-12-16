package dev.converio.engine.concurrency;

import dev.converio.engine.exception.ConverioException.EngineOverloadedException;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Bounded local execution controller for Converio's Java 21 subprocess worker.
 *
 * <p>Deliberately avoids duplicating C#'s {@code JobQueue} (which owns multi-file job scheduling,
 * output path reservation, Trash semantics, and UI notifications). Instead, this class enforces
 * JVM-local concurrency safety and backpressure using standard Java concurrency primitives:
 * <ul>
 *   <li>{@link ArrayBlockingQueue}: explicit bounded task queue rejecting overflow with
 *       {@link EngineOverloadedException} instead of unbounded memory growth.</li>
 *   <li>{@link Semaphore}: caps simultaneously active heavy conversions to protect the JVM heap.</li>
 *   <li>{@link ConcurrentHashMap}: lock-free tracking of in-flight {@code requestId -> Future} for cancellation.</li>
 *   <li>{@link ConcurrentLinkedDeque} and {@link AtomicLong}: thread-safe recent execution telemetry.</li>
 * </ul>
 */
public final class BoundedConversionExecutor implements AutoCloseable {
    public static final int DEFAULT_WORKERS = 2;
    public static final int DEFAULT_QUEUE_CAPACITY = 16;
    public static final int DEFAULT_MAX_PERMITS = 2;
    public static final int DEFAULT_HISTORY_LIMIT = 64;

    public enum TaskOutcome {
        COMPLETED,
        FAILED,
        CANCELLED
    }

    public record ExecutionRecord(
            String requestId,
            TaskOutcome outcome,
            long durationMs,
            Instant finishedAt
    ) {
    }

    public record ExecutorSnapshot(
            int workerThreads,
            int queueCapacity,
            int queuedTasks,
            int maxConcurrencyPermits,
            int activeConcurrencyPermits,
            int inFlightCount,
            long submittedCount,
            long completedCount,
            long failedCount,
            long cancelledCount,
            long rejectedCount,
            int recentHistoryCount
    ) {
    }

    private record InFlightTask(Future<?> future, AtomicBoolean outcomeRecorded) {
    }

    private final int workerThreads;
    private final int queueCapacity;
    private final int maxConcurrencyPermits;
    private final int historyLimit;
    private final ArrayBlockingQueue<Runnable> boundedQueue;
    private final ThreadPoolExecutor pool;
    private final Semaphore concurrencyLimiter;
    private final ConcurrentHashMap<String, InFlightTask> inFlight = new ConcurrentHashMap<>();
    private final ConcurrentLinkedDeque<ExecutionRecord> recentHistory = new ConcurrentLinkedDeque<>();

    private final AtomicLong submittedCount = new AtomicLong();
    private final AtomicLong completedCount = new AtomicLong();
    private final AtomicLong failedCount = new AtomicLong();
    private final AtomicLong cancelledCount = new AtomicLong();
    private final AtomicLong rejectedCount = new AtomicLong();

    public BoundedConversionExecutor() {
        this(DEFAULT_WORKERS, DEFAULT_QUEUE_CAPACITY, DEFAULT_MAX_PERMITS, DEFAULT_HISTORY_LIMIT);
    }

    public BoundedConversionExecutor(int workerThreads, int queueCapacity, int maxConcurrencyPermits, int historyLimit) {
        if (workerThreads < 1 || queueCapacity < 1 || maxConcurrencyPermits < 1 || historyLimit < 1) {
            throw new IllegalArgumentException("Executor bounds must all be >= 1.");
        }
        this.workerThreads = workerThreads;
        this.queueCapacity = queueCapacity;
        this.maxConcurrencyPermits = maxConcurrencyPermits;
        this.historyLimit = historyLimit;
        this.boundedQueue = new ArrayBlockingQueue<>(queueCapacity);
        this.concurrencyLimiter = new Semaphore(maxConcurrencyPermits, true);

        AtomicInteger threadSeq = new AtomicInteger(1);
        ThreadFactory factory = r -> {
            Thread t = new Thread(r, "converio-java-worker-" + threadSeq.getAndIncrement());
            t.setDaemon(true);
            return t;
        };
        this.pool = new ThreadPoolExecutor(
                workerThreads,
                workerThreads,
                30L,
                TimeUnit.SECONDS,
                boundedQueue,
                factory,
                new ThreadPoolExecutor.AbortPolicy()
        );
    }

    /**
     * Submits a conversion task to the bounded queue, acquiring a concurrency permit before running.
     *
     * @throws EngineOverloadedException if the bounded {@link ArrayBlockingQueue} is at capacity
     */
    public <T> Future<T> submit(String requestId, Callable<T> task) throws EngineOverloadedException {
        Objects.requireNonNull(requestId, "requestId");
        Objects.requireNonNull(task, "task");
        submittedCount.incrementAndGet();

        AtomicBoolean outcomeRecorded = new AtomicBoolean(false);
        try {
            Future<T> future = pool.submit(() -> {
                long startNanos = System.nanoTime();
                boolean acquired = false;
                TaskOutcome outcome = TaskOutcome.FAILED;
                try {
                    concurrencyLimiter.acquire();
                    acquired = true;
                    T result = task.call();
                    outcome = TaskOutcome.COMPLETED;
                    return result;
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    outcome = TaskOutcome.CANCELLED;
                    throw ex;
                } catch (Throwable ex) {
                    if (Thread.currentThread().isInterrupted()) {
                        outcome = TaskOutcome.CANCELLED;
                    }
                    throw ex;
                } finally {
                    if (acquired) {
                        concurrencyLimiter.release();
                    }
                    inFlight.remove(requestId);
                    if (outcomeRecorded.compareAndSet(false, true)) {
                        switch (outcome) {
                            case COMPLETED -> completedCount.incrementAndGet();
                            case CANCELLED -> cancelledCount.incrementAndGet();
                            case FAILED -> failedCount.incrementAndGet();
                        }
                        long durationMs = (System.nanoTime() - startNanos) / 1_000_000L;
                        recordHistory(new ExecutionRecord(requestId, outcome, durationMs, Instant.now()));
                    }
                }
            });
            inFlight.put(requestId, new InFlightTask(future, outcomeRecorded));
            return future;
        } catch (RejectedExecutionException ex) {
            rejectedCount.incrementAndGet();
            throw new EngineOverloadedException(queueCapacity);
        }
    }

    /**
     * Cooperatively cancels a queued or running task tracked in {@link #inFlight}.
     */
    public boolean cancel(String requestId) {
        if (requestId == null || requestId.isBlank()) {
            return false;
        }
        InFlightTask tracked = inFlight.remove(requestId);
        if (tracked == null) {
            return false;
        }
        boolean cancelled = tracked.future().cancel(true);
        if (cancelled && tracked.outcomeRecorded().compareAndSet(false, true)) {
            cancelledCount.incrementAndGet();
            recordHistory(new ExecutionRecord(requestId, TaskOutcome.CANCELLED, 0L, Instant.now()));
        }
        return cancelled;
    }

    /**
     * Waits for all currently tracked in-flight tasks to complete (used during graceful shutdown).
     */
    public void awaitInFlight() {
        for (InFlightTask tracked : List.copyOf(inFlight.values())) {
            try {
                tracked.future().get();
            } catch (Exception ignored) {
                // Task finished with exception or cancellation.
            }
        }
    }

    public List<ExecutionRecord> recentHistory() {
        return List.copyOf(recentHistory);
    }

    public ExecutorSnapshot snapshot() {
        int activePermits = maxConcurrencyPermits - concurrencyLimiter.availablePermits();
        return new ExecutorSnapshot(
                workerThreads,
                queueCapacity,
                boundedQueue.size(),
                maxConcurrencyPermits,
                Math.max(0, activePermits),
                inFlight.size(),
                submittedCount.get(),
                completedCount.get(),
                failedCount.get(),
                cancelledCount.get(),
                rejectedCount.get(),
                recentHistory.size()
        );
    }

    private void recordHistory(ExecutionRecord record) {
        recentHistory.addFirst(record);
        while (recentHistory.size() > historyLimit) {
            recentHistory.pollLast();
        }
    }

    @Override
    public void close() {
        for (InFlightTask tracked : inFlight.values()) {
            tracked.future().cancel(true);
        }
        inFlight.clear();
        pool.shutdownNow();
    }
}
