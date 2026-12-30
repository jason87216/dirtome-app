using System.Globalization;
using System.IO.Compression;
using System.Reflection;
using System.Text;
using System.Text.Json;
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

[CollectionDefinition("Localization", DisableParallelization = true)]
public sealed class LocalizationCollection;

[Collection("Localization")]
public sealed class LocalizationTests : IDisposable
{
    private readonly string _root = Directory.CreateTempSubdirectory("DirTome-l10n-").FullName;
    private readonly List<string> _createdRuleFiles = [];

    public void Dispose()
    {
        AppLocale.Reset();
        foreach (var file in _createdRuleFiles) File.Delete(file);
        Microsoft.Data.Sqlite.SqliteConnection.ClearAllPools();
        Directory.Delete(_root, recursive: true);
    }

    [Fact]
    public void DefaultsToTraditionalChineseUntilLanguageIsSet()
    {
        AppLocale.Reset();
        Assert.Equal(AppLocale.ZhTw, AppLocale.Current);
        Assert.Equal(AppLanguage.ZhTw, AppLocale.CurrentLanguage);
        Assert.Equal("繁", AppLocale.Pick("繁", "简", "en"));
    }

    [Theory]
    [InlineData(AppLanguage.ZhTw, "en-US", "zh-TW")]
    [InlineData(AppLanguage.ZhCn, "en-US", "zh-CN")]
    [InlineData(AppLanguage.En, "zh-TW", "en")]
    [InlineData(AppLanguage.Auto, "zh-CN", "zh-CN")]
    [InlineData(AppLanguage.Auto, "zh-SG", "zh-CN")]
    [InlineData(AppLanguage.Auto, "zh-Hans", "zh-CN")]
    [InlineData(AppLanguage.Auto, "zh-TW", "zh-TW")]
    [InlineData(AppLanguage.Auto, "zh-HK", "zh-TW")]
    [InlineData(AppLanguage.Auto, "zh-MO", "zh-TW")]
    [InlineData(AppLanguage.Auto, "zh-Hant", "zh-TW")]
    [InlineData(AppLanguage.Auto, "en-US", "en")]
    [InlineData(AppLanguage.Auto, "ja-JP", "en")]
    public void ResolvesLanguage(AppLanguage language, string culture, string expected) =>
        Assert.Equal(expected, AppLocale.Resolve(language, CultureInfo.GetCultureInfo(culture)));

    [Theory]
    [InlineData(AppLanguage.ZhTw, "zh-TW", "zh-TW", false)]
    [InlineData(AppLanguage.ZhCn, "zh-CN", "zh-TW", false)]
    [InlineData(AppLanguage.En, "en", "en", true)]
    public void SetLanguageDrivesPickAndRuleLocale(AppLanguage language, string current, string ruleLocale, bool english)
    {
        Assert.Equal(current, AppLocale.SetLanguage(language));
        Assert.Equal(language, AppLocale.CurrentLanguage);
        Assert.Equal(ruleLocale, AppLocale.PreferredRuleLocale);
        Assert.Equal(english, AppLocale.IsEnglish);
        Assert.Equal(current, AppLocale.Pick("zh-TW", "zh-CN", "en"));
    }

    [Fact]
    public void SettingsPersistLanguageAndOldFilesBecomeAuto()
    {
        var path = Path.Combine(_root, "settings.json");
        var store = new JsonSettingsStore(path);
        Assert.Equal(AppLanguage.Auto, new AppSettings().Language);
        Assert.NotEqual(new AppSettings(), new AppSettings { Language = AppLanguage.En });

        store.Save(new() { Language = AppLanguage.ZhCn });
        Assert.Contains("\"ZhCn\"", File.ReadAllText(path));
        Assert.Equal(new AppSettings { Language = AppLanguage.ZhCn }, store.Load());

        File.WriteAllText(path, """{"ShowHiddenFiles":true}""");
        var old = store.Load();
        Assert.Equal(AppLanguage.Auto, old.Language);
        Assert.True(old.ShowHiddenFiles);
    }

