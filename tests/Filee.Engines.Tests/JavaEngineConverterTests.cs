// End-to-end integration tests for Converio's modular Java 21 conversion engine (ImageIO + Jackson)
// and verification that existing C# engines remain preserved for all unsupported formats.

using Filee.Core.Conversion;
using Filee.Core.Presets;
using Filee.Engines;
using Filee.Engines.Infrastructure;
using Filee.Engines.Java;
using ImageMagick;

namespace Filee.Engines.Tests;

public sealed class JavaEngineConverterTests
{
    private static string RequireEngineJar()
    {
        var jar = JavaEngineConverter.FindEngineJar();
        Assert.SkipUnless(jar is not null, "Requires java/converio-engine/target/converio-engine.jar (mvn package).");
        return jar!;
    }

    [Fact]
    public async Task Java_engine_converts_structured_data_json_yaml_xml_csv_end_to_end()
    {
        using var converter = new JavaEngineConverter(jarPath: RequireEngineJar(), forceEnabled: true);
        Assert.True(converter.GetStatus().IsAvailable);

        var dir = Directory.CreateTempSubdirectory("converio-java-data-");
        try
        {
            var json = Path.Combine(dir.FullName, "items.json");
            await File.WriteAllTextAsync(json, """[{"name":"Converio","lang":"Java 21"},{"name":"Filee","lang":"C# 14"}]""",
                TestContext.Current.CancellationToken);

            var yaml = await ConvertOneAsync(converter, json, "json", "yaml", dir.FullName);
            Assert.Contains("Converio", await File.ReadAllTextAsync(yaml, TestContext.Current.CancellationToken));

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
    public async Task Java_engine_converts_common_image_formats_via_imageio()
    {
        using var converter = new JavaEngineConverter(jarPath: RequireEngineJar(), forceEnabled: true);
        var dir = Directory.CreateTempSubdirectory("converio-java-img-");
        try
        {
            var png = Path.Combine(dir.FullName, "logo.png");
            using (var img = new MagickImage(MagickColors.DodgerBlue, 48, 32))
                img.Write(png, MagickFormat.Png);

            foreach (var target in new[] { "jpg", "bmp", "gif", "tiff" })
            {
                var outFile = await ConvertOneAsync(converter, png, "png", target, dir.FullName);
                Assert.True(File.Exists(outFile));
                Assert.True(new FileInfo(outFile).Length > 0);
                using var decoded = new MagickImage(outFile);
                Assert.Equal(48u, decoded.Width);
                Assert.Equal(32u, decoded.Height);
            }
        }
        finally
        {
            try { dir.Delete(true); } catch { }
        }
    }

    [Fact]
    public void Supported_formats_route_to_java_engine_while_unsupported_formats_preserve_existing_csharp_engines()
    {
        var jar = RequireEngineJar();
        var env = new EngineEnvironment(Path.GetTempPath());
        var all = EngineRegistry.CreateAll(env)
            .Select(c => c is JavaEngineConverter ? new JavaEngineConverter(jarPath: jar, forceEnabled: true) : c)
            .ToList();
        try
        {
            var catalog = new ConverterCatalog(all);
            var planner = catalog.CreatePlanner();

            // Supported by Java 21 engine -> routed to converio-java (cost 8 < 10)
            Assert.Equal("converio-java", planner.Plan("json", "yaml")!.Steps.Single().Converter.Id);
            Assert.Equal("converio-java", planner.Plan("csv", "xml")!.Steps.Single().Converter.Id);
            Assert.Equal("converio-java", planner.Plan("png", "jpg")!.Steps.Single().Converter.Id);
            Assert.Equal("converio-java", planner.Plan("png", "tiff")!.Steps.Single().Converter.Id);

            // Unsupported by Java 21 engine -> existing C# engines remain preserved & active
            Assert.NotEqual("converio-java", planner.Plan("txt", "hwpx")!.Steps.Single().Converter.Id);
            Assert.NotEqual("converio-java", planner.Plan("pdf", "png")!.Steps.Single().Converter.Id);
            Assert.NotEqual("converio-java", planner.Plan("png", "webp")!.Steps.Single().Converter.Id);
        }
        finally
        {
            foreach (var d in all.OfType<IDisposable>())
                d.Dispose();
        }
    }

    private static async Task<string> ConvertOneAsync(JavaEngineConverter converter, string input, string from, string to, string outDir)
    {
        var targetPath = Path.Combine(outDir, Path.GetFileNameWithoutExtension(input) + "." + to);
        var allocator = new FixedAllocator(targetPath);
        var step = new ConversionStep(input, from, to, new Preset { TargetFormat = to }, allocator, outDir);
        var outputs = await converter.ConvertAsync(step, null, TestContext.Current.CancellationToken);
        return Assert.Single(outputs);
    }

    private sealed class FixedAllocator(string path) : IOutputAllocator
    {
        public string? Allocate(string extension, string? suffix = null) => path;
    }
}
