// Production zero-network NDJSON stdio integration bridging Converio's IConverter and IImageTransformer
// contracts to the modular Java 21 LTS conversion engine (converio-engine.jar).
//
// Features:
// - Enabled by default whenever Java 21+ and converio-engine.jar are present (opt-out via CONVERIO_JAVA_ENGINE=0).
// - Secure local subprocess execution (UseShellExecute=false, ArgumentList, validated paths, zero System.Net.*).
// - True asynchronous execution backed by a bounded warm JVM worker pool matching MaxParallelism.
// - Live monotonic progress streaming from Java directly to IProgress<double> (drives Radial Menu progress ring).
// - Cooperative + hard process-tree cancellation, configurable per-conversion timeouts, and structured errors.
// - Routes genuine Java-supported image & JSON/YAML/XML/CSV conversions through Java 21 while transparently
//   preserving existing C# engines for unsupported formats and ImageMagick-only advanced transforms.

using System.Collections.Concurrent;
using System.Diagnostics;
using System.Globalization;
using System.Text;
using System.Text.Json;
using System.Text.Json.Serialization;
using Filee.Core.Conversion;
using Filee.Core.Presets;
using ImageMagick;
using Microsoft.Extensions.Logging;

namespace Filee.Engines.Java;

/// <summary>
/// Structured error raised when Converio's Java 21 conversion engine reports a protocol, timeout,
/// I/O, or conversion error across the versioned NDJSON boundary.
/// </summary>
public sealed class JavaEngineException : IOException
{
    public JavaEngineException(string errorCode, string message, IReadOnlyDictionary<string, string>? details = null, Exception? innerException = null)
        : base($"Converio Java engine failed ({errorCode}): {message}", innerException)
    {
        ErrorCode = errorCode;
        EngineMessage = message;
        Details = details ?? new Dictionary<string, string>();
    }

    public string ErrorCode { get; }
    public string EngineMessage { get; }
    public IReadOnlyDictionary<string, string> Details { get; }
}

/// <summary>
/// Modular Java 21 LTS conversion engine integrated via <see cref="IConverter"/> and <see cref="IImageTransformer"/>.
/// Supports raster images (<c>png</c>, <c>jpg</c>, <c>bmp</c>, <c>gif</c>, <c>tiff</c>, plus <c>webp</c> read)
/// via ImageIO + TwelveMonkeys, and structured data (<c>json</c>, <c>yaml</c>, <c>xml</c>, <c>csv</c>) via Jackson.
/// </summary>
public sealed class JavaEngineConverter : IConverter, IImageTransformer, IDisposable
{
    public const int ProtocolVersion = 1;
    private const int PreferredEdgeCost = 8;
    private const int DefaultMaxParallelism = 2;
    private static readonly TimeSpan DefaultConversionTimeout = TimeSpan.FromSeconds(120);

    private static readonly JsonSerializerOptions JsonOptions = new()
    {
        PropertyNamingPolicy = JsonNamingPolicy.CamelCase,
        PropertyNameCaseInsensitive = true,
        DefaultIgnoreCondition = JsonIgnoreCondition.WhenWritingNull,
    };

    private static readonly string[] ImageReadFormats = ["png", "jpg", "bmp", "gif", "tiff", "webp"];
    private static readonly string[] ImageWriteFormats = ["png", "jpg", "bmp", "gif", "tiff"];
    private static readonly string[] DataFormats = ["json", "yaml", "xml", "csv"];

    private static readonly HashSet<string> ImageReadSet = new(ImageReadFormats, StringComparer.OrdinalIgnoreCase);
    private static readonly HashSet<string> ImageWriteSet = new(ImageWriteFormats, StringComparer.OrdinalIgnoreCase);
    private static readonly IReadOnlyList<ConversionEdge> SupportedEdges = BuildEdges();

    private readonly ILogger<JavaEngineConverter>? _log;
    private readonly IConverter? _imageFallback;
    private readonly string? _explicitJarPath;
    private readonly string? _explicitJavaExecutable;
    private readonly bool _forceEnabled;
    private readonly TimeSpan _timeout;
    private readonly SemaphoreSlim _poolGate;
    private readonly ConcurrentBag<JavaEngineWorker> _idleWorkers = [];
    private readonly Lock _lifecycleLock = new();
    private readonly HashSet<JavaEngineWorker> _allWorkers = [];
    private volatile EngineStatus? _cachedJavaCheck;
    private bool _exitHookRegistered;
    private bool _disposed;

