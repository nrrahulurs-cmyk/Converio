// Verifies Converio rebranding invariants, removal of upstream GitHub/Sponsor UI chrome,
// disabled upstream auto-updates, and end-to-end Java 21 conversions directly from the original Radial Menu.

using Avalonia.Controls;
using Avalonia.Headless.XUnit;
using Avalonia.VisualTree;
using Filee.App.Services;
using Filee.App.ViewModels;
using Filee.App.ViewModels.Pages;
using Filee.App.Views;
using Filee.App.Views.Pages;
using Filee.Core.Conversion;
using Filee.Core.Localization;
using Filee.Core.Settings;
using Filee.Engines;
using Filee.Engines.Infrastructure;
using Filee.Engines.Java;
using ImageMagick;
using Microsoft.Extensions.Logging.Abstractions;

namespace Filee.App.Tests;

[Collection("MainWindow")]
public sealed class ConverioRebrandAndUpdaterTests
{
    [Fact]
    public void Upstream_automatic_updates_are_disabled_in_converio_builds()
    {
        Assert.True(UpdateService.UpstreamUpdatesDisabled);
        Assert.False(UpdateService.CanSelfUpdate);
        Assert.False(new AppSettings().CheckForUpdates);
    }

    [Fact]
    public async Task Production_update_service_never_checks_or_overwrites_converio()
    {
        var updates = new UpdateService(NullLogger<UpdateService>.Instance);

        updates.StartPeriodicChecks(() => true, TimeSpan.FromMilliseconds(10));
        var found = await updates.CheckAsync(TestContext.Current.CancellationToken);
        var refreshed = await updates.RefreshAsync(announce: true, TestContext.Current.CancellationToken);
        await updates.UpdateAsync();

        Assert.Null(found);
        Assert.False(refreshed);
        Assert.False(updates.IsUpdateAvailable);
        Assert.Equal(UpdateStep.Idle, updates.Step);
    }

    [AvaloniaFact]
    public void Main_window_and_about_page_show_converio_without_upstream_github_or_sponsor_buttons()
    {
        TestServices.EnsureInitialized("en");
        var loc = AppHost.Get<ILocalizer>();
        var store = AppHost.Get<UserDataStore>();
        var updates = AppHost.Get<UpdateService>();

        Assert.Equal("Converio", loc["app.name"]);
        Assert.Contains("Converio", loc["about.license"]);
        Assert.Contains("Filee", loc["about.license"]);
        Assert.Contains("MIT", loc["about.license"]);

        using var aboutVm = new AboutPageViewModel(loc, store, updates);
        Assert.False(aboutVm.UpdatesEnabled);
        Assert.False(aboutVm.UpdateAvailable);
        Assert.Equal(loc["general.updates_disabled"], aboutVm.UpdateStatus);

        using var mainVm = new MainWindowViewModel(AppHost.Services, loc, updates, store);
        mainVm.Navigate("about");
        var window = new MainWindow { DataContext = mainVm, Width = 1080, Height = 760 };
        window.Show();
        try
        {
            Assert.Equal("Converio", window.Title);

            var buttonTexts = window.GetVisualDescendants()
                .OfType<Button>()
                .SelectMany(b => b.GetVisualDescendants().OfType<TextBlock>())
                .Select(t => t.Text ?? "")
                .ToList();

            Assert.DoesNotContain("GitHub", buttonTexts);
            Assert.DoesNotContain(loc["about.sponsor"], buttonTexts);
            Assert.DoesNotContain(buttonTexts, t => t.Contains("KnifeLemon", StringComparison.OrdinalIgnoreCase));
            Assert.DoesNotContain(buttonTexts, t => t.Contains("filee.sh", StringComparison.OrdinalIgnoreCase));

            var aboutPage = window.GetVisualDescendants().OfType<AboutPage>().Single();
            Assert.Empty(aboutPage.GetVisualDescendants().OfType<SupportersView>());
        }
        finally
        {
            window.Close();
        }
    }

