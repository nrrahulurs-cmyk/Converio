// Zero-network NDJSON stdio bridge to Converio's Java 21 LTS route planning engine (java/converio-planner).
// Uses System.Diagnostics.Process stdin/stdout only — zero System.Net.* references.

using System.Diagnostics;
using System.Text;
using System.Text.Json;
using System.Text.Json.Serialization;

namespace Filee.Core.Conversion;

/// <summary>
/// Delegates <see cref="RoutePlanner"/> queries to the Java 21 LTS <c>converio-planner.jar</c> worker over
/// line-delimited JSON (NDJSON) stdin/stdout IPC with graph-ID caching.
/// </summary>
public sealed class JavaRoutePlanBackend : IRoutePlanBackend, IDisposable
{
    private static readonly JsonSerializerOptions JsonOptions = new()
    {
        PropertyNamingPolicy = JsonNamingPolicy.CamelCase,
        PropertyNameCaseInsensitive = true,
        DefaultIgnoreCondition = JsonIgnoreCondition.WhenWritingNull,
    };

    private readonly string _javaExecutable;
    private readonly string _jarPath;
    private readonly bool _strict;
    private readonly Lock _lock = new();
    private readonly HashSet<string> _loadedGraphs = new(StringComparer.Ordinal);
    private Process? _process;
    private StreamWriter? _stdin;
    private StreamReader? _stdout;
    private bool _disposed;

    /// <summary>Creates a Java planning backend targeting an explicit <paramref name="jarPath"/>.</summary>
    public JavaRoutePlanBackend(string jarPath, string? javaExecutable = null, bool strict = true)
    {
        if (string.IsNullOrWhiteSpace(jarPath))
            throw new ArgumentException("JAR path must be provided.", nameof(jarPath));
        _jarPath = Path.GetFullPath(jarPath);
        _javaExecutable = string.IsNullOrWhiteSpace(javaExecutable) ? ResolveJavaExecutable(_jarPath) : javaExecutable;
        _strict = strict;
    }

    /// <summary>Attempts to locate <c>converio-planner.jar</c> and create a backend; returns null if unavailable in non-strict mode.</summary>
    public static JavaRoutePlanBackend? TryCreateDefault(bool strict = false)
    {
        var jar = FindPlannerJar();
        if (jar is null)
        {
            if (strict)
                throw new FileNotFoundException(
                    "CONVERIO_JAVA_PLANNER=strict was set, but converio-planner.jar could not be found. " +
                    "Build it with: mvn -f java/converio-planner/pom.xml package");
            return null;
        }
        return new JavaRoutePlanBackend(jar, ResolveJavaExecutable(jar), strict);
    }

    /// <summary>Locates the shaded <c>converio-planner.jar</c> via env var, app directory, or repo layout.</summary>
    public static string? FindPlannerJar()
    {
        var explicitPath = Environment.GetEnvironmentVariable("CONVERIO_JAVA_PLANNER_JAR");
        if (!string.IsNullOrWhiteSpace(explicitPath) && File.Exists(explicitPath))
            return Path.GetFullPath(explicitPath);

        foreach (var start in new[] { AppContext.BaseDirectory, Environment.CurrentDirectory })
        {
            var dir = new DirectoryInfo(start);
            for (var depth = 0; depth < 8 && dir is not null; depth++, dir = dir.Parent)
            {
                var packaged = Path.Combine(dir.FullName, "engines", "java", "converio-planner.jar");
                if (File.Exists(packaged))
                    return packaged;

                var direct = Path.Combine(dir.FullName, "converio-planner.jar");
                if (File.Exists(direct))
                    return direct;

                var repoTarget = Path.Combine(dir.FullName, "java", "converio-planner", "target", "converio-planner.jar");
                if (File.Exists(repoTarget))
                    return repoTarget;
            }
        }
        return null;
    }

