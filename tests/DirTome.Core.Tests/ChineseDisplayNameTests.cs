using DirTome.App.Services;
using DirTome.App.ViewModels;
using DirTome.Core.Ai;
using DirTome.Core.Localization;
using DirTome.Core.Probe;
using DirTome.Core.Rules;
using DirTome.Core.Services;
using DirTome.Core.Settings;
using DirTome.Core.Storage;
using DirTome.Core.Win32;
using Xunit;

namespace DirTome.Core.Tests;

[Collection("Localization")]
public sealed class ChineseDisplayNameTests : IDisposable
{
    private readonly string _root = Directory.CreateTempSubdirectory("DirTome-zhname-").FullName;

    public void Dispose()
    {
        AppLocale.Reset();
        Microsoft.Data.Sqlite.SqliteConnection.ClearAllPools();
        Directory.Delete(_root, recursive: true);
    }

    [Theory]
    [InlineData("Downloads", true, "下載", "下载")]
    [InlineData("downloads", true, "下載", "下载")]
    [InlineData("README.md", false, "讀我說明.md", "自述说明.md")]
    [InlineData("readme.MD", false, "讀我說明.MD", "自述说明.MD")]
    [InlineData("LICENSE", false, "授權條款", "许可证")]
    [InlineData(".gitignore", false, "Git 忽略清單", "Git 忽略列表")]
    [InlineData("setup.exe", false, "安裝程式.exe", "安装程序.exe")]
    public void MapsCommonNamesPerChineseLocale(string raw, bool isFolder, string zhTw, string zhCn)
    {
        Assert.Equal(zhTw, ChineseDisplayNameMapper.TryMap(raw, isFolder, locale: AppLocale.ZhTw));
        Assert.Equal(zhCn, ChineseDisplayNameMapper.TryMap(raw, isFolder, locale: AppLocale.ZhCn));
        Assert.Null(ChineseDisplayNameMapper.TryMap(raw, isFolder, locale: AppLocale.En));
        Assert.Equal(raw, ChineseDisplayNameMapper.MapOrKeep(raw, isFolder, locale: AppLocale.En));
    }

    [Fact]
    public void CoversEveryRequiredFolderName()
    {
        var names = ("Desktop|Downloads|Documents|Pictures|Music|Videos|Favorites|Links|Contacts|Saved Games|Searches|Users|Public|"
            + "Program Files|Program Files (x86)|ProgramData|AppData|Local|LocalLow|Roaming|Temp|Tmp|Cache|Caches|Logs|Log|Config|Configs|"
            + "Settings|Backup|Backups|Archive|Archives|Trash|Notes|Projects|Work|Personal|Assets|Images|Icons|Fonts|Themes|Plugins|"
            + "Extensions|Templates|Resources|Scripts|Tools|Docs|Documentation|Src|Source|Tests|Test|Build|Dist|Output|Out|Bin|Obj|Lib|"
            + "Libs|Packages|Modules|Saves|Screenshots|Recordings|Mods|Uploads|Shared|Common|Data|Database|Media|Audio|Video|Photos|"
            + "Wallpapers|Drivers|Updates|Installers|Portable|CrashDumps|Reports|Profiles|Sessions|Cookies|Bookmarks|History|"
            + "Start Menu|Startup|SendTo").Split('|');
        foreach (var locale in new[] { AppLocale.ZhTw, AppLocale.ZhCn })
            Assert.DoesNotContain(names, n => ChineseDisplayNameMapper.TryMap(n, true, locale: locale) is null);
    }

    [Fact]
    public void CoversEveryRequiredFileNameAndKeepsExtension()
    {
        var names = ("README.md|README.txt|README|LICENSE|LICENSE.txt|LICENSE.md|CHANGELOG.md|CONTRIBUTING.md|CODE_OF_CONDUCT.md|"
            + "SECURITY.md|NOTICE|AUTHORS|TODO.md|PLAN.md|HANDOFF.md|AGENTS.md|CLAUDE.md|SKILL.md|desktop.ini|thumbs.db|.DS_Store|"
            + ".gitignore|.gitattributes|.editorconfig|.env|.env.local|.env.example|settings.json|config.json|manifest.json|package.json|"
            + "package-lock.json|pnpm-lock.yaml|yarn.lock|tsconfig.json|Dockerfile|docker-compose.yml|docker-compose.yaml|Makefile|"
            + "CMakeLists.txt|requirements.txt|pyproject.toml|Cargo.toml|go.mod|index.html|robots.txt|favicon.ico|setup.exe|uninstall.exe").Split('|');
        foreach (var locale in new[] { AppLocale.ZhTw, AppLocale.ZhCn })
            foreach (var name in names)
            {
                var mapped = ChineseDisplayNameMapper.TryMap(name, false, locale: locale);
                Assert.True(mapped is not null, $"{locale}: {name}");
                // Dot files have no separate base name, so their whole name is translated.
                if (!name.StartsWith('.')) Assert.EndsWith(Path.GetExtension(name), mapped);
            }
    }