    [AvaloniaFact]
    public async Task Radial_menu_routes_supported_image_and_data_presets_to_java_engine_and_preserves_csharp_engines()
    {
        Assert.SkipUnless(JavaEngineConverter.FindEngineJar() is not null,
            "Requires converio-engine.jar (mvn -f java/pom.xml package).");

        TestServices.EnsureInitialized("en");
        var loc = AppHost.Get<ILocalizer>();
        var store = AppHost.Get<UserDataStore>();
        var converters = EngineRegistry.CreateAll(new EngineEnvironment(store.Directory));
        var catalog = new ConverterCatalog(converters);
        var availability = new PresetAvailability(catalog, loc, []);
        var radial = new RadialViewModel(store, loc, availability);

        var dir = Directory.CreateTempSubdirectory("converio-radial-java-");
        try
        {
            await using var queue = new JobQueue(catalog,
                EngineRegistry.FindPdfMerger(converters),
                NullLogger<JobQueue>.Instance,
                EngineRegistry.FindFileCombiner(converters),
                EngineRegistry.FindTiffMerger(converters),
                EngineRegistry.FindMediaJoiner(converters));

            var planner = catalog.CreatePlanner();

            // 1. Drop a PNG onto the original Radial Menu -> select built-in "JPG" slice -> converts via converio-java.
            var png = Path.Combine(dir.FullName, "photo.png");
            using (var img = new MagickImage(MagickColors.MediumSlateBlue, 32, 24))
                img.Write(png, MagickFormat.Png);

            radial.Load([png], clickMode: true);
            var jpgIdx = radial.Presets.ToList().FindIndex(p => p.Id == "to-jpg");
            Assert.True(jpgIdx >= 0, "Expected built-in to-jpg slice on the image radial menu.");
            var jpgPreset = radial.PresetAt(jpgIdx, -1);
            Assert.NotNull(jpgPreset);
            Assert.Equal("converio-java", planner.Plan("png", jpgPreset!.TargetFormat)!.Steps.Single().Converter.Id);

            var imgJob = new ConversionJob([png], jpgPreset, jpgPreset.Name);
            await queue.RunAsync(imgJob);
            Assert.Equal(JobState.Completed, imgJob.State);
            var jpgOut = Assert.Single(imgJob.Files[0].Outputs);
            Assert.True(File.Exists(jpgOut));
            using (var decoded = new MagickImage(jpgOut))
            {
                Assert.Equal(32u, decoded.Width);
                Assert.Equal(24u, decoded.Height);
            }

            // 2. Drop a JSON file onto the original Radial Menu -> select built-in "YAML" slice -> converts via converio-java.
            var json = Path.Combine(dir.FullName, "settings.json");
            await File.WriteAllTextAsync(json, """{"app":"Converio","engine":"java-21"}""", TestContext.Current.CancellationToken);

            radial.Load([json], clickMode: true);
            var yamlIdx = radial.Presets.ToList().FindIndex(p => p.Id == "to-yaml");
            Assert.True(yamlIdx >= 0, "Expected built-in to-yaml slice on the data radial menu.");
            var yamlPreset = radial.PresetAt(yamlIdx, -1);
            Assert.NotNull(yamlPreset);
            Assert.Equal("converio-java", planner.Plan("json", yamlPreset!.TargetFormat)!.Steps.Single().Converter.Id);

            var dataJob = new ConversionJob([json], yamlPreset, yamlPreset.Name);
            await queue.RunAsync(dataJob);
            Assert.Equal(JobState.Completed, dataJob.State);
            var yamlOut = Assert.Single(dataJob.Files[0].Outputs);
            var yamlText = await File.ReadAllTextAsync(yamlOut, TestContext.Current.CancellationToken);
            Assert.Contains("app: Converio", yamlText);
            Assert.Contains("engine: java-21", yamlText);

            // 3. Drop a PNG -> select built-in "WEBP" slice (unsupported by Java writer) -> retains preserved C# Magick engine.
            radial.Load([png], clickMode: true);
            var webpIdx = radial.Presets.ToList().FindIndex(p => p.Id == "to-webp");
            Assert.True(webpIdx >= 0, "Expected built-in to-webp slice on the image radial menu.");
            var webpPreset = radial.PresetAt(webpIdx, -1);
            Assert.NotNull(webpPreset);
            Assert.NotEqual("converio-java", planner.Plan("png", webpPreset!.TargetFormat)!.Steps.Single().Converter.Id);

            var fallbackJob = new ConversionJob([png], webpPreset, webpPreset.Name);
            await queue.RunAsync(fallbackJob);
            Assert.Equal(JobState.Completed, fallbackJob.State);
            Assert.True(File.Exists(Assert.Single(fallbackJob.Files[0].Outputs)));
        }
        finally
        {
            foreach (var d in converters.OfType<IDisposable>())
                d.Dispose();
            try { dir.Delete(true); } catch { }
        }
    }
}
