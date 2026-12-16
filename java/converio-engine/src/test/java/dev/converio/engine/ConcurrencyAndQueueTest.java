package dev.converio.engine;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.converio.engine.concurrency.BoundedConversionExecutor;
import dev.converio.engine.concurrency.BoundedConversionExecutor.ExecutorSnapshot;
import dev.converio.engine.exception.ConverioException.EngineOverloadedException;
import dev.converio.engine.exception.ErrorCode;
import dev.converio.engine.ipc.StdioEngineServer;
import dev.converio.engine.registry.ConverterRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Demonstrates and verifies bounded task queues ({@code ArrayBlockingQueue}), {@code Semaphore}
 * concurrency limits, {@code ConcurrentHashMap} in-flight cancellation, and thread-safe telemetry
 * ({@code ConcurrentLinkedDeque} + {@code AtomicLong}) in {@link BoundedConversionExecutor} and
 * {@link StdioEngineServer}.
 */
class ConcurrencyAndQueueTest {
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void boundedArrayBlockingQueueRejectsOverflowWithStructuredEngineOverloadedError() throws Exception {
        // 1 worker + bounded queue capacity of 1 -> 3rd concurrent task must trigger backpressure.
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);

        try (BoundedConversionExecutor executor = new BoundedConversionExecutor(1, 1, 1, 8)) {
            Future<String> running = executor.submit("task-1", () -> {
                started.countDown();
                assertTrue(release.await(5, TimeUnit.SECONDS));
                return "ok-1";
            });
            assertTrue(started.await(5, TimeUnit.SECONDS));

            // Occupies the single bounded queue slot.
            Future<String> queued = executor.submit("task-2", () -> "ok-2");

            // Overflow beyond capacity=1 must throw EngineOverloadedException (ENGINE_OVERLOADED).
            EngineOverloadedException ex = assertThrows(EngineOverloadedException.class,
                    () -> executor.submit("task-3", () -> "rejected"));
            assertEquals(ErrorCode.ENGINE_OVERLOADED, ex.getErrorCode());

            release.countDown();
            assertEquals("ok-1", running.get(5, TimeUnit.SECONDS));
            assertEquals("ok-2", queued.get(5, TimeUnit.SECONDS));

            ExecutorSnapshot snap = executor.snapshot();
            assertEquals(3, snap.submittedCount());
            assertEquals(2, snap.completedCount());
            assertEquals(1, snap.rejectedCount());
            assertEquals(2, snap.recentHistoryCount());
        }
    }

    @Test
    void semaphoreEnforcesMaxActiveConcurrencyPermitsUnderParallelLoad() throws Exception {
        // 4 worker threads, but Semaphore allows at most 2 concurrent conversions at any instant.
        AtomicInteger active = new AtomicInteger();
        AtomicInteger peakActive = new AtomicInteger();

        try (BoundedConversionExecutor executor = new BoundedConversionExecutor(4, 16, 2, 16)) {
            List<Future<Integer>> futures = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                final int id = i;
                futures.add(executor.submit("permit-" + id, () -> {
                    int now = active.incrementAndGet();
                    peakActive.accumulateAndGet(now, Math::max);
                    try {
                        Thread.sleep(40);
                        return id;
                    } finally {
                        active.decrementAndGet();
                    }
                }));
            }
            for (Future<Integer> f : futures) {
                f.get(5, TimeUnit.SECONDS);
            }
            assertTrue(peakActive.get() <= 2, "Semaphore permit cap exceeded; peak was " + peakActive.get());
            assertEquals(8, executor.snapshot().completedCount());
        }
    }

    @Test
    void concurrentHashMapTracksInFlightTaskAndSupportsCancellation() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch interrupted = new CountDownLatch(1);

        try (BoundedConversionExecutor executor = new BoundedConversionExecutor(2, 8, 2, 8)) {
            executor.submit("cancel-me", () -> {
                started.countDown();
                try {
                    Thread.sleep(10_000);
                } catch (InterruptedException ex) {
                    interrupted.countDown();
                    throw ex;
                }
                return "done";
            });
            assertTrue(started.await(5, TimeUnit.SECONDS));
            assertTrue(executor.cancel("cancel-me"));
            assertTrue(interrupted.await(5, TimeUnit.SECONDS));
            assertFalse(executor.cancel("cancel-me")); // already removed from ConcurrentHashMap

            ExecutorSnapshot snap = executor.snapshot();
            assertEquals(1, snap.cancelledCount());
            assertEquals(0, snap.inFlightCount());
        }
    }

    @Test
    void stdioServerExposesLiveExecutorStatsAndRegistryAdjacency(@TempDir Path tmp) throws Exception {
        Path src = tmp.resolve("data.json");
        Path dst = tmp.resolve("data.yaml");
        Files.writeString(src, "{\"mode\":\"hybrid\"}");

        StdioEngineServer server = new StdioEngineServer(ConverterRegistry.createDefault());
        String ndjson = mapper.writeValueAsString(mapper.createObjectNode()
                .put("protocolVersion", 1)
                .put("requestId", "r-1")
                .put("op", "convert")
                .put("streamProgress", true)
                .put("inputPath", src.toString())
                .put("outputPath", dst.toString())
                .put("from", "json")
                .put("to", "yaml"))
                + "\n{\"protocolVersion\":1,\"op\":\"capabilities\"}"
                + "\n{\"protocolVersion\":1,\"op\":\"stats\"}"
                + "\n{\"protocolVersion\":1,\"op\":\"shutdown\"}\n";

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        server.serve(new ByteArrayInputStream(ndjson.getBytes(StandardCharsets.UTF_8)), out);

        List<ObjectNode> frames = out.toString(StandardCharsets.UTF_8).lines()
                .filter(l -> !l.isBlank())
                .map(l -> {
                    try {
                        return (ObjectNode) mapper.readTree(l);
                    } catch (Exception e) {
                        throw new RuntimeException(e);
                    }
                }).toList();

        ObjectNode caps = frames.stream().filter(f -> f.has("adjacency")).findFirst().orElseThrow();
        assertTrue(caps.path("adjacency").has("png"));
        assertTrue(caps.path("adjacency").has("json"));
        assertTrue(caps.path("totalFormats").asInt() >= 10);

        ObjectNode stats = frames.stream().filter(f -> f.has("executor")).findFirst().orElseThrow();
        assertEquals(BoundedConversionExecutor.DEFAULT_QUEUE_CAPACITY, stats.path("executor").path("queueCapacity").asInt());
        assertTrue(stats.path("executor").path("submittedCount").asLong() >= 1);
    }
}
