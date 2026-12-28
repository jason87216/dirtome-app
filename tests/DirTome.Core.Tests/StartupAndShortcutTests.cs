using System.Text;
using Microsoft.Data.Sqlite;
using DirTome.App.Services;
using DirTome.App.ViewModels;
using DirTome.Core.Ai;
using DirTome.Core.Probe;
using DirTome.Core.Rules;
using DirTome.Core.Services;
using DirTome.Core.Settings;
using DirTome.Core.Storage;
using DirTome.Core.Win32;

namespace DirTome.Core.Tests;

public sealed class StartupAndShortcutTests : IDisposable
{
    private readonly string _root = Directory.CreateTempSubdirectory("DirTome-shortcut-").FullName;

    public void Dispose()
    {
        SqliteConnection.ClearAllPools();
        if (Directory.Exists(_root)) Directory.Delete(_root, recursive: true);
    }

    private sealed class DummyShell : IPlatformShellService
    {
        public string? PickFolder() => null;
        public string? PickFile() => null;
        public void OpenInExplorer(string path, bool selectFile = false) { }
        public void OpenSource(string url) { }
    }

    [Fact]
    public async Task InitializePrefersLocalAppDataOverDownloadsWhenAvailable()
    {
        var downloads = Directory.CreateDirectory(Path.Combine(_root, "Downloads")).FullName;
        var local = Directory.CreateDirectory(Path.Combine(_root, "AppData", "Local")).FullName;
        var folders = new Dictionary<string, string>
        {
            ["Downloads"] = WindowsPathHelper.NormalizePath(downloads)!,
            ["LocalAppData"] = WindowsPathHelper.NormalizePath(local)!
        };
        var dbPath = Path.Combine(_root, "notes.db");
        var repo = new SqliteNoteRepository(dbPath);
        var store = new JsonSettingsStore(Path.Combine(_root, "settings.json"));
        var browser = new FolderBrowserService(repo, folders, [], new LocalProbeService([], folders));
        var vm = new MainViewModel(browser, repo, new DummyShell(), folders, store, new InMemorySecretStore(), repo);

        await vm.InitializeAsync();

        Assert.Equal(AtlasView.Folder, vm.CurrentView);
        Assert.Equal(WindowsPathHelper.NormalizePath(local), vm.CurrentPath);
        Assert.Equal(BrowseZone.SystemSoftware, vm.Zone);
    }

    [Fact]
    public void ParsesWebAndGameUrlShortcutsAndStripsSensitiveQueryTokens()
    {
        var webUrl = Path.Combine(_root, "Docs.url");
        File.WriteAllText(webUrl, "[InternetShortcut]\r\nURL=https://docs.example.com/private/doc?token=secret123#frag\r\n", Encoding.UTF8);
        var meta = Win32FileMetadata.Read(webUrl)!.Value;

        var web = ShortcutInspector.TryInspect(webUrl, meta);
        Assert.NotNull(web);
        Assert.Equal(ShortcutKind.WebUrl, web!.Kind);
        Assert.Equal("docs.example.com", web.TargetDisplay);
        Assert.DoesNotContain("secret123", web.Summary, StringComparison.OrdinalIgnoreCase);
        Assert.DoesNotContain("secret123", web.Detail, StringComparison.OrdinalIgnoreCase);
        Assert.DoesNotContain("secret123", web.TargetDisplay, StringComparison.OrdinalIgnoreCase);

        var steamUrl = Path.Combine(_root, "EldenRing.url");
        File.WriteAllText(steamUrl, "[InternetShortcut]\r\nURL=steam://rungameid/1245620\r\n", Encoding.UTF8);
        var steam = ShortcutInspector.TryInspect(steamUrl, Win32FileMetadata.Read(steamUrl)!.Value);
        Assert.NotNull(steam);
        Assert.Equal(ShortcutKind.GameLauncher, steam!.Kind);
        Assert.Contains("Steam", steam.Summary);
        Assert.False(steam.IsTargetMissing);
    }