    [Fact]
    public void RuleNameWinsOnlyForFoldersWhenChineseAndDifferent()
    {
        Assert.Equal("瀏覽器快取", ChineseDisplayNameMapper.TryMap("Cache", true, "瀏覽器快取"));
        Assert.Equal("下載", ChineseDisplayNameMapper.TryMap("Downloads", true, "Download folder"));
        Assert.Null(ChineseDisplayNameMapper.TryMap("微信", true, "微信"));
        Assert.Equal("讀我說明.md", ChineseDisplayNameMapper.TryMap("README.md", false, "某軟體"));
        Assert.Null(ChineseDisplayNameMapper.TryMap("zzz-unknown", true));
        Assert.Null(ChineseDisplayNameMapper.TryMap("Downloads", false));
        Assert.Null(ChineseDisplayNameMapper.TryMap("  ", true, "中文"));
    }

    [Fact]
    public void EntryKeepsRealNameAndOnlyShownNameChanges()
    {
        var off = new AtlasEntryViewModel(Folder("Downloads"));
        Assert.Equal("Downloads", off.ShownName);
        Assert.Null(off.OriginalNameHint);

        var on = new AtlasEntryViewModel(Folder("Downloads"), showChineseDisplayNames: true);
        Assert.Equal("下載", on.ShownName);
        Assert.Equal("Downloads", on.OriginalNameHint);
        Assert.Equal("Downloads", on.DisplayName);
        Assert.Equal("C:/x/Downloads", on.Path);

        AppLocale.SetLanguage(AppLanguage.En);
        Assert.Equal("Downloads", on.ShownName);
        Assert.Null(on.OriginalNameHint);
    }

    [Fact]
    public void EntryUsesOwnRuleNameButNotOneInheritedFromParent()
    {
        var rule = new Rule("app", "subtree", null!, false, null!,
            new RuleText("某某軟體", "用途", "", "", "zh-TW"), [], "", false);
        var own = new AtlasEntryViewModel(Folder("vendor", rule), showChineseDisplayNames: true);
        Assert.Equal("某某軟體", own.ShownName);
        Assert.Equal("用途", own.Purpose);

        var child = new AtlasEntryViewModel(Folder("Logs", rule, inheritedFrom: "app"), showChineseDisplayNames: true);
        Assert.Equal("記錄檔", child.ShownName);
    }

    [Fact]
    public void SettingDefaultsOffPersistsAndAffectsEquality()
    {
        Assert.False(new AppSettings().ShowChineseDisplayNames);
        var on = new AppSettings { ShowChineseDisplayNames = true };
        Assert.NotEqual(new AppSettings(), on);
        var store = new JsonSettingsStore(Path.Combine(_root, "settings.json"));
        store.Save(on);
        Assert.Equal(on, store.Load());
    }

