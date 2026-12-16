package dev.converio.engine;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.converio.engine.exception.ConverioException;
import dev.converio.engine.ipc.StdioEngineServer;
import dev.converio.engine.model.ConversionModels.ConversionResult;
import dev.converio.engine.model.FormatId;
import dev.converio.engine.registry.ConverterRegistry;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Executable JAR entry point for the Converio Java 21 Conversion Engine.
 *
 * <p>Modes:
 * <ul>
 *   <li>{@code --stdio} (or no args): persistent versioned NDJSON stdin/stdout worker.</li>
 *   <li>{@code --version}: prints engine name, version, protocol version, and JVM version.</li>
 *   <li>{@code --capabilities}: prints JSON capabilities manifest.</li>
 *   <li>{@code convert --input <in> --output <out> --from <fmt> --to <fmt> [--quality <n>] [--pretty <bool>]}:
 *       single-shot file conversion returning structured JSON.</li>
 * </ul>
 */
public final class Main {
    private Main() {
    }

    public static void main(String[] args) throws Exception {
        ConverterRegistry registry = ConverterRegistry.createDefault();
        StdioEngineServer server = new StdioEngineServer(registry);
        ObjectMapper mapper = new ObjectMapper();

        if (args.length == 0 || "--stdio".equals(args[0])) {
            server.serve(System.in, System.out);
            return;
        }
        if ("--version".equals(args[0])) {
            System.out.println(StdioEngineServer.ENGINE_NAME + " " + StdioEngineServer.ENGINE_VERSION
                    + " (protocol v" + StdioEngineServer.PROTOCOL_VERSION + ", Java " + System.getProperty("java.version") + ")");
            return;
        }
        if ("--capabilities".equals(args[0])) {
            System.out.println(mapper.writerWithDefaultPrettyPrinter().writeValueAsString(server.handleCapabilities()));
            return;
        }
        if ("convert".equals(args[0])) {
            int exit = runSingleShot(args, registry, mapper);
            if (exit != 0) {
                System.exit(exit);
            }
            return;
        }
        System.err.println("Usage: converio-engine [--stdio | --version | --capabilities | convert --input <in> --output <out> --from <fmt> --to <fmt>]");
        System.exit(2);
    }

    private static int runSingleShot(String[] args, ConverterRegistry registry, ObjectMapper mapper) throws Exception {
        String input = null;
        String output = null;
        String from = null;
        String to = null;
        Map<String, Object> options = new LinkedHashMap<>();

        for (int i = 1; i < args.length; i++) {
            switch (args[i]) {
                case "--input", "-i" -> input = nextArg(args, ++i, "--input");
                case "--output", "-o" -> output = nextArg(args, ++i, "--output");
                case "--from", "-f" -> from = nextArg(args, ++i, "--from");
                case "--to", "-t" -> to = nextArg(args, ++i, "--to");
                case "--quality", "-q" -> options.put("quality", Integer.parseInt(nextArg(args, ++i, "--quality")));
                case "--max-width" -> options.put("maxWidth", Integer.parseInt(nextArg(args, ++i, "--max-width")));
                case "--max-height" -> options.put("maxHeight", Integer.parseInt(nextArg(args, ++i, "--max-height")));
                case "--grayscale" -> options.put("grayscale", true);
                case "--pretty" -> options.put("pretty", Boolean.parseBoolean(nextArg(args, ++i, "--pretty")));
                default -> {
                    System.err.println("Unknown option: " + args[i]);
                    return 2;
                }
            }
        }
        if (input == null || output == null || from == null || to == null) {
            System.err.println("convert requires --input, --output, --from, and --to.");
            return 2;
        }

        try {
            ConversionResult result = registry.dispatch(Path.of(input), Path.of(output), FormatId.of(from), FormatId.of(to), options);
            System.out.println(mapper.writerWithDefaultPrettyPrinter().writeValueAsString(result));
            return 0;
        } catch (ConverioException ex) {
            System.err.println(ex.getErrorCode() + ": " + ex.getMessage());
            return 1;
        }
    }

    private static String nextArg(String[] args, int index, String flag) {
        if (index >= args.length) {
            throw new IllegalArgumentException("Missing value for " + flag);
        }
        return args[index];
    }
}
