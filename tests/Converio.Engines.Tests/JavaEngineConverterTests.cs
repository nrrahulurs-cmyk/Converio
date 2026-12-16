// Comprehensive integration tests for Converio's production Java 21 conversion engine (ImageIO + Jackson):
// default EngineRegistry activation, streaming progress, async concurrency, cancellation, timeouts,
// structured errors, IOutputAllocator skip policy, Java image transforms, and C# fallback preservation.

using System.Collections.Concurrent;
using Filee.Core.Conversion;
using Filee.Core.Presets;
using Filee.Engines;
using Filee.Engines.Infrastructure;
using Filee.Engines.Java;
using Filee.Engines.Magick;
using ImageMagick;

namespace Filee.Engines.Tests;

public sealed class JavaEngineConverterTests
{
    private static string RequireEngineJar()
    {
        var jar = JavaEngineConverter.FindEngineJar();
        Assert.SkipUnless(jar is not null, "Requires converio-engine.jar (mvn -f java/pom.xml package).");
        return jar!;
    }

    [Fact]
    public async Task Java_engine_converts_structured_data_json_yaml_xml_csv_with_streaming_progress()
    {
        using var converter = new JavaEngineConverter(jarPath: RequireEngineJar(), forceEnabled: true);
        Assert.True(converter.GetStatus().IsAvailable);

        var dir = Directory.CreateTempSubdirectory("converio-java-data-");
        try
        {
            var json = Path.Combine(dir.FullName, "items.json");
            await File.WriteAllTextAsync(json, """[{"name":"Converio","lang":"Java 21"},{"name":"Filee","lang":"C# 14"}]""",
                TestContext.Current.CancellationToken);

            var progressValues = new ConcurrentQueue<double>();
            var progress = new SyncProgress(progressValues.Enqueue);

            var yaml = await ConvertOneAsync(converter, json, "json", "yaml", dir.FullName, progress: progress);
            Assert.Contains("Converio", await File.ReadAllTextAsync(yaml, TestContext.Current.CancellationToken));
            Assert.Contains(progressValues, p => p > 0.02 && p < 1.0);
            Assert.Contains(1.0, progressValues);

            var xml = await ConvertOneAsync(converter, yaml, "yaml", "xml", dir.FullName);
            Assert.Contains("<records>", await File.ReadAllTextAsync(xml, TestContext.Current.CancellationToken));

            var csv = await ConvertOneAsync(converter, xml, "xml", "csv", dir.FullName);
            var csvText = await File.ReadAllTextAsync(csv, TestContext.Current.CancellationToken);
            Assert.Contains("name,lang", csvText);
            Assert.Contains("Converio", csvText);
            Assert.Contains("Java 21", csvText);

            var roundTrippedJson = await ConvertOneAsync(converter, csv, "csv", "json", dir.FullName);
            var roundTrippedText = await File.ReadAllTextAsync(roundTrippedJson, TestContext.Current.CancellationToken);
            Assert.Contains("\"Converio\"", roundTrippedText);
            Assert.Contains("\"Java 21\"", roundTrippedText);
            Assert.Contains("\"C# 14\"", roundTrippedText);
        }
        finally
        {
            try { dir.Delete(true); } catch { }
        }
    }

