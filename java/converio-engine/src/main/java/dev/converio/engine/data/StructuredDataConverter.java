package dev.converio.engine.data;

import com.fasterxml.jackson.databind.JsonNode;
import dev.converio.engine.core.AbstractFormatConverter;
import dev.converio.engine.exception.ConverioException;
import dev.converio.engine.exception.ConverioException.UnsupportedConversionException;
import dev.converio.engine.model.ConversionModels.ConversionEdge;
import dev.converio.engine.model.ConversionModels.ConversionRequest;
import dev.converio.engine.model.ConversionModels.DataOptions;
import dev.converio.engine.model.FormatId;
import dev.converio.engine.spi.StructuredDataCodec;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Polymorphic structured-data converter supporting bidirectional conversions between
 * {@code json}, {@code yaml}, {@code xml}, and {@code csv} via pluggable {@link StructuredDataCodec} strategies.
 */
public final class StructuredDataConverter extends AbstractFormatConverter<DataOptions> {
    private final Map<FormatId, StructuredDataCodec> codecs;
    private final Set<ConversionEdge> edges;

    public StructuredDataConverter() {
        this(List.of(new JsonCodec(), new YamlCodec(), new XmlCodec(), new CsvCodec()));
    }

    public StructuredDataConverter(List<StructuredDataCodec> codecList) {
        Map<FormatId, StructuredDataCodec> map = new LinkedHashMap<>();
        for (StructuredDataCodec codec : codecList) {
            map.put(codec.format(), codec);
        }
        this.codecs = Collections.unmodifiableMap(map);

        Set<ConversionEdge> edgeSet = new LinkedHashSet<>();
        for (FormatId from : this.codecs.keySet()) {
            for (FormatId to : this.codecs.keySet()) {
                edgeSet.add(new ConversionEdge(from, to));
            }
        }
        this.edges = Set.copyOf(edgeSet);
    }

    @Override
    public String id() {
        return "java-data";
    }

    @Override
    public String displayName() {
        return "Converio Java Jackson Data Converter (JSON/YAML/XML/CSV)";
    }

    @Override
    public Class<DataOptions> optionsType() {
        return DataOptions.class;
    }

    @Override
    public DataOptions parseOptions(Map<String, Object> rawOptions) {
        if (rawOptions == null || rawOptions.isEmpty()) {
            return DataOptions.defaults();
        }
        boolean pretty = !(rawOptions.get("pretty") instanceof Boolean b) || b;
        String rootName = rawOptions.get("xmlRootName") instanceof String s ? s : "records";
        String itemName = rawOptions.get("xmlItemName") instanceof String s ? s : "item";
        char delimiter = ',';
        if (rawOptions.get("csvDelimiter") instanceof String d && !d.isEmpty()) {
            delimiter = d.charAt(0);
        }
        return new DataOptions(pretty, rootName, itemName, delimiter);
    }

    @Override
    public Set<ConversionEdge> supportedEdges() {
        return edges;
    }

    @Override
    protected Map<String, Object> doConvert(Path input, Path stagedOutput, ConversionRequest<DataOptions> request)
            throws ConverioException, IOException {
        StructuredDataCodec reader = codecs.get(request.from());
        StructuredDataCodec writer = codecs.get(request.to());
        if (reader == null || writer == null) {
            throw new UnsupportedConversionException(request.from().value(), request.to().value());
        }

        checkCancelled();
        request.progressListener().onProgress(0.25, "reading", "Parsing " + request.from() + " input");
        JsonNode tree;
        try (InputStream in = new BufferedInputStream(Files.newInputStream(input))) {
            tree = reader.read(in, request.options());
        }
        checkCancelled();
        request.progressListener().onProgress(0.70, "writing", "Encoding " + request.to() + " output");
        try (OutputStream out = new BufferedOutputStream(Files.newOutputStream(stagedOutput))) {
            writer.write(tree, out, request.options());
        }
        checkCancelled();

        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("nodeType", tree.getNodeType().name());
        meta.put("elementCount", tree.size());
        return meta;
    }
}