    /// <summary>Verifies the Java worker is alive and speaks protocol version 1.</summary>
    public (int ProtocolVersion, string JavaVersion) Ping()
    {
        lock (_lock)
        {
            EnsureStartedLocked();
            using var doc = SendLocked(new { op = "ping" });
            var root = doc.RootElement;
            if (!root.GetProperty("ok").GetBoolean())
                throw new InvalidOperationException("Java planner ping failed: " + root.GetRawText());
            return (root.GetProperty("protocolVersion").GetInt32(), root.GetProperty("javaVersion").GetString() ?? "unknown");
        }
    }

    /// <inheritdoc />
    public RoutePlanResult? Plan(RouteGraphSnapshot graph, RoutePlanQuery query)
    {
        lock (_lock)
        {
            try
            {
                EnsureStartedLocked();
                EnsureGraphLoadedLocked(graph);
                using var doc = SendLocked(new
                {
                    op = "plan",
                    graphId = graph.GraphId,
                    from = query.From,
                    to = query.To,
                    frames = query.Frames,
                    shaping = query.Shaping,
                    motionPhoto = query.MotionPhoto,
                    livePhoto = query.LivePhoto,
                    ocr = query.Ocr,
                    caption = query.Caption,
                    translate = query.Translate,
                    metadata = query.Metadata,
                    upscale = query.Upscale,
                    ocrThrough = query.OcrThrough,
                });
                return ParseRouteResponse(doc.RootElement);
            }
            catch (Exception) when (!_strict)
            {
                ResetProcessLocked();
                throw new RoutePlanBackendUnavailableException("Java planner unavailable; caller should fall back.");
            }
        }
    }

    /// <inheritdoc />
    public RoutePlanResult? PlanThrough(RouteGraphSnapshot graph, RoutePlanThroughQuery query)
    {
        lock (_lock)
        {
            try
            {
                EnsureStartedLocked();
                EnsureGraphLoadedLocked(graph);
                using var doc = SendLocked(new
                {
                    op = "planThrough",
                    graphId = graph.GraphId,
                    from = query.From,
                    through = query.Through,
                    to = query.To,
                    frames = query.Frames,
                    shaping = query.Shaping,
                    motionPhoto = query.MotionPhoto,
                    livePhoto = query.LivePhoto,
                    ocr = query.Ocr,
                    caption = query.Caption,
                    translate = query.Translate,
                    upscale = query.Upscale,
                    reprocess = query.Reprocess,
                });
                return ParseRouteResponse(doc.RootElement);
            }
            catch (Exception) when (!_strict)
            {
                ResetProcessLocked();
                throw new RoutePlanBackendUnavailableException("Java planner unavailable; caller should fall back.");
            }
        }
    }

    /// <inheritdoc />
    public void Dispose()
    {
        lock (_lock)
        {
            if (_disposed)
                return;
            _disposed = true;
            try
            {
                if (_stdin is not null && _process is { HasExited: false })
                {
                    _stdin.WriteLine("{\"op\":\"shutdown\"}");
                    _stdin.Flush();
                    _process.WaitForExit(1000);
                }
            }
            catch
            {
                // Best-effort graceful shutdown.
            }
            ResetProcessLocked();
        }
    }

    private void EnsureStartedLocked()
    {
        ObjectDisposedException.ThrowIf(_disposed, this);
        if (_process is { HasExited: false } && _stdin is not null && _stdout is not null)
            return;

        ResetProcessLocked();
        if (!File.Exists(_jarPath))
            throw new FileNotFoundException($"Java planner JAR not found: {_jarPath}", _jarPath);

        var psi = new ProcessStartInfo(_javaExecutable)
        {
            RedirectStandardInput = true,
            RedirectStandardOutput = true,
            RedirectStandardError = true,
            UseShellExecute = false,
            CreateNoWindow = true,
            StandardInputEncoding = new UTF8Encoding(false),
            StandardOutputEncoding = new UTF8Encoding(false),
        };
        psi.ArgumentList.Add("-Xms16m");
        psi.ArgumentList.Add("-Xmx128m");
        psi.ArgumentList.Add("-jar");
        psi.ArgumentList.Add(_jarPath);
        psi.ArgumentList.Add("--stdio");

        _process = Process.Start(psi) ?? throw new InvalidOperationException("Failed to start Java planner process.");
        _stdin = _process.StandardInput;
        _stdout = _process.StandardOutput;
        _loadedGraphs.Clear();
    }

