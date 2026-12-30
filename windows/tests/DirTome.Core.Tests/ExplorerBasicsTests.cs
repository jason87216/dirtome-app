using DirTome.App.Services;
using DirTome.App.ViewModels;
using DirTome.Core.Probe;
using DirTome.Core.Services;
using DirTome.Core.Settings;
using DirTome.Core.Storage;
using DirTome.Core.Win32;

namespace DirTome.Core.Tests;

public sealed class ExplorerBasicsTests : IDisposable
{
    private readonly DirectoryInfo root = Directory.CreateTempSubdirectory();
    private readonly string work;
    private readonly SqliteNoteRepository notes;
    private readonly MainViewModel vm;
    private readonly Shell shell = new();
    private readonly FileOrganizationService service;

    public ExplorerBasicsTests()
    {
        work = WindowsPathHelper.NormalizePath(root.CreateSubdirectory("work").FullName)!;
        var folders = new Dictionary<string,string> { ["Downloads"] = work, ["Temp"] = root.CreateSubdirectory("software").FullName };
        notes = new(Path.Combine(root.FullName, "data", "notes.db"));
        service = new(notes, folders, notes.DataDirectory);
        vm = new(new(notes, folders, [], new LocalProbeService([], folders)), notes, shell, folders,
            new JsonSettingsStore(Path.Combine(root.FullName, "settings.json")));
    }

    public void Dispose() => root.Delete(true);

    [Fact]
    public async Task HistoryAndLocalFilter()
    {
        Directory.CreateDirectory(work + "/a/b");
        File.WriteAllText(work + "/Alpha.txt", "");
        File.WriteAllText(work + "/web.url", "[InternetShortcut]\r\nURL=https://example.com/");
        await notes.UpsertNoteAsync(work + "/Alpha.txt", AtlasItemType.File, "Memo", []);
        await vm.NavigateAsync(work);
        var label = vm.Entries.Single(x => x.DisplayName == "Alpha.txt").FileTypeLabel!;
        foreach (var term in new[] { "ALPHA", "memo", label, "EXAMPLE.COM" })
        {
            vm.FolderFilterText = term;
            Assert.Equal(term == "EXAMPLE.COM" ? "web.url" : "Alpha.txt", Assert.Single(vm.Entries).DisplayName);
        }
        vm.CopyPathCommand.Execute(null);
        Assert.Equal(work.Replace('/', '\\'), shell.Text);
        vm.SelectedEntry = vm.Entries.Single();
        vm.CopyPathCommand.Execute(null);
        Assert.Equal((work + "/web.url").Replace('/', '\\'), shell.Text);
        await vm.NavigateAsync(work + "/a");
        Assert.False(vm.HasFolderFilter);
        await vm.NavigateAsync(work + "/a/b");
        await vm.RefreshCommand.ExecuteAsync();
        await vm.GoBackCommand.ExecuteAsync();
        Assert.Equal(work + "/a", vm.CurrentPath);
        await vm.GoBackCommand.ExecuteAsync();
        Assert.False(vm.CanGoBack);
        await vm.GoForwardCommand.ExecuteAsync();
        Assert.Equal(work + "/a", vm.CurrentPath);
        Assert.True(vm.CanGoForward);
        await vm.NavigateAsync(work);
        Assert.False(vm.CanGoForward);
    }