    [Fact]
    public async Task Java_engine_converts_images_with_transforms_and_parallel_execution()
    {
        using var converter = new JavaEngineConverter(jarPath: RequireEngineJar(), forceEnabled: true);
        Assert.True(converter.Transforms("png", "jpg"));
        Assert.False(converter.Transforms("json", "yaml"));

        var dir = Directory.CreateTempSubdirectory("converio-java-img-");
        try
        {
            var png = Path.Combine(dir.FullName, "logo.png");
            using (var img = new MagickImage(MagickColors.DodgerBlue, 48, 32))
                img.Write(png, MagickFormat.Png);

            // Parallel async conversion across 4 target formats exercising worker pool + MaxParallelism.
            var targets = new[] { "jpg", "bmp", "gif", "tiff" };
            var outputs = await Task.WhenAll(targets.Select(t => ConvertOneAsync(converter, png, "png", t, dir.FullName)));
            foreach (var outFile in outputs)
            {
                Assert.True(File.Exists(outFile));
                using var decoded = new MagickImage(outFile);
                Assert.Equal(48u, decoded.Width);
                Assert.Equal(32u, decoded.Height);
            }

            // Native Java rotation (90°) + 50% resize (48x32 -> 32x48 -> 16x24).
            var transformPreset = new Preset
            {
                TargetFormat = "jpg",
                Image =
                {
                    Rotation = ImageRotation.Right90,
                    Flip = ImageFlip.Horizontal,
                    Resize = ResizeMode.Percent,
                    ResizePercent = 50,
                    Quality = 85,
                },
            };
            var transformed = await ConvertOneAsync(converter, png, "png", "jpg", dir.FullName,
                preset: transformPreset, outputName: "transformed.jpg");
            using var decodedTransformed = new MagickImage(transformed);
            Assert.Equal(16u, decodedTransformed.Width);
            Assert.Equal(24u, decodedTransformed.Height);
        }
        finally
        {
            try { dir.Delete(true); } catch { }
        }
    }

    [Fact]
    public async Task Java_engine_respects_output_allocation_skip_cancellation_timeouts_and_structured_errors()
    {
        var jar = RequireEngineJar();
        var dir = Directory.CreateTempSubdirectory("converio-java-contracts-");
        try
        {
            var json = Path.Combine(dir.FullName, "sample.json");
            await File.WriteAllTextAsync(json, """{"ok":true}""", TestContext.Current.CancellationToken);

            // 1. IOutputAllocator returning null ("skip existing" policy) skips cleanly without writing.
            using (var converter = new JavaEngineConverter(jarPath: jar, forceEnabled: true))
            {
                var skipStep = new ConversionStep(json, "json", "yaml", new Preset { TargetFormat = "yaml" }, new SkipAllocator(), dir.FullName);
                var skipped = await converter.ConvertAsync(skipStep, null, TestContext.Current.CancellationToken);
                Assert.Empty(skipped);

                // 2. Cooperative cancellation before execution throws OperationCanceledException.
                using var cts = new CancellationTokenSource();
                cts.Cancel();
                var cancelOut = Path.Combine(dir.FullName, "cancelled.yaml");
                var cancelStep = new ConversionStep(json, "json", "yaml", new Preset { TargetFormat = "yaml" }, new FixedAllocator(cancelOut), dir.FullName);
                await Assert.ThrowsAnyAsync<OperationCanceledException>(() => converter.ConvertAsync(cancelStep, null, cts.Token));
                Assert.False(File.Exists(cancelOut));

                // 3. Corrupt input returns structured InvalidDataException and cleans up output.
                var corruptPng = Path.Combine(dir.FullName, "broken.png");
                await File.WriteAllTextAsync(corruptPng, "not a valid png file", TestContext.Current.CancellationToken);
                var brokenOut = Path.Combine(dir.FullName, "broken.jpg");
                var brokenStep = new ConversionStep(corruptPng, "png", "jpg", new Preset { TargetFormat = "jpg" }, new FixedAllocator(brokenOut), dir.FullName);
                var err = await Assert.ThrowsAsync<InvalidDataException>(() => converter.ConvertAsync(brokenStep, null, TestContext.Current.CancellationToken));
                Assert.Contains("INVALID_INPUT", err.Message);
                Assert.False(File.Exists(brokenOut));
            }

            // 4. Aggressive timeout throws structured JavaEngineException with ErrorCode == "TIMEOUT".
            using (var shortTimeout = new JavaEngineConverter(jarPath: jar, forceEnabled: true, timeout: TimeSpan.FromMilliseconds(1)))
            {
                var timedOutPath = Path.Combine(dir.FullName, "timeout.yaml");
                var step = new ConversionStep(json, "json", "yaml", new Preset { TargetFormat = "yaml" }, new FixedAllocator(timedOutPath), dir.FullName);
                var ex = await Assert.ThrowsAsync<JavaEngineException>(() => shortTimeout.ConvertAsync(step, null, TestContext.Current.CancellationToken));
                Assert.Equal("TIMEOUT", ex.ErrorCode);
                Assert.False(File.Exists(timedOutPath));
            }
        }
        finally
        {
            try { dir.Delete(true); } catch { }
        }
    }

