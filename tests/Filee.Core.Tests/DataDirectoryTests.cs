// FILEE_DATA_DIR moves the data folder, so a development or test copy never reads or writes the user's own Filee.

using Filee.Core.Settings;

namespace Filee.Core.Tests;

public class DataDirectoryTests
{
    [Fact]
    public void The_variable_moves_the_default_data_folder()
    {
        using var dir = new TempDir();
        using var converioDir = new TempDir();
        var beforeLegacy = Environment.GetEnvironmentVariable(UserDataStore.DirectoryVariable);
        var beforeConverio = Environment.GetEnvironmentVariable(UserDataStore.ConverioDirectoryVariable);
        try
        {
            Environment.SetEnvironmentVariable(UserDataStore.ConverioDirectoryVariable, null);
            Environment.SetEnvironmentVariable(UserDataStore.DirectoryVariable, dir.Path + Path.DirectorySeparatorChar);
            Assert.Equal(Path.GetFullPath(dir.Path), UserDataStore.OverrideDirectory);
            Assert.Equal(Path.GetFullPath(dir.Path), UserDataStore.DefaultDirectory);

            Environment.SetEnvironmentVariable(UserDataStore.ConverioDirectoryVariable, converioDir.Path + Path.DirectorySeparatorChar);
            Assert.Equal(Path.GetFullPath(converioDir.Path), UserDataStore.OverrideDirectory);
            Assert.Equal(Path.GetFullPath(converioDir.Path), UserDataStore.DefaultDirectory);

            Environment.SetEnvironmentVariable(UserDataStore.ConverioDirectoryVariable, null);
            Environment.SetEnvironmentVariable(UserDataStore.DirectoryVariable, null);
            Assert.Null(UserDataStore.OverrideDirectory);
            Assert.Equal(Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "Converio"),
                UserDataStore.DefaultDirectory);
        }
        finally
        {
            Environment.SetEnvironmentVariable(UserDataStore.DirectoryVariable, beforeLegacy);
            Environment.SetEnvironmentVariable(UserDataStore.ConverioDirectoryVariable, beforeConverio);
        }
    }

    [Theory]
    [InlineData(null)]
    [InlineData("")]
    [InlineData("   ")]
    public void An_empty_variable_is_no_override(string? value) => Assert.Null(UserDataStore.DirectoryFrom(value));

    [Fact]
    public void A_relative_folder_is_made_absolute() =>
        Assert.Equal(Path.Combine(Environment.CurrentDirectory, "filee-test"), UserDataStore.DirectoryFrom("filee-test"));
}