    public JavaEngineConverter(
        ILogger<JavaEngineConverter>? log = null,
        string? jarPath = null,
        bool forceEnabled = false,
        IConverter? imageFallback = null,
        TimeSpan? timeout = null,
        string? javaExecutable = null)
    {
        _log = log;
        _explicitJarPath = jarPath;
        _explicitJavaExecutable = javaExecutable;
        _forceEnabled = forceEnabled;
        _imageFallback = imageFallback;
        _timeout = timeout ?? ResolveConfiguredTimeout();
        _poolGate = new SemaphoreSlim(MaxParallelism, MaxParallelism);
    }

    public string Id => "converio-java";
    public string DisplayName => "Converio Java 21 Engine (ImageIO + Jackson)";
    public int MaxParallelism => DefaultMaxParallelism;
    public IReadOnlyList<ConversionEdge> Edges => SupportedEdges;

    /// <inheritdoc />
    public bool Transforms(string from, string to) =>
        ImageReadSet.Contains(from) && ImageWriteSet.Contains(to);

    /// <summary>Locates the shaded <c>converio-engine.jar</c> via env var, packaged engines dir, app folder, or repo layout.</summary>
    public static string? FindEngineJar()
    {
        var explicitPath = Environment.GetEnvironmentVariable("CONVERIO_JAVA_ENGINE_JAR");
        if (TryValidateJarPath(explicitPath, out var validatedExplicit))
            return validatedExplicit;

        foreach (var start in new[] { AppContext.BaseDirectory, Environment.CurrentDirectory })
        {
            if (string.IsNullOrWhiteSpace(start))
                continue;
            var dir = new DirectoryInfo(start);
            for (var depth = 0; depth < 8 && dir is not null; depth++, dir = dir.Parent)
            {
                var packaged = Path.Combine(dir.FullName, "engines", "java", "converio-engine.jar");
                if (TryValidateJarPath(packaged, out var validPackaged))
                    return validPackaged;

                var direct = Path.Combine(dir.FullName, "converio-engine.jar");
                if (TryValidateJarPath(direct, out var validDirect))
                    return validDirect;

                var repoTarget = Path.Combine(dir.FullName, "java", "converio-engine", "target", "converio-engine.jar");
                if (TryValidateJarPath(repoTarget, out var validRepo))
                    return validRepo;
            }
        }
        return null;
    }

    public EngineStatus GetStatus()
    {
        if (!IsEnabledByConfig())
            return EngineStatus.Unavailable("engine.reason.not_installed", "Disabled via CONVERIO_JAVA_ENGINE");

        var jar = ResolveJarPath();
        if (jar is null)
            return EngineStatus.Unavailable("engine.reason.not_installed", "converio-engine.jar not found");

        if (_cachedJavaCheck is { } cached)
            return cached;

        var javaExe = ResolveJavaExecutable();
        if (!TryProbeJavaVersion(javaExe, out var javaVersion, out var reason))
        {
            var unavailable = EngineStatus.Unavailable("engine.reason.not_installed", reason ?? "Java 21+ runtime unavailable");
            _cachedJavaCheck = unavailable;
            return unavailable;
        }

        var available = EngineStatus.Available(jar, $"Java {javaVersion} · Engine 1.0.0");
        _cachedJavaCheck = available;
        return available;
    }

