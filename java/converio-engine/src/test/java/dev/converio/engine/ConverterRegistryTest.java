package dev.converio.engine;

import dev.converio.engine.model.ConversionModels.ConversionEdge;
import dev.converio.engine.model.ConversionModels.ConversionRequest;
import dev.converio.engine.model.ConversionModels.ConversionResult;
import dev.converio.engine.model.ConversionModels.DefaultOptions;
import dev.converio.engine.model.FormatId;
import dev.converio.engine.registry.ConverterRegistry;
import dev.converio.engine.spi.FormatConverter;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Demonstrates and verifies {@link ConverterRegistry}'s {@code HashMap} and {@code HashSet} indexing
 * and {@code ReentrantReadWriteLock} thread-safe concurrent lookups and dynamic registration.
 */
class ConverterRegistryTest {

    @Test
    void hashMapAndHashSetIndexesResolveIdsEdgesAndOutgoingTargetsInO1() {
        ConverterRegistry registry = ConverterRegistry.createDefault();

        // HashMap<String, FormatConverter<?>> lookup by ID
        assertTrue(registry.findById("java-image").isPresent());
        assertTrue(registry.findById("java-data").isPresent());
        assertTrue(registry.findById("unknown").isEmpty());

        // HashMap<FormatId, HashSet<FormatId>> outgoing adjacency lookups
        Set<FormatId> pngTargets = registry.supportedTargets(FormatId.of("png"));
        assertEquals(Set.of(
                FormatId.of("png"), FormatId.of("jpg"), FormatId.of("bmp"),
                FormatId.of("gif"), FormatId.of("tiff")
        ), pngTargets);

        Set<FormatId> jsonTargets = registry.supportedTargets(FormatId.of("json"));
        assertEquals(Set.of(
                FormatId.of("json"), FormatId.of("yaml"), FormatId.of("xml"), FormatId.of("csv")
        ), jsonTargets);

        // HashSet<FormatId> distinct formats and O(1) supports check
        assertTrue(registry.supports(FormatId.of("webp"), FormatId.of("png")));
        assertFalse(registry.supports(FormatId.of("png"), FormatId.of("webp")));
        assertTrue(registry.supportedFormats().contains(FormatId.of("webp")));
        assertTrue(registry.supportedSourceFormats().contains(FormatId.of("json")));
        assertEquals(Set.of(), registry.supportedTargets(FormatId.of("pdf")));
    }

    @Test
    void readWriteLockSafelyHandlesConcurrentLookupsAndDynamicRegistration() throws Exception {
        ConverterRegistry registry = ConverterRegistry.createDefault();
        FormatConverter<DefaultOptions> customConverter = new StubConverter("custom-md", FormatId.of("md"), FormatId.of("txt"));

        try (ExecutorService pool = Executors.newFixedThreadPool(6)) {
            List<Callable<Boolean>> tasks = new ArrayList<>();
            for (int i = 0; i < 40; i++) {
                final int idx = i;
                tasks.add(() -> {
                    if (idx == 10) {
                        registry.register(customConverter);
                    }
                    boolean pngToJpg = registry.supports(FormatId.of("png"), FormatId.of("jpg"));
                    boolean jsonPresent = registry.resolve(FormatId.of("json"), FormatId.of("yaml")).isPresent();
                    return pngToJpg && jsonPresent;
                });
            }

            List<Future<Boolean>> results = pool.invokeAll(tasks);
            for (Future<Boolean> f : results) {
                assertTrue(f.get());
            }
        }

        assertTrue(registry.findById("custom-md").isPresent());
        assertTrue(registry.supports(FormatId.of("md"), FormatId.of("txt")));
        assertEquals(Set.of(FormatId.of("txt")), registry.supportedTargets(FormatId.of("md")));
    }

    private record StubConverter(String id, FormatId from, FormatId to) implements FormatConverter<DefaultOptions> {
        @Override
        public String displayName() {
            return "Stub " + id;
        }

        @Override
        public Class<DefaultOptions> optionsType() {
            return DefaultOptions.class;
        }

        @Override
        public DefaultOptions parseOptions(Map<String, Object> rawOptions) {
            return DefaultOptions.INSTANCE;
        }

        @Override
        public Set<ConversionEdge> supportedEdges() {
            return Set.of(new ConversionEdge(from, to));
        }

        @Override
        public ConversionResult convert(ConversionRequest<DefaultOptions> request) {
            return new ConversionResult(id, from.value(), to.value(), request.outputPath().toString(), 0, 0, "", Map.of());
        }
    }
}