    [Theory]
    [InlineData("zh-TW", "rules.windows.zh-TW.v1.json.gz")]
    [InlineData("zh-CN", "rules.windows.zh-CN.v1.json.gz")]
    [InlineData("en", "rules.windows.en.v1.json.gz")]
    [InlineData("../evil", "rules.windows.zh-TW.v1.json.gz")]
    public void RuleFileNamesAreWhitelisted(string locale, string expected) =>
        Assert.Equal(expected, RuleBundleLoader.FileNameForLocale(locale));

    [Fact]
    public void LoaderFallsBackToTraditionalChineseThenPrefersRequestedLocale()
    {
        WriteDefaultRules("zh-TW");
        var hasUserEnglish = File.Exists(Path.Combine(Environment.GetFolderPath(
            Environment.SpecialFolder.LocalApplicationData), "DirTome", "rules", RuleBundleLoader.FileNameForLocale("en")));
        if (!hasUserEnglish && !File.Exists(AppRulePath("en")))
        {
            var fallback = RuleBundleLoader.LoadDefaultWithInfo(locale: "en");
            Assert.True(fallback.IsLoaded);
            Assert.Equal(RuleBundleLoader.FileName, Path.GetFileName(fallback.SourcePath));
        }

        WriteDefaultRules("en");
        var english = RuleBundleLoader.LoadDefaultWithInfo(locale: "en");
        Assert.Equal(RuleBundleLoader.FileNameForLocale("en"), Path.GetFileName(english.SourcePath));

        AppLocale.SetLanguage(AppLanguage.En);
        Assert.Equal(RuleBundleLoader.FileNameForLocale("en"),
            Path.GetFileName(RuleBundleLoader.LoadDefaultWithInfo().SourcePath));
    }

    [Theory]
    [InlineData("en", "en")]
    [InlineData("zh-CN", "zh-CN")]
    [InlineData("zh-CN", "zh-TW")]
    public async Task UpdaterInstallsTheTargetLocaleBundle(string target, string published)
    {
        var file = RuleBundleLoader.FileNameForLocale(published);
        var raw = JsonSerializer.SerializeToUtf8Bytes(new
        {
            schema = 1, revision = 2, platform = "windows", locale = published, rules = Array.Empty<object>()
        });
        using var handler = new ReleaseHandler(published, file, raw);
        var directory = Path.Combine(_root, "rules");
        var updater = new RuleBundleUpdater(new RuleUpdateOptions
        {
            Ed25519PublicKey = ReleaseHandler.PublicKey, TargetRulesDirectory = directory, TargetLocale = target
        }, handler);

        var result = await updater.UpdateAsync(1);

        Assert.Equal(RuleUpdateStatus.Updated, result.Status);
        Assert.Equal(Path.Combine(directory, file), result.InstalledPath);
        Assert.Equal(2, RuleBundleLoader.LoadDefaultWithInfo(result.InstalledPath).Revision);
    }

    [Theory]
    [InlineData(AppLanguage.ZhCn, "视频文件（MP4）", "快捷方式")]
    [InlineData(AppLanguage.En, "Video file (MP4)", "Shortcut")]
    public void FileTypesAreLocalized(AppLanguage language, string video, string shortcut)
    {
        AppLocale.SetLanguage(language);
        Assert.Equal(video, FileTypeClassifier.Classify("a.mp4").Label);
        Assert.Equal(shortcut, FileTypeClassifier.Classify("a.lnk").Label);
    }

    [Theory]
    [InlineData(AppLanguage.ZhTw, "網頁捷徑")]
    [InlineData(AppLanguage.ZhCn, "网页快捷方式")]
    [InlineData(AppLanguage.En, "Web shortcut")]
    public void ShortcutTitlesAreLocalized(AppLanguage language, string expected)
    {
        var path = Path.Combine(_root, "site.url");
        File.WriteAllText(path, "[InternetShortcut]\r\nURL=https://example.com/a\r\n");
        AppLocale.SetLanguage(language);
        var info = ShortcutInspector.TryInspect(path, Win32FileMetadata.Read(path)!.Value);
        Assert.StartsWith(expected, info!.Summary);
    }