    public async Task<IReadOnlyList<string>> ConvertAsync(
        ConversionStep step,
        IProgress<double>? progress,
        CancellationToken cancellationToken)
    {
        ObjectDisposedException.ThrowIf(_disposed, this);
        cancellationToken.ThrowIfCancellationRequested();

        // Preserve existing C# ImageMagick behavior for advanced image features (Crop/Hide/Annotate/
        // Backdrop/CleanScan/SizeLimits/MetadataStrip/Animated GIF/Multi-page TIFF) that ImageIO does not model.
        if (ShouldDelegateToImageFallback(step) && _imageFallback is not null)
        {
            _log?.LogDebug("Delegating {From} -> {To} with advanced image options to preserved C# engine ({Fallback}).",
                step.From, step.To, _imageFallback.Id);
            return await _imageFallback.ConvertAsync(step, progress, cancellationToken).ConfigureAwait(false);
        }

        ValidateLocalFilePath(step.InputPath, nameof(step.InputPath), mustExist: true);

        // Respect Filee's existing output allocation & skip/overwrite policy before invoking the JVM.
        var outputPath = step.Output.Allocate(step.To);
        if (outputPath is null)
            return [];

        ValidateLocalFilePath(outputPath, nameof(outputPath), mustExist: false);

        progress?.Report(0.02);
        var options = BuildOptions(step);
        var requestId = Guid.NewGuid().ToString("N");

        await _poolGate.WaitAsync(cancellationToken).ConfigureAwait(false);
        JavaEngineWorker? worker = null;
        var keepWorker = false;
        try
        {
            worker = AcquireOrStartWorker();
            using var timeoutCts = new CancellationTokenSource(_timeout);
            using var linkedCts = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken, timeoutCts.Token);

            var payload = new
            {
                protocolVersion = ProtocolVersion,
                requestId,
                op = "convert",
                streamProgress = true,
                inputPath = Path.GetFullPath(step.InputPath),
                outputPath = Path.GetFullPath(outputPath),
                from = step.From,
                to = step.To,
                options,
            };

            await worker.WriteJsonLineAsync(payload, linkedCts.Token).ConfigureAwait(false);

            double lastReported = 0.02;
            while (true)
            {
                var line = await worker.ReadLineAsync(linkedCts.Token).ConfigureAwait(false);
                if (line is null)
                {
                    var stderr = worker.GetRecentStderr();
                    throw new JavaEngineException(
                        "PROCESS_EXITED",
                        string.IsNullOrWhiteSpace(stderr)
                            ? "Converio Java engine subprocess terminated unexpectedly."
                            : $"Converio Java engine subprocess terminated unexpectedly: {stderr}");
                }

                using var doc = JsonDocument.Parse(line);
                var root = doc.RootElement;
                var type = root.TryGetProperty("type", out var t) ? t.GetString() : null;

                if (string.Equals(type, "progress", StringComparison.Ordinal))
                {
                    if (root.TryGetProperty("progress", out var p) && p.TryGetDouble(out var fraction))
                    {
                        var clamped = Math.Clamp(fraction, 0.0, 0.99);
                        if (clamped > lastReported)
                        {
                            lastReported = clamped;
                            progress?.Report(clamped);
                        }
                    }
                    continue;
                }

                // Final result frame (either streaming "type":"result" or legacy single-frame response).
                if (root.TryGetProperty("ok", out var okProp) && okProp.GetBoolean())
                {
                    keepWorker = true;
                    progress?.Report(1.0);
                    _log?.LogInformation("Java 21 engine converted {From} -> {To}: {Output}", step.From, step.To, outputPath);
                    return [outputPath];
                }

                var errorCode = root.TryGetProperty("errorCode", out var codeEl) ? codeEl.GetString() ?? "CONVERSION_FAILED" : "CONVERSION_FAILED";
                var errorMessage = root.TryGetProperty("error", out var msgEl) ? msgEl.GetString() ?? "Unknown Java engine error" : "Unknown Java engine error";
                var details = ParseDetails(root);

                // Worker remains healthy after application-level conversion errors; recycle on protocol errors.
                keepWorker = !errorCode.StartsWith("PROTOCOL_", StringComparison.Ordinal);
                throw MapStructuredError(errorCode, errorMessage, details, cancellationToken);
            }
        }
        catch (OperationCanceledException) when (cancellationToken.IsCancellationRequested)
        {
            keepWorker = false;
            TryAbortWorker(worker, requestId);
            TryDeletePartialOutput(outputPath);
            throw new OperationCanceledException("Converio Java conversion was cancelled.", cancellationToken);
        }
        catch (OperationCanceledException ex)
        {
            keepWorker = false;
            TryAbortWorker(worker, requestId);
            TryDeletePartialOutput(outputPath);
            throw new JavaEngineException(
                "TIMEOUT",
                $"Conversion {step.From} -> {step.To} exceeded timeout of {(int)_timeout.TotalMilliseconds} ms.",
                new Dictionary<string, string>
                {
                    ["from"] = step.From,
                    ["to"] = step.To,
                    ["timeoutMs"] = ((int)_timeout.TotalMilliseconds).ToString(CultureInfo.InvariantCulture),
                },
                ex);
        }
        catch (Exception)
        {
            TryDeletePartialOutput(outputPath);
            throw;
        }
        finally
        {
            if (worker is not null)
            {
                if (keepWorker && !_disposed && worker.IsAlive)
                    _idleWorkers.Add(worker);
                else
                    RetireWorker(worker);
            }
            _poolGate.Release();
        }
    }

    /// <summary>
    /// Returns true when the conversion step targets an image edge with ImageMagick-only features
    /// (annotations, hidden areas, backdrop, frames, scan cleanup, size caps, metadata removal,
    /// non-aspect custom stretch, animated GIF, or multi-page TIFF) that should run in the preserved C# engine.
    /// </summary>
    internal static bool ShouldDelegateToImageFallback(ConversionStep step)
    {
        if (!ImageReadSet.Contains(step.From) || !ImageWriteSet.Contains(step.To))
            return false;

        var img = step.Preset.Image;
        if (img.HidesAreas || img.HasAnnotations || img.AddsBackdrop || img.HasFrame || img.FrameCaption is not null)
            return true;
        if (img.CleanScan != CleanScanMode.Off || img.TrimTransparent || img.RemoveBackground)
            return true;
        if (img.MaxSizeMb > 0 || img.MinSizeMb > 0 || img.MaxCompression || img.KeepSourceQuality || img.ChangesSpeed)
            return true;
        if (img.Dpi is not null || !img.KeepMetadata)
            return true;
        if (img.RasterColours != RasterColours.Off || img.RasterBands != RasterBands.Off || img.MultiPageTiff)
            return true;
        if (img.MinShortEdge is not null || img.ResizeFilter != ResizeFilter.Auto)
            return true;
        if (img.CustomSize is { } cs && (!cs.LockAspect || !cs.ShrinkOnly))
            return true;
        if (IsMultiFrameImage(step.InputPath, step.From))
            return true;

        return false;
    }

    public void Dispose()
    {
        List<JavaEngineWorker> workersToClose;
        lock (_lifecycleLock)
        {
            if (_disposed)
                return;
            _disposed = true;
            workersToClose = [.. _allWorkers];
            _allWorkers.Clear();
        }

        while (_idleWorkers.TryTake(out _)) { }
        foreach (var w in workersToClose)
            w.Dispose();
        _poolGate.Dispose();
    }

    private JavaEngineWorker AcquireOrStartWorker()
    {
        while (_idleWorkers.TryTake(out var idle))
        {
            if (idle.IsAlive)
                return idle;
            RetireWorker(idle);
        }

        var jar = ResolveJarPath()
            ?? throw new JavaEngineException("NOT_INSTALLED", "converio-engine.jar not found. Build it with: mvn -f java/pom.xml package");
        var javaExe = ResolveJavaExecutable();
        var worker = JavaEngineWorker.Start(javaExe, jar);

        lock (_lifecycleLock)
        {
            if (_disposed)
            {
                worker.Dispose();
                throw new ObjectDisposedException(nameof(JavaEngineConverter));
            }
            _allWorkers.Add(worker);
            if (!_exitHookRegistered)
            {
                AppDomain.CurrentDomain.ProcessExit += (_, _) => Dispose();
                _exitHookRegistered = true;
            }
        }
        return worker;
    }

    private void RetireWorker(JavaEngineWorker worker)
    {
        lock (_lifecycleLock)
            _allWorkers.Remove(worker);
        worker.Dispose();
    }

    private static void TryAbortWorker(JavaEngineWorker? worker, string requestId)
    {
        if (worker is null)
            return;
        worker.SendBestEffortCancel(requestId);
        worker.KillImmediately();
    }

    private static void TryDeletePartialOutput(string outputPath)
    {
        try
        {
            if (File.Exists(outputPath))
                File.Delete(outputPath);
        }
        catch
        {
            // Best-effort cleanup of partial output on failure/cancellation.
        }
    }

    private static Exception MapStructuredError(
        string errorCode,
        string message,
        IReadOnlyDictionary<string, string> details,
        CancellationToken ct) =>
        errorCode switch
        {
            "CANCELLED" => new OperationCanceledException(message, ct),
            "INVALID_INPUT" => new InvalidDataException($"Converio Java engine rejected input ({errorCode}): {message}"),
            _ => new JavaEngineException(errorCode, message, details),
        };

    private static IReadOnlyDictionary<string, string> ParseDetails(JsonElement root)
    {
        var map = new Dictionary<string, string>(StringComparer.Ordinal);
        if (!root.TryGetProperty("details", out var detailsEl) || detailsEl.ValueKind != JsonValueKind.Object)
            return map;
        foreach (var prop in detailsEl.EnumerateObject())
            map[prop.Name] = prop.Value.ToString();
        return map;
    }

    private bool IsEnabledByConfig()
    {
        if (_forceEnabled)
            return true;
        var mode = Environment.GetEnvironmentVariable("CONVERIO_JAVA_ENGINE");
        if (string.IsNullOrWhiteSpace(mode))
            return true; // Enabled by default whenever Java 21 + converio-engine.jar are available.
        return !mode.Equals("0", StringComparison.OrdinalIgnoreCase)
            && !mode.Equals("false", StringComparison.OrdinalIgnoreCase)
            && !mode.Equals("off", StringComparison.OrdinalIgnoreCase);
    }

    private string? ResolveJarPath() =>
        TryValidateJarPath(_explicitJarPath, out var explicitValid) ? explicitValid : FindEngineJar();

    private string ResolveJavaExecutable()
    {
        if (!string.IsNullOrWhiteSpace(_explicitJavaExecutable))
            return _explicitJavaExecutable;

        var binaryName = OperatingSystem.IsWindows() ? "java.exe" : "java";

        // 1. Prefer the custom jlink Java 21 runtime packaged alongside converio-engine.jar.
        if (ResolveJarPath() is { } jar && Path.GetDirectoryName(jar) is { } jarDir)
        {
            var bundledBesideJar = Path.Combine(jarDir, "runtime", "bin", binaryName);
            if (File.Exists(bundledBesideJar))
                return bundledBesideJar;
        }

        // 2. Check the packaged app engines/java/runtime and macOS Contents/Resources/java-runtime directories.
        var bundledInApp = Path.Combine(AppContext.BaseDirectory, "engines", "java", "runtime", "bin", binaryName);
        if (File.Exists(bundledInApp))
            return bundledInApp;

        var bundledInMacResources = Path.GetFullPath(Path.Combine(AppContext.BaseDirectory, "..", "Resources", "java-runtime", "bin", binaryName));
        if (File.Exists(bundledInMacResources))
            return bundledInMacResources;

        // 3. Fall back to JAVA_HOME or system PATH.
        var javaHome = Environment.GetEnvironmentVariable("JAVA_HOME");
        if (!string.IsNullOrWhiteSpace(javaHome))
        {
            var exe = Path.Combine(javaHome, "bin", binaryName);
            if (File.Exists(exe))
                return exe;
        }
        return binaryName;
    }

    private static TimeSpan ResolveConfiguredTimeout()
    {
        var raw = Environment.GetEnvironmentVariable("CONVERIO_JAVA_ENGINE_TIMEOUT_MS");
        if (int.TryParse(raw, NumberStyles.Integer, CultureInfo.InvariantCulture, out var ms) && ms >= 500)
            return TimeSpan.FromMilliseconds(ms);
        return DefaultConversionTimeout;
    }

    private static bool TryValidateJarPath(string? candidate, out string fullPath)
    {
        fullPath = "";
        if (string.IsNullOrWhiteSpace(candidate) || candidate.IndexOf('\0') >= 0)
            return false;
        try
        {
            var resolved = Path.GetFullPath(candidate);
            if (!resolved.EndsWith(".jar", StringComparison.OrdinalIgnoreCase))
                return false;
            if (!File.Exists(resolved))
                return false;
            fullPath = resolved;
            return true;
        }
        catch
        {
            return false;
        }
    }

    private static void ValidateLocalFilePath(string path, string paramName, bool mustExist)
    {
        if (string.IsNullOrWhiteSpace(path) || path.IndexOf('\0') >= 0)
            throw new ArgumentException("Invalid local file path.", paramName);
        if (mustExist && !File.Exists(path))
            throw new FileNotFoundException($"Input file not found: {path}", path);
    }

    private static bool TryProbeJavaVersion(string javaExe, out string version, out string? error)
    {
        version = "";
        error = null;
        try
        {
            var psi = new ProcessStartInfo
            {
                FileName = javaExe,
                UseShellExecute = false,
                CreateNoWindow = true,
                RedirectStandardOutput = true,
                RedirectStandardError = true,
            };
            psi.ArgumentList.Add("-version");

            using var proc = Process.Start(psi);
            if (proc is null)
            {
                error = "Failed to start Java runtime.";
                return false;
            }
            var stderr = proc.StandardError.ReadToEnd();
            if (!proc.WaitForExit(5000))
            {
                try { proc.Kill(entireProcessTree: true); } catch { }
                error = "Java version check timed out.";
                return false;
            }
            if (proc.ExitCode != 0)
            {
                error = $"Java exited with code {proc.ExitCode}.";
                return false;
            }

            // Extract quoted version token e.g. 21.0.12.1
            var firstQuote = stderr.IndexOf('"');
            var secondQuote = firstQuote >= 0 ? stderr.IndexOf('"', firstQuote + 1) : -1;
            version = (firstQuote >= 0 && secondQuote > firstQuote)
                ? stderr[(firstQuote + 1)..secondQuote]
                : "21+";
            return true;
        }
        catch (Exception ex)
        {
            error = ex.Message;
            return false;
        }
    }

    private static bool IsMultiFrameImage(string inputPath, string from)
    {
        if (from is not ("gif" or "tiff"))
            return false;
        try
        {
            using var collection = new MagickImageCollection();
            collection.Ping(inputPath);
            return collection.Count > 1;
        }
        catch
        {
            return false;
        }
    }

    private static Dictionary<string, object> BuildOptions(ConversionStep step)
    {
        var opts = new Dictionary<string, object>();
        if (ImageWriteSet.Contains(step.To))
        {
            var img = step.Preset.Image;
            if (img.Quality is >= 1 and <= 100)
                opts["quality"] = img.Quality;
            if (img.Grayscale)
                opts["grayscale"] = true;
            if (TryParseHexRgb(img.Background, out var rgb))
                opts["backgroundRgb"] = rgb;
            if (string.Equals(step.To, "tiff", StringComparison.OrdinalIgnoreCase))
            {
                opts["tiffCompression"] = img.TiffCompression switch
                {
                    TiffCompression.None => "none",
                    TiffCompression.Zip => "zip",
                    _ => "lzw",
                };
            }

            var rot = img.Rotation switch
            {
                ImageRotation.Right90 => 90,
                ImageRotation.Rotate180 => 180,
                ImageRotation.Left90 => 270,
                _ => 0,
            };
            if (rot != 0)
                opts["rotationDegrees"] = rot;
            if (img.Flip == ImageFlip.Horizontal)
                opts["flipHorizontal"] = true;
            else if (img.Flip == ImageFlip.Vertical)
                opts["flipVertical"] = true;

            if (img.CustomSize is { Width: > 0, Height: > 0 } custom)
            {
                opts["maxWidth"] = custom.Width;
                opts["maxHeight"] = custom.Height;
            }
            else if (img.Resize == ResizeMode.Percent && img.ResizePercent is > 0 and <= 400 && img.ResizePercent != 100)
            {
                opts["resizePercent"] = img.ResizePercent;
            }
            else if (img.Resize == ResizeMode.LongEdge && img.LongEdge > 0)
            {
                opts["longEdge"] = img.LongEdge;
            }
            else if (img.Resize == ResizeMode.Width && img.Width > 0)
            {
                opts["maxWidth"] = img.Width;
            }
        }
        else
        {
            opts["pretty"] = true;
        }
        return opts;
    }

    private static bool TryParseHexRgb(string? hex, out int rgb)
    {
        rgb = 0xFFFFFF;
        if (string.IsNullOrWhiteSpace(hex))
            return false;
        var span = hex.AsSpan().Trim();
        if (span.StartsWith('#'))
            span = span[1..];
        if (span.Length == 6 && int.TryParse(span, NumberStyles.HexNumber, CultureInfo.InvariantCulture, out var parsed))
        {
            rgb = parsed & 0xFFFFFF;
            return true;
        }
        return false;
    }

    private static IReadOnlyList<ConversionEdge> BuildEdges()
    {
        var edges = new List<ConversionEdge>();
        foreach (var from in ImageReadFormats)
            foreach (var to in ImageWriteFormats)
                edges.Add(new ConversionEdge(
                    from,
                    to,
                    Cost: to == "gif" && from != "gif" ? PreferredEdgeCost + 2 : PreferredEdgeCost));

        foreach (var from in DataFormats)
            foreach (var to in DataFormats)
                if (!string.Equals(from, to, StringComparison.Ordinal))
                    edges.Add(new ConversionEdge(from, to, Cost: PreferredEdgeCost));

        return edges;
    }

    /// <summary>
    /// Encapsulates one isolated local JVM subprocess communicating strictly over UTF-8 NDJSON stdin/stdout.
    /// </summary>
    private sealed class JavaEngineWorker : IDisposable
    {
        private const int MaxStderrLines = 32;
        private readonly Process _process;
        private readonly StreamWriter _stdin;
        private readonly StreamReader _stdout;
        private readonly ConcurrentQueue<string> _stderrTail = new();
        private int _disposed;

        private JavaEngineWorker(Process process, StreamWriter stdin, StreamReader stdout)
        {
            _process = process;
            _stdin = stdin;
            _stdout = stdout;
            _ = Task.Run(DrainStderrAsync);
        }

        public bool IsAlive => Volatile.Read(ref _disposed) == 0 && !_process.HasExited;

        public static JavaEngineWorker Start(string javaExe, string jarPath)
        {
            var psi = new ProcessStartInfo
            {
                FileName = javaExe,
                WorkingDirectory = Path.GetDirectoryName(jarPath) ?? AppContext.BaseDirectory,
                UseShellExecute = false,
                CreateNoWindow = true,
                RedirectStandardInput = true,
                RedirectStandardOutput = true,
                RedirectStandardError = true,
                StandardInputEncoding = new UTF8Encoding(encoderShouldEmitUTF8Identifier: false),
                StandardOutputEncoding = Encoding.UTF8,
                StandardErrorEncoding = Encoding.UTF8,
            };
            psi.ArgumentList.Add("-Djava.awt.headless=true");
            psi.ArgumentList.Add("-Dfile.encoding=UTF-8");
            psi.ArgumentList.Add("-Xmx512m");
            psi.ArgumentList.Add("-jar");
            psi.ArgumentList.Add(jarPath);
            psi.ArgumentList.Add("--stdio");

            var process = Process.Start(psi)
                ?? throw new JavaEngineException("START_FAILED", $"Failed to launch Java engine worker ({javaExe}).");
            return new JavaEngineWorker(process, process.StandardInput, process.StandardOutput);
        }

        public async Task WriteJsonLineAsync(object payload, CancellationToken ct)
        {
            var json = JsonSerializer.Serialize(payload, JsonOptions);
            await _stdin.WriteLineAsync(json.AsMemory(), ct).ConfigureAwait(false);
            await _stdin.FlushAsync(ct).ConfigureAwait(false);
        }

        public ValueTask<string?> ReadLineAsync(CancellationToken ct) =>
            _stdout.ReadLineAsync(ct);

        public void SendBestEffortCancel(string requestId)
        {
            try
            {
                if (!_process.HasExited)
                {
                    var json = JsonSerializer.Serialize(new { protocolVersion = ProtocolVersion, op = "cancel", requestId }, JsonOptions);
                    _stdin.WriteLine(json);
                    _stdin.Flush();
                }
            }
            catch
            {
                // Process may already have exited or stdin closed.
            }
        }

        public void KillImmediately()
        {
            try
            {
                if (!_process.HasExited)
                    _process.Kill(entireProcessTree: true);
            }
            catch
            {
                // Ignore race with natural exit.
            }
        }

        public string GetRecentStderr() => string.Join(" | ", _stderrTail);

        private async Task DrainStderrAsync()
        {
            try
            {
                while (await _process.StandardError.ReadLineAsync().ConfigureAwait(false) is { } errLine)
                {
                    if (string.IsNullOrWhiteSpace(errLine))
                        continue;
                    _stderrTail.Enqueue(errLine.Trim());
                    while (_stderrTail.Count > MaxStderrLines)
                        _stderrTail.TryDequeue(out _);
                }
            }
            catch
            {
                // Stream closed on process exit.
            }
        }

        public void Dispose()
        {
            if (Interlocked.Exchange(ref _disposed, 1) != 0)
                return;
            try
            {
                if (!_process.HasExited)
                {
                    _stdin.WriteLine("{\"protocolVersion\":1,\"op\":\"shutdown\"}");
                    _stdin.Flush();
                    _stdin.Close();
                    if (!_process.WaitForExit(1500))
                        _process.Kill(entireProcessTree: true);
                }
            }
            catch
            {
                KillImmediately();
            }
            finally
            {
                _process.Dispose();
            }
        }
    }
}
