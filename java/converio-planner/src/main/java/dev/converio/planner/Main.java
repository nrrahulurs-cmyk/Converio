package dev.converio.planner;

import dev.converio.planner.ipc.StdioPlannerServer;

/**
 * Entry point for the Converio Java 21 Route Planning Engine.
 *
 * <p>Run with {@code --stdio} (or no arguments) to start the NDJSON stdin/stdout IPC worker.
 */
public final class Main {
    private Main() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length > 0 && "--version".equals(args[0])) {
            System.out.println("converio-planner 1.0.0 (Java " + System.getProperty("java.version") + ")");
            return;
        }
        new StdioPlannerServer().serve(System.in, System.out);
    }
}