    [Fact]
    public async Task RenamePreservesIdentityAndDescendants()
    {
        await vm.NavigateAsync(work);
        Assert.True(await vm.CreateFolderAsync("a_%"));
        Assert.Equal("a_%", vm.SelectedEntry?.DisplayName);
        Assert.False(await vm.CreateFolderAsync("a_%"));
        var old = work + "/a_%";
        File.WriteAllText(old + "/x.txt", "x");
        await notes.UpsertNoteAsync(old, AtlasItemType.Folder, "parent", []);
        var child = await notes.UpsertNoteAsync(old + "/x.txt", AtlasItemType.File, "child", ["tag"]);
        await notes.SaveAiRecordAsync(old + "/x.txt", AtlasItemType.File, AiSourceMode.ManualPaste, "", "", "", "ai");
        Assert.True(await vm.RenameSelectedAsync("new"));
        Assert.True(await vm.RenameSelectedAsync("NEW"));
        Assert.Equal("NEW", vm.SelectedEntry?.DisplayName);
        Assert.Equal("parent", (await notes.GetNoteByPathAsync(work + "/NEW"))?.NoteText);
        var path = work + "/NEW/x.txt";
        Assert.Equal(path, (await notes.GetNoteByPathAsync(path))?.NormalizedPath);
        await vm.NavigateAsync(work + "/NEW");
        vm.SelectedEntry = Assert.Single(vm.Entries);
        Assert.True(await vm.RenameSelectedAsync("y.txt"));
        var dest = work + "/NEW/y.txt";
        Assert.True(File.Exists(dest));
        Assert.Null(await notes.GetNoteByPathAsync(path));
        Assert.Equal(child!.ItemId, (await notes.GetNoteByPathAsync(dest))?.ItemId);
        Assert.Equal("ai", (await notes.GetAiRecordByPathAsync(dest))?.ResponseText);
        await notes.UpsertNoteAsync(path, AtlasItemType.File, "other", []);
        Assert.False(await vm.RenameSelectedAsync("x.txt"));
        Assert.True(File.Exists(dest));
        Assert.Equal("other", (await notes.GetNoteByPathAsync(path))?.NoteText);
    }

    [Fact]
    public async Task BlocksUnsafeOperations()
    {
        foreach (var name in new[] { "", " ", ".", "..", "a.", " a", "a ", "a/b", "a\\b", "a:b", "a*", "\u0001", "CON.txt", "prn", "aux", "nul", "COM1", "lpt9.txt" })
            await Assert.ThrowsAnyAsync<ArgumentException>(() => service.CreateFolderAsync(work, name));
        var software = Path.Combine(root.FullName, "software");
        foreach (var path in new[] { software, notes.DataDirectory, Path.GetPathRoot(work)! })
            await Assert.ThrowsAsync<UnauthorizedAccessException>(() => service.CreateFolderAsync(path, Guid.NewGuid().ToString()));
        File.WriteAllText(work + "/x.txt", "");
        await vm.NavigateAsync(work);
        var item = Assert.Single(vm.Entries).Snapshot;
        foreach (var blocked in new[] { item with { Metadata = new(0x400) }, item with { Metadata = new(0x400000) },
            item with { IsMissing = true }, item with { Zone = BrowseZone.SystemSoftware } })
            await Assert.ThrowsAsync<UnauthorizedAccessException>(() => service.RenameItemAsync(blocked, "y.txt"));
        Assert.True(File.Exists(work + "/x.txt"));
    }

    [Fact]
    public async Task DescendantConflictLeavesBothTreesIntact()
    {
        await notes.UpsertNoteAsync(work + "/before/x", AtlasItemType.File, "source", []);
        await notes.SaveAiRecordAsync(work + "/after/x", AtlasItemType.File, AiSourceMode.ManualPaste, "", "", "", "target");
        await Assert.ThrowsAsync<InvalidOperationException>(() =>
            notes.RelocatePathPrefixAsync(work + "/before", work + "/after", true));
        Assert.Equal("source", (await notes.GetNoteByPathAsync(work + "/before/x"))?.NoteText);
        Assert.Equal("target", (await notes.GetAiRecordByPathAsync(work + "/after/x"))?.ResponseText);
    }

    [Fact]
    public async Task CannotRenameAncestorOfDataDirectory()
    {
        var parent = Directory.CreateDirectory(work + "/parent");
        var data = parent.CreateSubdirectory("data");
        var guarded = new FileOrganizationService(notes, new Dictionary<string, string>(), data.FullName);
        await vm.NavigateAsync(work);
        await Assert.ThrowsAsync<UnauthorizedAccessException>(() =>
            guarded.RenameItemAsync(Assert.Single(vm.Entries).Snapshot, "renamed"));
    }

    private sealed class Shell : IPlatformShellService
    {
        public string? Text;
        public void CopyText(string text) => Text = text;
        public string? PickFolder() => null;
        public string? PickFile() => null;
        public void OpenInExplorer(string path, bool selectFile = false) { }
        public void OpenSource(string url) { }
    }
}