    [Fact]
    public void ParsesBinaryLnkForLocalFolderFileProgramAndBrokenTarget()
    {
        var targetFolder = Directory.CreateDirectory(Path.Combine(_root, "MyProject")).FullName;
        var targetFile = Path.Combine(_root, "report.pdf");
        File.WriteAllBytes(targetFile, [1, 2, 3]);
        var targetExe = Path.Combine(_root, "MyTool.exe");
        File.WriteAllBytes(targetExe, [0x4D, 0x5A]);
        var missingPath = Path.Combine(_root, "GoneApp.exe");

        var folderLnk = Path.Combine(_root, "Project.lnk");
        File.WriteAllBytes(folderLnk, BuildSyntheticLnk(targetFolder, description: "專案資料夾捷徑"));
        var folderInfo = ShortcutInspector.TryInspect(folderLnk, Win32FileMetadata.Read(folderLnk)!.Value);
        Assert.NotNull(folderInfo);
        Assert.Equal(ShortcutKind.Folder, folderInfo!.Kind);
        Assert.False(folderInfo.IsTargetMissing);
        Assert.Contains("MyProject", folderInfo.Summary);
        Assert.Equal("專案資料夾捷徑", folderInfo.Description);

        var fileLnk = Path.Combine(_root, "Report.lnk");
        File.WriteAllBytes(fileLnk, BuildSyntheticLnk(targetFile));
        var fileInfo = ShortcutInspector.TryInspect(fileLnk, Win32FileMetadata.Read(fileLnk)!.Value);
        Assert.NotNull(fileInfo);
        Assert.Equal(ShortcutKind.File, fileInfo!.Kind);
        Assert.False(fileInfo.IsTargetMissing);
        Assert.Contains("report.pdf", fileInfo.Summary);

        var progLnk = Path.Combine(_root, "MyTool.lnk");
        File.WriteAllBytes(progLnk, BuildSyntheticLnk(targetExe));
        var progInfo = ShortcutInspector.TryInspect(progLnk, Win32FileMetadata.Read(progLnk)!.Value);
        Assert.NotNull(progInfo);
        Assert.Equal(ShortcutKind.Program, progInfo!.Kind);
        Assert.False(progInfo.IsTargetMissing);
        Assert.Contains("MyTool", progInfo.Summary);

        var brokenLnk = Path.Combine(_root, "OldTool.lnk");
        File.WriteAllBytes(brokenLnk, BuildSyntheticLnk(missingPath));
        var brokenInfo = ShortcutInspector.TryInspect(brokenLnk, Win32FileMetadata.Read(brokenLnk)!.Value);
        Assert.NotNull(brokenInfo);
        Assert.Equal(ShortcutKind.Broken, brokenInfo!.Kind);
        Assert.True(brokenInfo.IsTargetMissing);
    }

    [Fact]
    public void SkipsCloudPlaceholdersReparsePointsOversizedFilesAndUncTargets()
    {
        var urlFile = Path.Combine(_root, "Cloud.url");
        File.WriteAllText(urlFile, "[InternetShortcut]\r\nURL=https://example.com\r\n");

        // Simulated cloud placeholder & reparse point metadata must never be opened/parsed.
        const uint recallOnDataAccess = 0x00400000;
        const uint reparsePoint = 0x00000400;
        Assert.Null(ShortcutInspector.TryInspect(urlFile, new FileMetadata(recallOnDataAccess)));
        Assert.Null(ShortcutInspector.TryInspect(urlFile, new FileMetadata(reparsePoint)));

        // Oversized shortcut (> 64 KiB) is ignored.
        var big = Path.Combine(_root, "Huge.url");
        File.WriteAllBytes(big, new byte[70 * 1024]);
        Assert.Null(ShortcutInspector.TryInspect(big, Win32FileMetadata.Read(big)!.Value));

        // UNC target in .lnk must not probe network shares; returns safe generic shortcut info without marking broken via network I/O.
        var uncLnk = Path.Combine(_root, "NetShare.lnk");
        File.WriteAllBytes(uncLnk, BuildSyntheticLnk(@"\\nonexistent-server-xyz\share\app.exe"));
        var uncInfo = ShortcutInspector.TryInspect(uncLnk, Win32FileMetadata.Read(uncLnk)!.Value);
        Assert.NotNull(uncInfo);
        Assert.False(uncInfo!.IsTargetMissing);
    }

    [Fact]
    public async Task FolderBrowserPopulatesShortcutInfoWithoutChangingSafetyLight()
    {
        var desktop = Directory.CreateDirectory(Path.Combine(_root, "Desktop")).FullName;
        var lnk = Path.Combine(desktop, "Notes.url");
        File.WriteAllText(lnk, "[InternetShortcut]\r\nURL=https://github.com/jason87216/dirtome-desktop\r\n");
        var folders = new Dictionary<string, string>
        {
            ["Desktop"] = WindowsPathHelper.NormalizePath(desktop)!
        };
        var repo = new SqliteNoteRepository(Path.Combine(_root, "browser.db"));
        var browser = new FolderBrowserService(repo, folders, [], new LocalProbeService([], folders));
        var items = await browser.BrowseAsync(desktop);

        var snap = Assert.Single(items);
        Assert.Equal(SafetyLight.White, snap.Evaluation.Light);
        Assert.Equal("FILE_NO_RULE", snap.Evaluation.ReasonCode);
        Assert.NotNull(snap.Shortcut);
        Assert.Equal(ShortcutKind.WebUrl, snap.Shortcut!.Kind);
        Assert.Equal("github.com", snap.Shortcut.TargetDisplay);

        var entry = new AtlasEntryViewModel(snap);
        Assert.Equal(snap.Shortcut, entry.Shortcut);
    }

