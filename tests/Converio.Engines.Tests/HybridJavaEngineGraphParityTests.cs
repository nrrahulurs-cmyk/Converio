// Differential parity verification over Filee's live 49-engine production converter graph.
// Confirms bit-for-bit identical routing between the in-process C# RoutePlanner and Java 21 LTS converio-planner.

using System.Diagnostics;
using Filee.Core.Conversion;
using Filee.Engines;
using Filee.Engines.Infrastructure;

namespace Filee.Engines.Tests;

public sealed class HybridJavaEngineGraphParityTests(ITestOutputHelper output)
{
    private static string RequirePlannerJar()
    {
        var jar = JavaRoutePlanBackend.FindPlannerJar();
        Assert.SkipUnless(jar is not null, "Requires java/converio-planner/target/converio-planner.jar (mvn package).");
        return jar!;
    }

    [Fact]
    public void Live_production_converter_graph_matches_csharp_bit_for_bit_in_java_21()
    {
        using var backend = new JavaRoutePlanBackend(RequirePlannerJar(), strict: true);
        var env = new EngineEnvironment(Path.GetTempPath());
        var converters = EngineRegistry.CreateAll(env);
        var totalEdges = converters.Sum(c => c.Edges.Count);
        Assert.True(converters.Count >= 40, $"Expected full production engine set, got {converters.Count}.");
        Assert.True(totalEdges > 1000, $"Expected >1000 real conversion edges, got {totalEdges}.");

        // Use a realistic priority penalty mirroring Settings -> Engines tie-breaking.
        var priority = new Dictionary<string, int>(StringComparer.OrdinalIgnoreCase)
        {
            ["magick"] = 0,
            ["pdfsharp"] = 1,
            ["pdfium"] = 2,
            ["rhwp"] = 3,
            ["hwpx-writer"] = 4,
            ["libreoffice"] = 8,
        };
        int Penalty(IConverter c) => priority.TryGetValue(c.Id, out var p) ? p : 5;

        var csharp = new RoutePlanner(converters, Penalty, backend: null);
        var java = new RoutePlanner(converters, Penalty, backend: backend);

        string[] sources =
        [
            "png", "jpg", "webp", "heic", "avif", "svg", "ico", "icns", "psd", "tiff",
            "pdf", "docx", "xlsx", "pptx", "txt", "md", "html", "csv", "json", "yaml",
            "hwpx", "hwp", "epub", "mobi", "eml", "zip", "7z", "mp4", "mp3", "wav",
            "srt", "vtt", "obj", "glb", "dxf", "geojson", "ttf", "otf", "folder",
        ];
        string[] targets =
        [
            "png", "jpg", "webp", "svg", "pdf", "docx", "xlsx", "pptx", "txt", "md",
            "html", "csv", "hwpx", "hwp", "epub", "zip", "iso", "mp4", "mp3", "srt",
        ];

        // Warm up graph load on the Java worker, then benchmark warm parity across all pairs.
        _ = java.Plan("jpg", "png");

        var queries = 0;
        var foundRoutes = 0;
        var sw = Stopwatch.StartNew();
        foreach (var from in sources)
        {
            foreach (var to in targets)
            {
                var expected = csharp.Plan(from, to);
                var actual = java.Plan(from, to);
                AssertSameRoute($"{from}->{to}", expected, actual);
                queries++;
                if (expected is not null)
                    foundRoutes++;
            }
        }

        // Specialized mode parity checks on the real production graph.
        (string Label, Route? Expected, Route? Actual)[] specialCases =
        [
            ("docx->pdf(shaping)", csharp.Plan("docx", "pdf", shaping: true), java.Plan("docx", "pdf", shaping: true)),
            ("hwpx->pdf(shaping)", csharp.Plan("hwpx", "pdf", shaping: true), java.Plan("hwpx", "pdf", shaping: true)),
            ("heic->docx(ocr)", csharp.Plan("heic", "docx", ocr: true), java.Plan("heic", "docx", ocr: true)),
            ("jpg->pdf(ocrThrough:png)", csharp.Plan("jpg", "pdf", ocr: true, ocrThrough: "png"), java.Plan("jpg", "pdf", ocr: true, ocrThrough: "png")),
            ("mp4->png(frames)", csharp.Plan("mp4", "png", frames: true), java.Plan("mp4", "png", frames: true)),
            ("jpg->mp4(motion)", csharp.Plan("jpg", "mp4", motionPhoto: true), java.Plan("jpg", "mp4", motionPhoto: true)),
            ("mp4->jpg(live)", csharp.Plan("mp4", "jpg", livePhoto: true), java.Plan("mp4", "jpg", livePhoto: true)),
            ("mp4->srt(caption)", csharp.Plan("mp4", "srt", caption: true), java.Plan("mp4", "srt", caption: true)),
            ("mp4->srt(caption+translate)", csharp.Plan("mp4", "srt", caption: true, translate: true), java.Plan("mp4", "srt", caption: true, translate: true)),
            ("epub->epub(translate)", csharp.Plan("epub", "epub", translate: true), java.Plan("epub", "epub", translate: true)),
            ("mobi->pdf(translate)", csharp.Plan("mobi", "pdf", translate: true), java.Plan("mobi", "pdf", translate: true)),
            ("jpg->jpg(metadata)", csharp.Plan("jpg", "jpg", metadata: true), java.Plan("jpg", "jpg", metadata: true)),
            ("heic->png(upscale)", csharp.Plan("heic", "png", upscale: true), java.Plan("heic", "png", upscale: true)),
            ("p7m->pdf->png(envelope)", csharp.PlanThrough("p7m", "pdf", "png"), java.PlanThrough("p7m", "pdf", "png")),
            ("m3u8->mp4(reprocess)", csharp.PlanThrough("m3u8", "mp4", "mp4", reprocess: true), java.PlanThrough("m3u8", "mp4", "mp4", reprocess: true)),
        ];

        foreach (var (label, expected, actual) in specialCases)
        {
            AssertSameRoute(label, expected, actual);
            queries++;
            if (expected is not null)
                foundRoutes++;
        }
        sw.Stop();

        var avgMs = sw.Elapsed.TotalMilliseconds / queries;
        output.WriteLine(
            $"Production graph parity PASS: {converters.Count} converters, {totalEdges} edges, " +
            $"{queries} differential queries ({foundRoutes} valid routes), " +
            $"total={sw.ElapsedMilliseconds} ms, avg={avgMs:F3} ms/query.");
    }