    [Theory]
    [InlineData(AppLanguage.ZhCn, "简体中文", "灯号")]
    [InlineData(AppLanguage.En, "English", "Light: Red")]
    public void AiPromptsAskForTheCurrentLanguage(AppLanguage language, string expected, string lightLine)
    {
        AppLocale.SetLanguage(language);
        var item = new AtlasItemSnapshot("D:/data", "data", AtlasItemType.Folder, BrowseZone.PersonalClutter,
            new FileMetadata(0), new("D:/data", SafetyLight.White, "FILE_NO_RULE"), null, null, false);
        var prompt = new DeidentifiedPromptBuilder(new Dictionary<string, string>())
            .Build(item, false, 0, out _, includeLightSuggestion: true);
        Assert.Contains(expected, prompt);
        Assert.Contains(lightLine, prompt);

        var entry = new FolderTreeExportItem(1, "a", "a", "D:/data/a", AtlasItemType.Folder, "a", 1, false, false, null);
        var export = new FolderTreeExportResult("D:/data", "{Root}", [entry], false, 0, 0, 0, 0, "");
        var batch = FolderTreeExporter.BuildBatchPrompt(export, [entry], 1, 1);
        Assert.Contains(expected, batch);
        Assert.Contains(language == AppLanguage.En ? "[1] [folder] a" : "[1] [文件夹] a", batch);
    }

    [Theory]
    [InlineData("灯号：红", SafetyLight.Red)]
    [InlineData("Light: Green", SafetyLight.Green)]
    [InlineData("Safety light: yellow", SafetyLight.Yellow)]
    [InlineData("燈號：白", SafetyLight.White)]
    public void LightLinesParseInAllLanguages(string line, SafetyLight expected)
    {
        AiLightParser.ExtractFromResponse("text\n" + line, out var light);
        Assert.Equal(expected, light);
    }

    [Theory]
    [InlineData("[資料夾] templates")]
    [InlineData("[文件夹] templates")]
    [InlineData("[folder] templates")]
    public async Task BatchImportAcceptsLocalizedKindPrefixes(string path)
    {
        Directory.CreateDirectory(Path.Combine(_root, "data", "templates"));
        var repo = new SqliteNoteRepository(Path.Combine(_root, "notes.db"));
        var json = JsonSerializer.Serialize(new { items = new[] { new { path, summary = "s" } } });
        var preview = await new BatchAiImportService().PreviewImportAsync(
            Path.Combine(_root, "data"), json, null, repo);
        var item = Assert.Single(preview.Items);
        Assert.Equal(BatchAiImportStatus.ReadyNew, item.Status);
        Assert.EndsWith("/templates", item.TargetNormalizedPath);
    }

    [Theory]
    [InlineData(AppLanguage.ZhCn, "下载", "选择文件夹", "重要")]
    [InlineData(AppLanguage.En, "Downloads", "Choose folder", "Important")]
    public async Task SwitchingLanguageRelabelsTheMainViewAndRaisesAnEvent(
        AppLanguage language, string downloads, string pick, string tag)
    {
        var dir = Directory.CreateDirectory(Path.Combine(_root, "dl")).FullName;
        var folders = new Dictionary<string, string> { ["Downloads"] = dir };
        var repo = new SqliteNoteRepository(Path.Combine(_root, "notes.db"));
        var store = new JsonSettingsStore(Path.Combine(_root, "settings.json"));
        var browser = new FolderBrowserService(repo, folders, [], new LocalProbeService([], folders));
        var vm = new MainViewModel(browser, repo, new Shell(), folders, store, new InMemorySecretStore(), repo);
        await vm.InitializeAsync();
        var current = vm.CurrentPath;
        var raised = new List<AppLanguage>();
        vm.LanguageChanged += (_, value) => raised.Add(value);

        var settings = vm.CreateSettingsViewModel();
        settings.Language = language;
        Assert.True(settings.HasUnsavedChanges);
        await settings.SaveCommand.ExecuteAsync();
        await vm.PendingRefresh;

        Assert.Equal([language], raised);
        Assert.Equal(language, store.Load().Language);
        Assert.Equal(AppLocale.Resolve(language), AppLocale.Current);
        Assert.Equal(downloads, vm.Hotspots[0].Title);
        Assert.Equal(downloads, vm.PersonalHotspots[0].Title);
        Assert.Equal(pick, vm.Hotspots[^1].Title);
        Assert.Contains(tag, vm.Inspector.CommonTags);
        Assert.Equal(current, vm.CurrentPath);
    }

