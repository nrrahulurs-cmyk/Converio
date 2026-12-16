package dev.converio.engine.registry;

import dev.converio.engine.exception.ConverioException;
import dev.converio.engine.exception.ConverioException.UnsupportedConversionException;
import dev.converio.engine.factory.ConverterFactory;
import dev.converio.engine.model.ConversionModels.ConversionEdge;
import dev.converio.engine.model.ConversionModels.ConversionOptions;
import dev.converio.engine.model.ConversionModels.ConversionRequest;
import dev.converio.engine.model.ConversionModels.ConversionResult;
import dev.converio.engine.model.FormatId;
import dev.converio.engine.spi.FormatConverter;
import dev.converio.engine.spi.ProgressListener;

import java.nio.file.Path;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * Thread-safe polymorphic converter registry backed by {@link HashMap} and {@link HashSet} indexes
 * with {@link ReentrantReadWriteLock} concurrency control.
 *
 * <ul>
 *   <li>{@code byId}: {@link HashMap} indexing converters by stable converter ID.</li>
 *   <li>{@code byEdge}: {@link HashMap} providing O(1) dispatch by {@link ConversionEdge}.</li>
 *   <li>{@code adjacencyMap}: {@link HashMap} of {@link HashSet}s answering O(1) outgoing target queries per format.</li>
 *   <li>{@code supportedFormats}: {@link HashSet} tracking all distinct formats known to the engine.</li>
 * </ul>
 */
public final class ConverterRegistry {
    private final HashMap<String, FormatConverter<?>> byId = new HashMap<>();
    private final HashMap<ConversionEdge, FormatConverter<?>> byEdge = new HashMap<>();
    private final HashMap<FormatId, HashSet<FormatId>> adjacencyMap = new HashMap<>();
    private final HashSet<FormatId> supportedFormats = new HashSet<>();
    private final ReentrantReadWriteLock rwLock = new ReentrantReadWriteLock();

    public ConverterRegistry(Collection<? extends FormatConverter<?>> converters) {
        Objects.requireNonNull(converters, "converters");
        for (FormatConverter<?> converter : converters) {
            register(converter);
        }
    }

    public static ConverterRegistry createDefault() {
        return ConverterFactory.createDefaultRegistry();
    }

    public void register(FormatConverter<?> converter) {
        Objects.requireNonNull(converter, "converter");
        rwLock.writeLock().lock();
        try {
            byId.put(converter.id(), converter);
            for (ConversionEdge edge : converter.supportedEdges()) {
                byEdge.putIfAbsent(edge, converter);
                adjacencyMap.computeIfAbsent(edge.from(), ignored -> new HashSet<>()).add(edge.to());
                supportedFormats.add(edge.from());
                supportedFormats.add(edge.to());
            }
        } finally {
            rwLock.writeLock().unlock();
        }
    }

    public Optional<FormatConverter<?>> findById(String converterId) {
        rwLock.readLock().lock();
        try {
            return Optional.ofNullable(byId.get(converterId));
        } finally {
            rwLock.readLock().unlock();
        }
    }

    public List<FormatConverter<?>> converters() {
        rwLock.readLock().lock();
        try {
            return List.copyOf(byId.values());
        } finally {
            rwLock.readLock().unlock();
        }
    }

    public Map<ConversionEdge, FormatConverter<?>> edgeIndex() {
        rwLock.readLock().lock();
        try {
            return Collections.unmodifiableMap(new HashMap<>(byEdge));
        } finally {
            rwLock.readLock().unlock();
        }
    }

    /**
     * Returns the immutable set of direct target formats reachable from {@code from} via the {@link HashMap}/{@link HashSet} adjacency index.
     */
    public Set<FormatId> supportedTargets(FormatId from) {
        Objects.requireNonNull(from, "from");
        rwLock.readLock().lock();
        try {
            HashSet<FormatId> targets = adjacencyMap.get(from);
            return targets == null ? Set.of() : Set.copyOf(targets);
        } finally {
            rwLock.readLock().unlock();
        }
    }

    /**
     * Returns an immutable snapshot of all source formats that have at least one outgoing conversion edge.
     */
    public Set<FormatId> supportedSourceFormats() {
        rwLock.readLock().lock();
        try {
            return Set.copyOf(adjacencyMap.keySet());
        } finally {
            rwLock.readLock().unlock();
        }
    }

    /**
     * Returns an immutable snapshot of every distinct format (source or target) registered in this engine.
     */
    public Set<FormatId> supportedFormats() {
        rwLock.readLock().lock();
        try {
            return Set.copyOf(supportedFormats);
        } finally {
            rwLock.readLock().unlock();
        }
    }

    public boolean supports(FormatId from, FormatId to) {
        rwLock.readLock().lock();
        try {
            HashSet<FormatId> targets = adjacencyMap.get(from);
            return targets != null && targets.contains(to);
        } finally {
            rwLock.readLock().unlock();
        }
    }

    public Optional<FormatConverter<?>> resolve(FormatId from, FormatId to) {
        rwLock.readLock().lock();
        try {
            return Optional.ofNullable(byEdge.get(new ConversionEdge(from, to)));
        } finally {
            rwLock.readLock().unlock();
        }
    }

    public ConversionResult dispatch(
            Path inputPath,
            Path outputPath,
            FormatId from,
            FormatId to,
            Map<String, Object> rawOptions
    ) throws ConverioException {
        return dispatch(inputPath, outputPath, from, to, rawOptions, ProgressListener.NOOP);
    }

    public ConversionResult dispatch(
            Path inputPath,
            Path outputPath,
            FormatId from,
            FormatId to,
            Map<String, Object> rawOptions,
            ProgressListener progressListener
    ) throws ConverioException {
        FormatConverter<?> converter = resolve(from, to)
                .orElseThrow(() -> new UnsupportedConversionException(from.value(), to.value()));
        return invokeTyped(converter, inputPath, outputPath, from, to, rawOptions, progressListener);
    }

    private static <O extends ConversionOptions> ConversionResult invokeTyped(
            FormatConverter<O> converter,
            Path inputPath,
            Path outputPath,
            FormatId from,
            FormatId to,
            Map<String, Object> rawOptions,
            ProgressListener progressListener
    ) throws ConverioException {
        O options = converter.parseOptions(rawOptions);
        return converter.convert(new ConversionRequest<>(inputPath, outputPath, from, to, options, progressListener));
    }
}