    [Fact]
    public async Task ToggleUpdatesItemsBreadcrumbsInspectorFilterAndSettingsWithoutReload()
    {
        var (vm, store, shell, target) = await OpenFolderAsync();
        var entry = vm.Entries.Single(e => e.DisplayName == "Downloads");
        vm.SelectedEntry = entry;
        Assert.True(vm.IsChineseDisplayNamesAvailable);
        Assert.False(vm.ShowChineseDisplayNames);
        Assert.Equal("Downloads", entry.ShownName);
        Assert.Equal("Projects", vm.Breadcrumbs[^1].Title);
        var changed = new List<string?>();
        vm.Inspector.PropertyChanged += (_, e) => changed.Add(e.PropertyName);

        vm.ToggleChineseDisplayNamesCommand.Execute(null);

        Assert.True(vm.ShowChineseDisplayNames);
        Assert.True(store.Load().ShowChineseDisplayNames);
        Assert.Same(entry, vm.Entries.Single(e => e.DisplayName == "Downloads"));
        Assert.Equal("下載", entry.ShownName);
        Assert.Equal("下載", vm.Inspector.ShownName);
        Assert.Equal("Downloads", vm.Inspector.OriginalNameHint);
        Assert.Contains("ShownName", changed);
        Assert.Contains("OriginalNameHint", changed);
        Assert.Equal("專案", vm.Breadcrumbs[^1].Title);
        Assert.Equal(target, vm.Breadcrumbs[^1].Path);
        Assert.Equal(target, vm.CurrentPath);
        vm.CopyPathCommand.Execute(null);
        Assert.Equal(entry.Path.Replace('/', '\\'), shell.Copied);

        vm.FolderFilterText = "下載";
        Assert.Equal(["Downloads"], vm.Entries.Select(e => e.DisplayName));
        vm.FolderFilterText = "downl";
        Assert.Equal(["Downloads"], vm.Entries.Select(e => e.DisplayName));

        vm.FolderFilterText = "讀我";
        Assert.Equal(["README.md"], vm.Entries.Select(e => e.DisplayName));
        vm.ShowChineseDisplayNames = false;
        Assert.Empty(vm.Entries);
        Assert.False(store.Load().ShowChineseDisplayNames);
        Assert.Equal("Projects", vm.Breadcrumbs[^1].Title);
    }

    [Fact]
    public async Task SettingsSaveAppliesToLoadedEntriesAndEnglishKeepsRealNames()
    {
        var (vm, _, _, _) = await OpenFolderAsync();
        vm.SelectedEntry = vm.Entries.Single(e => e.DisplayName == "Downloads");
        var settings = vm.CreateSettingsViewModel();
        Assert.False(settings.ShowChineseDisplayNames);
        settings.ShowChineseDisplayNames = true;
        Assert.True(settings.HasUnsavedChanges);

        vm.ApplyUpdatedSettings(new AppSettings { ShowChineseDisplayNames = true }, null);
        Assert.True(vm.ShowChineseDisplayNames);
        Assert.Equal("下載", vm.Inspector.ShownName);
        Assert.Equal("專案", vm.Breadcrumbs[^1].Title);

        vm.ApplyUpdatedSettings(new AppSettings { ShowChineseDisplayNames = true, Language = AppLanguage.En }, null);
        await vm.PendingRefresh;
        Assert.False(vm.IsChineseDisplayNamesAvailable);
        Assert.False(settings.IsChineseDisplayNamesAvailable);
        Assert.All(vm.Entries, e => Assert.Equal(e.DisplayName, e.ShownName));
        Assert.Equal("Projects", vm.Breadcrumbs[^1].Title);
    }

    private static AtlasItemSnapshot Folder(string name, Rule? rule = null, string? inheritedFrom = null) =>
        new($"C:/x/{name}", name, AtlasItemType.Folder, BrowseZone.PersonalClutter, null,
            new MatchEvaluation($"C:/x/{name}", SafetyLight.White, "NO_RULE", rule, inheritedFrom), null, null, false);

    [Fact]
    public void HasChineseRulesRequiresALoadedChineseRule()
    {
        Assert.False(Bundle().HasChineseRules);
        Assert.False(Bundle("en").HasChineseRules);
        Assert.True(Bundle("en", "zh-CN").HasChineseRules);
        Assert.True(Bundle("ZH-TW").HasChineseRules);
        Assert.False((Bundle("zh-TW") with { IsLoaded = false }).HasChineseRules);
    }