    private static void AssertSameRoute(string label, Route? expected, Route? actual)
    {
        if (expected is null)
        {
            Assert.True(actual is null, $"[{label}] Expected null route, but Java returned cost={actual?.Cost}.");
            return;
        }
        Assert.True(actual is not null, $"[{label}] Expected route of cost {expected.Cost}, but Java returned null.");
        Assert.Equal(expected.Cost, actual!.Cost);
        Assert.Equal(expected.Steps.Count, actual.Steps.Count);
        for (var i = 0; i < expected.Steps.Count; i++)
        {
            var e = expected.Steps[i];
            var a = actual.Steps[i];
            Assert.Same(e.Converter, a.Converter);
            Assert.Equal(e.From, a.From);
            Assert.Equal(e.To, a.To);
            Assert.Equal(e.FrameSequence, a.FrameSequence);
            Assert.Equal(e.Unshaped, a.Unshaped);
            Assert.Equal(e.MotionPhoto, a.MotionPhoto);
            Assert.Equal(e.LivePhoto, a.LivePhoto);
            Assert.Equal(e.Caption, a.Caption);
            Assert.Equal(e.Translate, a.Translate);
            Assert.Equal(e.Metadata, a.Metadata);
            Assert.Equal(e.Upscale, a.Upscale);
        }
    }
}