    private void EnsureGraphLoadedLocked(RouteGraphSnapshot graph)
    {
        if (_loadedGraphs.Contains(graph.GraphId))
            return;

        using var doc = SendLocked(new
        {
            op = "loadGraph",
            graphId = graph.GraphId,
            imageFormats = graph.ImageFormats,
            edges = graph.Edges,
        });
        if (!doc.RootElement.GetProperty("ok").GetBoolean())
            throw new InvalidOperationException("Java planner loadGraph failed: " + doc.RootElement.GetRawText());
        _loadedGraphs.Add(graph.GraphId);
    }

    private JsonDocument SendLocked(object payload)
    {
        var json = JsonSerializer.Serialize(payload, JsonOptions);
        _stdin!.WriteLine(json);
        _stdin.Flush();
        var line = _stdout!.ReadLine();
        if (line is null)
        {
            var err = _process?.StandardError.ReadToEnd();
            ResetProcessLocked();
            throw new IOException($"Java planner exited unexpectedly. stderr: {err}");
        }
        return JsonDocument.Parse(line);
    }

    private static RoutePlanResult? ParseRouteResponse(JsonElement root)
    {
        if (!root.GetProperty("ok").GetBoolean())
            throw new InvalidOperationException("Java planner error: " + root.GetRawText());
        if (!root.GetProperty("found").GetBoolean())
            return null;
        return root.GetProperty("route").Deserialize<RoutePlanResult>(JsonOptions);
    }

    private void ResetProcessLocked()
    {
        _loadedGraphs.Clear();
        try { _stdin?.Dispose(); } catch { }
        try { _stdout?.Dispose(); } catch { }
        if (_process is not null)
        {
            try
            {
                if (!_process.HasExited)
                    _process.Kill(entireProcessTree: true);
            }
            catch { }
            try { _process.Dispose(); } catch { }
        }
        _stdin = null;
        _stdout = null;
        _process = null;
    }

    private static string ResolveJavaExecutable(string? jarPath = null)
    {
        var binaryName = OperatingSystem.IsWindows() ? "java.exe" : "java";

        if (!string.IsNullOrWhiteSpace(jarPath) && Path.GetDirectoryName(jarPath) is { } jarDir)
        {
            var bundledBesideJar = Path.Combine(jarDir, "runtime", "bin", binaryName);
            if (File.Exists(bundledBesideJar))
                return bundledBesideJar;
        }

        var bundledInApp = Path.Combine(AppContext.BaseDirectory, "engines", "java", "runtime", "bin", binaryName);
        if (File.Exists(bundledInApp))
            return bundledInApp;

        var bundledInMacResources = Path.GetFullPath(Path.Combine(AppContext.BaseDirectory, "..", "Resources", "java-runtime", "bin", binaryName));
        if (File.Exists(bundledInMacResources))
            return bundledInMacResources;

        var javaHome = Environment.GetEnvironmentVariable("JAVA_HOME");
        if (!string.IsNullOrWhiteSpace(javaHome))
        {
            var exe = Path.Combine(javaHome, "bin", binaryName);
            if (File.Exists(exe))
                return exe;
        }
        return binaryName;
    }
}

/// <summary>Signaled by a non-strict external backend so <see cref="RoutePlanner"/> can fall back in-process.</summary>
public sealed class RoutePlanBackendUnavailableException(string message) : Exception(message);
