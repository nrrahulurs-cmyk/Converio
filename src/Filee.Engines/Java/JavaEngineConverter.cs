// Zero-network NDJSON stdio adapter bridging Filee.Engines to Converio's Java 21 conversion engine
// (java/converio-engine/target/converio-engine.jar). Activated via CONVERIO_JAVA_ENGINE=1|strict;
// existing C# engines remain preserved for all unsupported formats and default builds.

using System.Diagnostics;
using System.Text;
using System.Text.Json;
using System.Text.Json.Serialization;
using Filee.Core.Conversion;
using Microsoft.Extensions.Logging;

namespace Filee.Engines.Java;

/// <summary>
/// Modular Java 21 LTS conversion engine adapter supporting common raster images
/// (<c>png</c>, <c>jpg</c>, <c>bmp</c>, <c>gif</c>, <c>tiff</c>, plus <c>webp</c> read) via ImageIO + TwelveMonkeys,
/// and structured data (<c>json</c>, <c>yaml</c>, <c>xml</c>, <c>csv</c>) via Jackson over versioned NDJSON protocol v1.
/// </summary>
public sealed class JavaEngineConverter : IConverter, IDisposable
{
    public const int ProtocolVersion = 1;
    private const int PreferredEdgeCost = 8;

    private static readonly JsonSerializerOptions JsonOptions = new()
    {
        PropertyNamingPolicy = JsonNamingPolicy.CamelCase,
        PropertyNameCaseInsensitive = true,
        DefaultIgnoreCondition = JsonIgnoreCondition.WhenWritingNull,
    };

    private static readonly string[] ImageReadFormats = ["png", "jpg", "bmp", "gif", "tiff", "webp"];
    private static readonly string[] ImageWriteFormats = ["png", "jpg", "bmp", "gif", "tiff"];
    private static readonly string[] DataFormats = ["json", "yaml", "xml", "csv"];

    private static readonly IReadOnlyList<ConversionEdge> SupportedEdges = BuildEdges();

    private readonly ILogger<JavaEngineConverter>? _log;
    private readonly string? _explicitJarPath;
    private readonly bool _forceEnabled;
    private readonly Lock _lock = new();
    private Process? _process;
    private StreamWriter? _stdin;
    private StreamReader? _stdout;
    private bool _exitHookRegistered;
    private bool _disposed;

    public JavaEngineConverter(ILogger<JavaEngineConverter>? log = null, string? jarPath = null, bool forceEnabled = false)
    {
        _log = log;
        _explicitJarPath = jarPath;
        _forceEnabled = forceEnabled;
    }

    public string Id => "converio-java";
    public string DisplayName => "Converio Java 21 Engine (ImageIO + Jackson)";
    public int MaxParallelism => 2;
    public IReadOnlyList<ConversionEdge> Edges => SupportedEdges;

    /// <summary>Locates the shaded <c>converio-engine.jar</c> via env var, app folder, or repo layout.</summary>
    public static string? FindEngineJar()
    {
        var explicitPath = Environment.GetEnvironmentVariable("CONVERIO_JAVA_ENGINE_JAR");
        if (!string.IsNullOrWhiteSpace(explicitPath) && File.Exists(explicitPath))
            return Path.GetFullPath(explicitPath);

        foreach (var start in new[] { AppContext.BaseDirectory, Environment.CurrentDirectory })
        {
            var dir = new DirectoryInfo(start);
            for (var depth = 0; depth < 8 && dir is not null; depth++, dir = dir.Parent)
            {
                var direct = Path.Combine(dir.FullName, "converio-engine.jar");
                if (File.Exists(direct))
                    return direct;

                var repoTarget = Path.Combine(dir.FullName, "java", "converio-engine", "target", "converio-engine.jar");
                if (File.Exists(repoTarget))
                    return repoTarget;
            }
        }
        return null;
    }

    public EngineStatus GetStatus()
    {
        if (!IsEnabledByConfig())
            return EngineStatus.Unavailable("engine.reason.not_installed");

        var jar = ResolveJarPath();
        if (jar is null || !File.Exists(jar))
            return EngineStatus.Unavailable("engine.reason.not_installed", "converio-engine.jar not found");

        return EngineStatus.Available(jar, "Java 21 Engine 1.0.0");
    }