    [Fact]
    public async Task EngineRegistry_enables_java_engine_by_default_and_preserves_csharp_fallback_for_unsupported_features()
    {
        RequireEngineJar();
        var env = new EngineEnvironment(Path.GetTempPath());
        var all = EngineRegistry.CreateAll(env);
        var dir = Directory.CreateTempSubdirectory("converio-java-routing-");
        try
        {
            var catalog = new ConverterCatalog(all);
            var javaConverter = all.OfType<JavaEngineConverter>().Single();
            Assert.True(catalog.StatusOf(javaConverter).IsAvailable);

            var planner = catalog.CreatePlanner();

            // Supported formats route to converio-java by default (cost 8 < 10).
            Assert.Equal("converio-java", planner.Plan("json", "yaml")!.Steps.Single().Converter.Id);
            Assert.Equal("converio-java", planner.Plan("csv", "xml")!.Steps.Single().Converter.Id);
            Assert.Equal("png", planner.Plan("png", "jpg")!.Steps.Single().From);
            Assert.Equal("converio-java", planner.Plan("png", "jpg")!.Steps.Single().Converter.Id);
            Assert.Equal("converio-java", planner.Plan("png", "tiff")!.Steps.Single().Converter.Id);

            // Unsupported formats continue routing to existing C# engines.
            Assert.NotEqual("converio-java", planner.Plan("txt", "hwpx")!.Steps.Single().Converter.Id);
            Assert.NotEqual("converio-java", planner.Plan("pdf", "png")!.Steps.Single().Converter.Id);
            Assert.NotEqual("converio-java", planner.Plan("png", "webp")!.Steps.Single().Converter.Id);

            // Advanced ImageMagick-only options on a Java-routed edge transparently delegate to preserved MagickImageConverter.
            var png = Path.Combine(dir.FullName, "strip.png");
            using (var img = new MagickImage(MagickColors.Coral, 24, 24))
                img.Write(png, MagickFormat.Png);

            var stripPreset = new Preset { TargetFormat = "jpg", Image = { KeepMetadata = false } };
            var stripStep = new ConversionStep(png, "png", "jpg", stripPreset, new FixedAllocator(Path.Combine(dir.FullName, "strip.jpg")), dir.FullName);
            Assert.True(JavaEngineConverter.ShouldDelegateToImageFallback(stripStep));

            await using var queue = new JobQueue(catalog);
            var job = new ConversionJob([png], stripPreset, "Strip");
            await queue.RunAsync(job);
            Assert.Equal(JobState.Completed, job.State);
            Assert.True(File.Exists(Assert.Single(job.Files[0].Outputs)));
        }
        finally
        {
            foreach (var d in all.OfType<IDisposable>())
                d.Dispose();
            try { dir.Delete(true); } catch { }
        }
    }

    private static async Task<string> ConvertOneAsync(
        JavaEngineConverter converter,
        string input,
        string from,
        string to,
        string outDir,
        Preset? preset = null,
        IProgress<double>? progress = null,
        string? outputName = null)
    {
        var targetPath = Path.Combine(outDir, outputName ?? (Path.GetFileNameWithoutExtension(input) + "." + to));
        var allocator = new FixedAllocator(targetPath);
        var step = new ConversionStep(input, from, to, preset ?? new Preset { TargetFormat = to }, allocator, outDir);
        var outputs = await converter.ConvertAsync(step, progress, TestContext.Current.CancellationToken);
        return Assert.Single(outputs);
    }

    private sealed class FixedAllocator(string path) : IOutputAllocator
    {
        public string? Allocate(string extension, string? suffix = null) => path;
    }

    private sealed class SkipAllocator : IOutputAllocator
    {
        public string? Allocate(string extension, string? suffix = null) => null;
    }

    private sealed class SyncProgress(Action<double> onReport) : IProgress<double>
    {
        public void Report(double value) => onReport(value);
    }
}
