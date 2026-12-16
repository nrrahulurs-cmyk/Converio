// Differential parity tests verifying bit-for-bit equivalence between Filee's in-process C# RoutePlanner
// and Converio's Java 21 LTS RoutePlannerEngine over zero-network NDJSON stdio IPC.

using Filee.Core.Conversion;

namespace Filee.Core.Tests;

public sealed class HybridJavaPlannerTests
{
    private static string RequirePlannerJar()
    {
        var jar = JavaRoutePlanBackend.FindPlannerJar();
        Assert.SkipUnless(jar is not null, "Requires java/converio-planner/target/converio-planner.jar (mvn package).");
        return jar!;
    }

    private static void AssertSameRoute(Route? expected, Route? actual)
    {
        if (expected is null)
        {
            Assert.Null(actual);
            return;
        }
        Assert.NotNull(actual);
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

    [Fact]
    public void Java_planner_worker_answers_ping_with_protocol_v1_on_java_21()
    {
        using var backend = new JavaRoutePlanBackend(RequirePlannerJar(), strict: true);
        var (version, javaVersion) = backend.Ping();
        Assert.Equal(1, version);
        Assert.StartsWith("21.", javaVersion);
    }

    [Fact]
    public void Java_planner_matches_csharp_planner_across_all_routing_modes_and_guards()
    {
        using var backend = new JavaRoutePlanBackend(RequirePlannerJar(), strict: true);

        IConverter[] converters =
        [
            new FakeConverter("magick",
                new ConversionEdge("jpg", "png"),
                new ConversionEdge("png", "webp"),
                new ConversionEdge("webp", "avif"),
                new ConversionEdge("heic", "png"),
                new ConversionEdge("icns", "png"),
                new ConversionEdge("jpg", "jpg"),
                new ConversionEdge("png", "pdf")),
            new FakeConverter("trace",
                new ConversionEdge("png", "svg", 40, ImageSourcesOnly: true)),
            new FakeConverter("hwpx-writer",
                new ConversionEdge("docx", "hwpx")),
            new FakeConverter("rhwp",
                new ConversionEdge("hwpx", "pdf", Unshaped: true)),
            new FakeConverter("libreoffice",
                new ConversionEdge("docx", "pdf", 25),
                new ConversionEdge("pdf", "svg", 25, NotForImageSources: true)),
            new FakeConverter("pdfium",
                new ConversionEdge("pdf", "png")),
            new FakeConverter("slides",
                new ConversionEdge("pdf", "pptx", DirectOnly: true)),
            new FakeConverter("docx-writer",
                new ConversionEdge("pdf", "docx")),
            new FakeConverter("weasyprint",
                new ConversionEdge("html", "pdf", 12, Sources: ["html", "md"])),
            new FakeConverter("markdown",
                new ConversionEdge("md", "html")),
            new FakeConverter("tesseract",
                new ConversionEdge("png", "pdf", Ocr: true),
                new ConversionEdge("pdf", "pdf", Ocr: true)),
            new FakeConverter("ffmpeg",
                new ConversionEdge("mp4", "png"),
                new ConversionEdge("mp4", "mp4"),
                new ConversionEdge("mp4", "jpg", FrameSequence: true),
                new ConversionEdge("jpg", "mp4", MotionPhoto: true),
                new ConversionEdge("mp4", "jpg", LivePhoto: true)),
            new FakeConverter("whisper",
                new ConversionEdge("mp4", "srt", Caption: true)),
            new FakeConverter("translator",
                new ConversionEdge("srt", "srt", Translate: true),
                new ConversionEdge("epub", "epub", Translate: true),
                new ConversionEdge("mobi", "epub", Translate: true)),
            new FakeConverter("ebook",
                new ConversionEdge("epub", "pdf")),
            new FakeConverter("exiftool",
                new ConversionEdge("jpg", "jpg", Metadata: true)),
            new FakeConverter("upscaler",
                new ConversionEdge("png", "png", 900, DirectOnly: true, Upscale: true)),
            new FakeConverter("p7m",
                new ConversionEdge("p7m", "pdf")),
            new FakeConverter("hls",
                new ConversionEdge("m3u8", "mp4")),
        ];

        Func<IConverter, int> penalty = c => c.Id == "libreoffice" ? 3 : 0;
        var csharp = new RoutePlanner(converters, penalty, backend: null);
        var java = new RoutePlanner(converters, penalty, backend: backend);

        (string From, string To, bool Frames, bool Shaping, bool Motion, bool Live, bool Ocr, bool Caption, bool Translate, bool Meta, bool Upscale, string? OcrThrough)[] cases =
        [
            ("jpg", "png", false, false, false, false, false, false, false, false, false, null),
            ("hwpx", "png", false, false, false, false, false, false, false, false, false, null),
            ("docx", "webp", false, false, false, false, false, false, false, false, false, null), // 4 hops -> null
            ("jpg", "jpg", false, false, false, false, false, false, false, false, false, null),
            ("png", "png", false, false, false, false, false, false, false, false, false, null), // no self-edge -> null
            ("png", "svg", false, false, false, false, false, false, false, false, false, null), // ImageSourcesOnly
            ("icns", "svg", false, false, false, false, false, false, false, false, false, null), // ImageSourcesOnly multi-hop
            ("pdf", "svg", false, false, false, false, false, false, false, false, false, null), // NotForImageSources
            ("docx", "pdf", false, false, false, false, false, false, false, false, false, null), // unshaped allowed
            ("docx", "pdf", false, true, false, false, false, false, false, false, false, null),  // shaping=true -> libreoffice
            ("pdf", "pptx", false, false, false, false, false, false, false, false, false, null), // DirectOnly ok
            ("docx", "pptx", false, false, false, false, false, false, false, false, false, null), // DirectOnly rejected
            ("md", "pdf", false, false, false, false, false, false, false, false, false, null),   // Sources allow-list
            ("mp4", "jpg", true, false, false, false, false, false, false, false, false, null),   // FrameSequence
            ("jpg", "mp4", false, false, true, false, false, false, false, false, false, null),   // MotionPhoto
            ("mp4", "jpg", false, false, false, true, false, false, false, false, false, null),   // LivePhoto
            ("heic", "docx", false, false, false, false, true, false, false, false, false, null), // OCR via PNG -> PDF -> DOCX
            ("jpg", "docx", false, false, false, false, true, false, false, false, false, "png"), // OCR with ocrThrough
            ("mp4", "srt", false, false, false, false, false, true, false, false, false, null),   // Caption
            ("mp4", "srt", false, false, false, false, false, true, true, false, false, null),    // Caption + Translate
            ("mobi", "pdf", false, false, false, false, false, false, true, false, false, null),  // E-book translate -> EPUB -> PDF
            ("epub", "pdf", false, false, false, false, false, false, true, false, false, null),  // Self-translate + convert
            ("jpg", "jpg", false, false, false, false, false, false, false, true, false, null),   // Metadata-only
            ("jpg", "png", false, false, false, false, false, false, false, true, false, null),   // Metadata cross-format -> null
            ("heic", "png", false, false, false, false, false, false, false, false, true, null),  // Upscale via PNG
        ];

        foreach (var c in cases)
        {
            var expected = csharp.Plan(c.From, c.To, c.Frames, c.Shaping, c.Motion, c.Live, c.Ocr, c.Caption, c.Translate, c.Meta, c.Upscale, c.OcrThrough);
            var actual = java.Plan(c.From, c.To, c.Frames, c.Shaping, c.Motion, c.Live, c.Ocr, c.Caption, c.Translate, c.Meta, c.Upscale, c.OcrThrough);
            AssertSameRoute(expected, actual);
        }

        // Envelope PlanThrough parity (with and without reprocess)
        AssertSameRoute(csharp.PlanThrough("p7m", "pdf", "png"), java.PlanThrough("p7m", "pdf", "png"));
        AssertSameRoute(csharp.PlanThrough("p7m", "pdf", "pdf"), java.PlanThrough("p7m", "pdf", "pdf"));
        AssertSameRoute(csharp.PlanThrough("m3u8", "mp4", "mp4", reprocess: true), java.PlanThrough("m3u8", "mp4", "mp4", reprocess: true));
    }
}