    [Fact]
    public async Task DownloadsOnlyRemainsStartupFolder()
    {
        var downloads = WindowsPathHelper.NormalizePath(Directory.CreateDirectory(Path.Combine(_root, "Downloads")).FullName)!;
        var folders = new Dictionary<string, string> { ["Downloads"] = downloads };
        var repo = new SqliteNoteRepository(Path.Combine(_root, "notes.db"));
        var browser = new FolderBrowserService(repo, folders, [], new LocalProbeService([], folders));
        var vm = new MainViewModel(browser, repo, new DummyShell(), folders,
            new JsonSettingsStore(Path.Combine(_root, "settings.json")), new InMemorySecretStore(), repo);
        await vm.InitializeAsync();
        Assert.Equal(AtlasView.Folder, vm.CurrentView);
        Assert.Equal(downloads, vm.CurrentPath);
    }

    [Theory]
    [InlineData(true)]
    [InlineData(false)]
    public void RealWindowsShortcut(bool folder)
    {
        // WScript.Shell uses the system ANSI codepage for TargetPath, so keep this real COM test ASCII for en-US CI runners.
        var target = Path.Combine(_root, folder ? "RealFolder" : "RealReport.txt");
        if (folder) Directory.CreateDirectory(target);
        else File.WriteAllText(target, "");
        var path = Path.Combine(_root, "real.lnk");
        if (!OperatingSystem.IsWindows()) throw new PlatformNotSupportedException();
        dynamic shell = Activator.CreateInstance(Type.GetTypeFromProgID("WScript.Shell", true)!)!;
        dynamic link = shell.CreateShortcut(path);
        link.TargetPath = target;
        link.Save();
        var result = ShortcutInspector.TryInspect(path, Win32FileMetadata.Read(path)!.Value);
        Assert.Equal(folder ? ShortcutKind.Folder : ShortcutKind.File, result?.Kind);
        Assert.Equal(target, result!.TargetDisplay, ignoreCase: true);
    }

    [Fact]
    public void UnicodeLnkSupportsNonAsciiPathsOnAnyWindowsLocale()
    {
        var target = Path.Combine(_root, "中文報表.txt");
        File.WriteAllText(target, "");
        var path = Path.Combine(_root, "unicode.lnk");
        File.WriteAllBytes(path, BuildSyntheticLnk(target, description: "中文說明"));
        var result = ShortcutInspector.TryInspect(path, Win32FileMetadata.Read(path)!.Value);
        Assert.Equal(ShortcutKind.File, result?.Kind);
        Assert.Equal(target, result!.TargetDisplay, ignoreCase: true);
        Assert.Equal("中文說明", result.Description);
    }

    [Theory]
    [InlineData("utf-8")]
    [InlineData("utf-16")]
    [InlineData("utf-16BE")]
    public void UrlExposesOnlyHost(string encoding)
    {
        var path = Path.Combine(_root, "web.URL");
        File.WriteAllText(path, "[iNternetShortcut]\r\nuRl=https://user:pass@example.com/secret?token=1#fragment",
            Encoding.GetEncoding(encoding));
        var result = ShortcutInspector.TryInspect(path, new FileMetadata(0));
        Assert.Equal("example.com", result?.TargetDisplay);
        foreach (var sensitive in new[] { "user", "pass", "secret", "token", "fragment" })
            Assert.DoesNotContain(sensitive, result!.ToString(), StringComparison.OrdinalIgnoreCase);
    }

    private ShortcutInfo? InspectBytes(byte[] bytes)
    {
        var path = Path.Combine(_root, "sample.lnk");
        File.WriteAllBytes(path, bytes);
        return ShortcutInspector.TryInspect(path, new FileMetadata(0));
    }

    private static byte[] Header(uint flags)
    {
        var header = BuildSyntheticLnk("unused")[..76];
        BitConverter.GetBytes(flags).CopyTo(header, 20);
        return header;
    }

    [Theory]
    [InlineData(true)]
    [InlineData(false)]
    public void EnvironmentBlockExpandsWindowsDirectory(bool unicode)
    {
        var block = new byte[788];
        BitConverter.GetBytes(block.Length).CopyTo(block, 0);
        BitConverter.GetBytes(0xA0000001u).CopyTo(block, 4);
        const string target = @"%SystemRoot%\System32\notepad.exe";
        (unicode ? Encoding.Unicode : Encoding.ASCII).GetBytes(target).CopyTo(block, unicode ? 268 : 8);
        var result = InspectBytes([.. Header(0x200), .. block, 0, 0, 0, 0]);
        Assert.Equal(Environment.ExpandEnvironmentVariables(target), result?.TargetDisplay, ignoreCase: true);
    }

