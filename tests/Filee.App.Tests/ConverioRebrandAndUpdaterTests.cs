// Verifies Converio rebranding invariants and guarantees that upstream Filee auto-updates are disabled.

using Avalonia.Headless.XUnit;
using Filee.App.Services;
using Filee.App.ViewModels.Pages;
using Filee.Core.Localization;
using Filee.Core.Settings;
using Microsoft.Extensions.Logging.Abstractions;

namespace Filee.App.Tests;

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
    public void About_page_shows_converio_branding_and_disabled_upstream_updates()
    {
        TestServices.EnsureInitialized("en");
        var loc = AppHost.Get<ILocalizer>();
        var store = AppHost.Get<UserDataStore>();
        var updates = AppHost.Get<UpdateService>();

        Assert.Equal("Converio", loc["app.name"]);
        Assert.Contains("Converio", loc["about.license"]);
        Assert.Contains("Filee", loc["about.license"]);
        Assert.Contains("MIT", loc["about.license"]);

        using var about = new AboutPageViewModel(loc, store, updates);
        Assert.False(about.UpdatesEnabled);
        Assert.False(about.UpdateAvailable);
        Assert.Equal(loc["general.updates_disabled"], about.UpdateStatus);
    }
}