    public Task<IReadOnlyList<string>> ConvertAsync(ConversionStep step, IProgress<double>? progress, CancellationToken cancellationToken) =>
        Task.Run<IReadOnlyList<string>>(() =>
        {
            cancellationToken.ThrowIfCancellationRequested();
            var outputPath = step.Output.Allocate(step.To);
            if (outputPath is null)
                return [];

            progress?.Report(0.15);
            var options = BuildOptions(step);

            lock (_lock)
            {
                EnsureStartedLocked();
                using var doc = SendLocked(new
                {
                    protocolVersion = ProtocolVersion,
                    op = "convert",
                    inputPath = Path.GetFullPath(step.InputPath),
                    outputPath = Path.GetFullPath(outputPath),
                    from = step.From,
                    to = step.To,
                    options,
                });

                var root = doc.RootElement;
                if (!root.GetProperty("ok").GetBoolean())
                {
                    var code = root.TryGetProperty("errorCode", out var c) ? c.GetString() : "CONVERSION_FAILED";
                    var message = root.TryGetProperty("error", out var m) ? m.GetString() : "Unknown Java engine error";
                    throw new IOException($"Converio Java engine failed ({code}): {message}");
                }
            }

            progress?.Report(1.0);
            _log?.LogInformation("Java 21 engine converted {From} -> {To}: {Output}", step.From, step.To, outputPath);
            return [outputPath];
        }, cancellationToken);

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
                    _stdin.WriteLine("{\"protocolVersion\":1,\"op\":\"shutdown\"}");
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

    private bool IsEnabledByConfig()
    {
        if (_forceEnabled)
            return true;
        var flag = Environment.GetEnvironmentVariable("CONVERIO_JAVA_ENGINE");
        return !string.IsNullOrWhiteSpace(flag) && flag is not ("0" or "false" or "off");
    }

    private string? ResolveJarPath() =>
        !string.IsNullOrWhiteSpace(_explicitJarPath) ? Path.GetFullPath(_explicitJarPath) : FindEngineJar();

    private void EnsureStartedLocked()
    {
        ObjectDisposedException.ThrowIf(_disposed, this);
        if (_process is { HasExited: false } && _stdin is not null && _stdout is not null)
            return;

        ResetProcessLocked();
        var jar = ResolveJarPath() ?? throw new FileNotFoundException("converio-engine.jar could not be located.");
        if (!File.Exists(jar))
            throw new FileNotFoundException($"Java engine JAR not found: {jar}", jar);

        var psi = new ProcessStartInfo(ResolveJavaExecutable())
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
        psi.ArgumentList.Add("-Xmx256m");
        psi.ArgumentList.Add("-Djava.awt.headless=true");
        psi.ArgumentList.Add("-jar");
        psi.ArgumentList.Add(jar);
        psi.ArgumentList.Add("--stdio");

        _process = Process.Start(psi) ?? throw new InvalidOperationException("Failed to start Converio Java engine process.");
        _stdin = _process.StandardInput;
        _stdout = _process.StandardOutput;
        if (!_exitHookRegistered)
        {
            _exitHookRegistered = true;
            AppDomain.CurrentDomain.ProcessExit += (_, _) => Dispose();
        }
    }

    private JsonDocument SendLocked(object payload)
    {
        _stdin!.WriteLine(JsonSerializer.Serialize(payload, JsonOptions));
        _stdin.Flush();
        var line = _stdout!.ReadLine();
        if (line is null)
        {
            var err = _process?.StandardError.ReadToEnd();
            ResetProcessLocked();
            throw new IOException($"Converio Java engine exited unexpectedly. stderr: {err}");
        }
        return JsonDocument.Parse(line);
    }

    private void ResetProcessLocked()
    {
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

    private static Dictionary<string, object> BuildOptions(ConversionStep step)
    {
        var opts = new Dictionary<string, object>();
        if (Array.IndexOf(DataFormats, step.To.ToLowerInvariant()) >= 0)
        {
            opts["pretty"] = true;
            return opts;
        }

        var img = step.Preset.Image;
        if (img.Quality is >= 1 and <= 100)
            opts["quality"] = img.Quality;
        if (img.CustomSize is { Width: > 0, Height: > 0 } custom)
        {
            opts["maxWidth"] = custom.Width;
            opts["maxHeight"] = custom.Height;
        }
        else if (img.Resize == Filee.Core.Presets.ResizeMode.Width && img.Width > 0)
        {
            opts["maxWidth"] = img.Width;
        }
        if (img.Grayscale)
            opts["grayscale"] = true;
        return opts;
    }

    private static IReadOnlyList<ConversionEdge> BuildEdges()
    {
        var edges = new List<ConversionEdge>();
        foreach (var from in ImageReadFormats)
        {
            foreach (var to in ImageWriteFormats)
                edges.Add(new ConversionEdge(from, to, Cost: PreferredEdgeCost));
        }
        foreach (var from in DataFormats)
        {
            foreach (var to in DataFormats)
                edges.Add(new ConversionEdge(from, to, Cost: PreferredEdgeCost));
        }
        return edges;
    }

    private static string ResolveJavaExecutable()
    {
        var javaHome = Environment.GetEnvironmentVariable("JAVA_HOME");
        if (!string.IsNullOrWhiteSpace(javaHome))
        {
            var exe = Path.Combine(javaHome, "bin", OperatingSystem.IsWindows() ? "java.exe" : "java");
            if (File.Exists(exe))
                return exe;
        }
        return "java";
    }
}