    [Fact]
    public void IdListOnlyDoesNotReportMissing()
    {
        var apps = new Guid("4234d49b-0245-4df3-b780-3893943456e1").ToByteArray();
        var result = InspectBytes([.. Header(1), 22, 0, 20, 0, 31, 0, .. apps, 0, 0, 0, 0, 0, 0]);
        Assert.Equal(ShortcutKind.Program, result?.Kind);
        Assert.Null(result!.TargetDisplay);
        Assert.False(result.IsTargetMissing);
    }

    [Fact]
    public void RejectsTruncatedLinksAndInvalidLengths()
    {
        var valid = BuildSyntheticLnk(Path.Combine(_root, "abc.txt"), "描述");
        foreach (var length in new[] { 20, 75, 78, 99, valid.Length - 5, valid.Length - 1 })
            Assert.Null(InspectBytes(valid[..length]));
        Assert.Null(InspectBytes([.. Header(0), 255, 255, 255, 255]));
        Assert.Null(InspectBytes([.. Header(1), 255, 255]));
        Assert.Null(InspectBytes([.. Header(0x84), 255, 255, 0, 0, 0, 0]));
        foreach (var offset in new[] { 76, 80, 104, 108 })
        {
            var invalid = valid.ToArray();
            BitConverter.GetBytes(uint.MaxValue).CopyTo(invalid, offset);
            Assert.Null(InspectBytes(invalid));
        }
    }

    [Fact]
    public void RejectsOfflineAndDeviceSourceEvenWithOrdinaryMetadata()
    {
        var path = Path.Combine(_root, "offline.url");
        File.WriteAllText(path, "[InternetShortcut]\nURL=https://example.com");
        Assert.Null(ShortcutInspector.TryInspect(path, new FileMetadata(0x1000)));
        Assert.Null(ShortcutInspector.TryInspect(@"\\?\" + path, new FileMetadata(0)));
    }
    /// <summary>Builds a minimal valid MS-SHLLINK (.lnk) binary with LinkInfo (Unicode) and optional NAME_STRING.</summary>
    private static byte[] BuildSyntheticLnk(string localPath, string? description = null)
    {
        using var ms = new MemoryStream();
        using var bw = new BinaryWriter(ms, Encoding.UTF8, leaveOpen: true);

        // ShellLinkHeader (76 bytes)
        bw.Write(0x0000004Cu); // HeaderSize
        bw.Write(new Guid("00021401-0000-0000-C000-000000000046").ToByteArray());
        uint flags = 0x00000002u | 0x00000080u; // HasLinkInfo | IsUnicode
        if (description != null) flags |= 0x00000004u; // HasName
        bw.Write(flags);
        bw.Write(new byte[52]); // FileAttributes..ShowCommand + HotKey + Reserved

        // LinkInfo (with Unicode LocalBasePath)
        var pathAnsi = Encoding.ASCII.GetBytes(localPath + "\0");
        var pathUni = Encoding.Unicode.GetBytes(localPath + "\0");
        var suffixAnsi = new byte[] { 0 };
        var suffixUni = new byte[] { 0, 0 };
        // Minimal VolumeID (17 bytes: size=17, driveType=3, serial=0, labelOffset=16, label="\0")
        var volumeId = new byte[17];
        BitConverter.GetBytes(17u).CopyTo(volumeId, 0);
        BitConverter.GetBytes(3u).CopyTo(volumeId, 4);
        BitConverter.GetBytes(16u).CopyTo(volumeId, 12);

        const uint headerSize = 36u;
        uint volOffset = headerSize;
        uint localAnsiOffset = volOffset + (uint)volumeId.Length;
        uint suffixAnsiOffset = localAnsiOffset + (uint)pathAnsi.Length;
        uint localUniOffset = suffixAnsiOffset + (uint)suffixAnsi.Length;
        uint suffixUniOffset = localUniOffset + (uint)pathUni.Length;
        uint totalLinkInfo = suffixUniOffset + (uint)suffixUni.Length;

        bw.Write(totalLinkInfo);
        bw.Write(headerSize);
        bw.Write(0x00000001u); // VolumeIDAndLocalBasePath
        bw.Write(volOffset);
        bw.Write(localAnsiOffset);
        bw.Write(0u); // CommonNetworkRelativeLinkOffset
        bw.Write(suffixAnsiOffset);
        bw.Write(localUniOffset);
        bw.Write(suffixUniOffset);
        bw.Write(volumeId);
        bw.Write(pathAnsi);
        bw.Write(suffixAnsi);
        bw.Write(pathUni);
        bw.Write(suffixUni);

        // Optional StringData: NAME_STRING
        if (description != null)
        {
            bw.Write((ushort)description.Length);
            bw.Write(Encoding.Unicode.GetBytes(description));
        }

        // Terminal ExtraData block
        bw.Write(0u);
        bw.Flush();
        return ms.ToArray();
    }
}