    [Theory]
    [InlineData(null)]
    [InlineData("en")]
    public async Task WithoutChineseRulesAliasesStayOffUntilTheyAreLoaded(string? locale)
    {
        var (vm, store, _, _) = await OpenFolderAsync(locale is null ? Bundle() : Bundle(locale),
            new AppSettings { ShowChineseDisplayNames = true });
        vm.SelectedEntry = vm.Entries.Single(e => e.DisplayName == "Downloads");
        var settings = vm.CreateSettingsViewModel();

        Assert.True(vm.ShowChineseDisplayNames);
        Assert.False(vm.HasChineseRulesBundle);
        Assert.False(vm.CanEnableChineseDisplayNames);
        Assert.False(vm.EffectiveShowChineseDisplayNames);
        Assert.False(settings.HasChineseRulesBundle);
        Assert.False(settings.CanEnableChineseDisplayNames);
        Assert.All(vm.Entries, e => Assert.Equal(e.DisplayName, e.ShownName));
        Assert.Equal("Downloads", vm.Inspector.ShownName);
        Assert.Equal("Projects", vm.Breadcrumbs[^1].Title);

        var changed = new List<string?>();
        vm.PropertyChanged += (_, e) => changed.Add(e.PropertyName);
        vm.ApplyUpdatedSettings(null, Bundle("zh-TW"));
        await vm.PendingRefresh;

        Assert.True(vm.HasChineseRulesBundle);
        Assert.True(vm.CanEnableChineseDisplayNames);
        Assert.Contains("CanEnableChineseDisplayNames", changed);
        Assert.Contains(vm.Entries, e => e.ShownName == "下載");
        Assert.Equal("下載", vm.Inspector.ShownName);
        Assert.Equal("專案", vm.Breadcrumbs[^1].Title);
        Assert.True(vm.CreateSettingsViewModel().CanEnableChineseDisplayNames);

        vm.ApplyUpdatedSettings(null, Bundle("en"));
        await vm.PendingRefresh;
        Assert.False(vm.EffectiveShowChineseDisplayNames);
        Assert.All(vm.Entries, e => Assert.Equal(e.DisplayName, e.ShownName));
        Assert.Equal("Projects", vm.Breadcrumbs[^1].Title);
        Assert.True(store.Load().ShowChineseDisplayNames);
    }

    // Rules that match no path: only their language matters here.
    private static RuleBundleLoadResult Bundle(params string[] locales) => new(
        locales.Select((locale, i) => new Rule($"r{i}", "self", new MatchSpec([], [], [], []), false,
            new Facts("unknown", "unknown", "unknown"), new RuleText("x", "", "", "", locale), [], "", false)).ToArray(),
        null, null, locales.Length > 0, null);

    private async Task<(MainViewModel, JsonSettingsStore, FakeShell, string)> OpenFolderAsync(
        RuleBundleLoadResult? rules = null, AppSettings? settings = null)
    {
        var projects = Path.Combine(_root, "Projects");
        Directory.CreateDirectory(Path.Combine(projects, "Downloads"));
        File.WriteAllText(Path.Combine(projects, "README.md"), "x");
        var folders = new Dictionary<string, string>();
        var repo = new SqliteNoteRepository(Path.Combine(_root, "data", "notes.db"));
        var store = new JsonSettingsStore(Path.Combine(_root, "settings.json"));
        var shell = new FakeShell();
        var browser = new FolderBrowserService(repo, folders, [], new LocalProbeService([], folders));
        if (settings != null) store.Save(settings);
        var vm = new MainViewModel(browser, repo, shell, folders, store, new NoSecrets(), repo, new NoAi(),
            ruleBundle: rules ?? Bundle("zh-TW"));
        var target = WindowsPathHelper.NormalizePath(projects)!;
        await vm.NavigateAsync(target);
        return (vm, store, shell, target);
    }

    private sealed class FakeShell : IPlatformShellService
    {
        public string? Copied { get; private set; }
        public string? PickFolder() => null;
        public string? PickFile() => null;
        public string? PickFile(string? filter) => null;
        public void OpenInExplorer(string path, bool selectFile = false) { }
        public void OpenFolder(string path) { }
        public void OpenSource(string url) { }
        public void CopyText(string text) => Copied = text;
    }

    private sealed class NoSecrets : ISecretStore
    {
        public string? GetSecret(string key) => null;
        public void SetSecret(string key, string secret) { }
        public void DeleteSecret(string key) { }
        public bool HasSecret(string key) => false;
    }

    private sealed class NoAi : IAiExplanationClient
    {
        public Task<string> AskAsync(AppSettings settings, string? apiKey, string prompt, CancellationToken token = default) =>
            Task.FromResult("ok");
        public Task<ConnectionTestResult> TestConnectionAsync(AppSettings settings, string? apiKey, CancellationToken token = default) =>
            Task.FromResult(new ConnectionTestResult(true, "ok", []));
    }
}
