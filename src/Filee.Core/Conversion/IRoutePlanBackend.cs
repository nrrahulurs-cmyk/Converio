// Language-agnostic route planning seam for Converio's C#/.NET 10 + Java 21 hybrid architecture.
// Kept free of System.Net.* references so CleanNoNetworkTests stays green.

namespace Filee.Core.Conversion;

/// <summary>Serializable edge specification passed across the route planning backend seam.</summary>
public sealed record RouteEdgeSpec(
    int ConverterIndex,
    string ConverterId,
    string From,
    string To,
    int Cost,
    bool ImageSourcesOnly = false,
    bool NotForImageSources = false,
    bool DirectOnly = false,
    bool FrameSequence = false,
    bool Unshaped = false,
    bool MotionPhoto = false,
    bool LivePhoto = false,
    bool Ocr = false,
    bool Caption = false,
    bool Translate = false,
    bool Metadata = false,
    bool Upscale = false,
    IReadOnlyList<string>? Sources = null);

/// <summary>Immutable snapshot of the converter edge graph and image format set.</summary>
public sealed record RouteGraphSnapshot(
    string GraphId,
    IReadOnlyList<string> ImageFormats,
    IReadOnlyList<RouteEdgeSpec> Edges);

/// <summary>Parameters for a single conversion route planning request.</summary>
public sealed record RoutePlanQuery(
    string From,
    string To,
    bool Frames = false,
    bool Shaping = false,
    bool MotionPhoto = false,
    bool LivePhoto = false,
    bool Ocr = false,
    bool Caption = false,
    bool Translate = false,
    bool Metadata = false,
    bool Upscale = false,
    string? OcrThrough = null);

/// <summary>Parameters for an envelope route planning request (<see cref="RoutePlanner.PlanThrough"/>).</summary>
public sealed record RoutePlanThroughQuery(
    string From,
    string Through,
    string To,
    bool Frames = false,
    bool Shaping = false,
    bool MotionPhoto = false,
    bool LivePhoto = false,
    bool Ocr = false,
    bool Caption = false,
    bool Translate = false,
    bool Upscale = false,
    bool Reprocess = false);

/// <summary>One planned hop returned by a <see cref="IRoutePlanBackend"/>.</summary>
public sealed record RoutePlanStepResult(
    int ConverterIndex,
    string ConverterId,
    string From,
    string To,
    bool FrameSequence = false,
    bool Unshaped = false,
    bool MotionPhoto = false,
    bool LivePhoto = false,
    bool Caption = false,
    bool Translate = false,
    bool Metadata = false,
    bool Upscale = false);

/// <summary>A planned route returned by a <see cref="IRoutePlanBackend"/>.</summary>
public sealed record RoutePlanResult(IReadOnlyList<RoutePlanStepResult> Steps, int Cost);

/// <summary>
/// Pluggable backend for <see cref="RoutePlanner"/>. Implementations may execute in-process (C#) or delegate to
/// Converio's external Java 21 LTS planning worker (<see cref="JavaRoutePlanBackend"/>).
/// </summary>
public interface IRoutePlanBackend
{
    /// <summary>Computes the optimal route for <paramref name="query"/> over <paramref name="graph"/>, or null.</summary>
    RoutePlanResult? Plan(RouteGraphSnapshot graph, RoutePlanQuery query);

    /// <summary>Computes an envelope route for <paramref name="query"/> over <paramref name="graph"/>, or null.</summary>
    RoutePlanResult? PlanThrough(RouteGraphSnapshot graph, RoutePlanThroughQuery query);
}

/// <summary>
/// Process-wide configuration hook for selecting an external route planning backend (such as
/// <see cref="JavaRoutePlanBackend"/> when <c>CONVERIO_JAVA_PLANNER=1</c> or <c>strict</c> is set).
/// </summary>
public static class RoutePlannerBackendRegistry
{
    private static readonly Lock Sync = new();
    private static IRoutePlanBackend? _explicit;
    private static JavaRoutePlanBackend? _envBackend;
    private static string? _envCheckedValue;
    private static bool _exitHookRegistered;

    /// <summary>
    /// Optional explicit backend override (for tests or hosts). When null, resolves from
    /// <c>CONVERIO_JAVA_PLANNER</c> (<c>1</c>/<c>true</c> for resilient mode, <c>strict</c> for fail-fast mode).
    /// </summary>
    public static IRoutePlanBackend? Default
    {
        get
        {
            if (_explicit is not null)
                return _explicit;

            var flag = Environment.GetEnvironmentVariable("CONVERIO_JAVA_PLANNER");
            if (string.IsNullOrWhiteSpace(flag) || flag is "0" or "false" or "off")
                return null;

            lock (Sync)
            {
                if (_envBackend is not null && string.Equals(_envCheckedValue, flag, StringComparison.OrdinalIgnoreCase))
                    return _envBackend;

                var strict = string.Equals(flag, "strict", StringComparison.OrdinalIgnoreCase);
                _envCheckedValue = flag;
                _envBackend?.Dispose();
                _envBackend = JavaRoutePlanBackend.TryCreateDefault(strict);
                if (_envBackend is not null && !_exitHookRegistered)
                {
                    _exitHookRegistered = true;
                    AppDomain.CurrentDomain.ProcessExit += (_, _) => DisposeEnvironmentBackend();
                }
                return _envBackend;
            }
        }
        set
        {
            lock (Sync)
            {
                _explicit = value;
            }
        }
    }

    /// <summary>Gracefully stops any environment-managed Java planning worker.</summary>
    public static void DisposeEnvironmentBackend()
    {
        lock (Sync)
        {
            _envBackend?.Dispose();
            _envBackend = null;
            _envCheckedValue = null;
        }
    }
}