    private static string AppRulePath(string locale) =>
        Path.Combine(AppContext.BaseDirectory, "rules", RuleBundleLoader.FileNameForLocale(locale));

    private void WriteDefaultRules(string locale)
    {
        var path = AppRulePath(locale);
        if (File.Exists(path)) return;
        Directory.CreateDirectory(Path.GetDirectoryName(path)!);
        using (var gzip = new GZipStream(File.Create(path), CompressionLevel.Fastest))
            gzip.Write(Encoding.UTF8.GetBytes(
                $$"""{"schema":1,"revision":1,"platform":"windows","locale":"{{locale}}","rules":[]}"""));
        _createdRuleFiles.Add(path);
    }

    private sealed class Shell : IPlatformShellService
    {
        public string? PickFolder() => null;
        public string? PickFile() => null;
        public void OpenInExplorer(string path, bool selectFile) => throw new NotSupportedException();
        public void OpenSource(string url) => throw new NotSupportedException();
    }

    // Reuses the RFC 8032 test signer from RuleBundleUpdaterTests.
    private sealed class ReleaseHandler : HttpMessageHandler
    {
        public static string PublicKey => (string)typeof(RuleBundleUpdaterTests)
            .GetField("PublicKey", BindingFlags.NonPublic | BindingFlags.Static)!.GetValue(null)!;

        private readonly Dictionary<string, byte[]> _assets = [];

        public ReleaseHandler(string locale, string file, byte[] raw)
        {
            using var stream = new MemoryStream();
            using (var gzip = new GZipStream(stream, CompressionLevel.Fastest)) gzip.Write(raw);
            var bundle = stream.ToArray();
            var manifest = JsonSerializer.SerializeToUtf8Bytes(new
            {
                manifest_schema = 1, schema = 1, revision = 2, min_app_version = "0.1.0",
                artifacts = new[] { new
                {
                    platform = "windows", locale, file, gzip_bytes = bundle.Length, raw_bytes = raw.Length,
                    sha256 = Convert.ToHexString(System.Security.Cryptography.SHA256.HashData(bundle)).ToLowerInvariant()
                } }
            });
            _assets["manifest.json"] = manifest;
            _assets["manifest.json.sig"] = (byte[])typeof(RuleBundleUpdaterTests)
                .GetMethod("Sign", BindingFlags.NonPublic | BindingFlags.Static)!.Invoke(null, [manifest])!;
            _assets[file] = bundle;
        }

        protected override Task<HttpResponseMessage> SendAsync(HttpRequestMessage request, CancellationToken cancellationToken)
        {
            var url = request.RequestUri!;
            var data = url.Host == "api.github.com"
                ? JsonSerializer.SerializeToUtf8Bytes(new
                {
                    assets = _assets.Keys.Select(name => new { name, browser_download_url = $"https://github.com/{name}" })
                })
                : _assets[url.Segments.Last()];
            return Task.FromResult(new HttpResponseMessage(System.Net.HttpStatusCode.OK) { Content = new ByteArrayContent(data) });
        }
    }
}
