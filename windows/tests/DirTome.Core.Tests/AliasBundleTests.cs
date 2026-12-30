using System.IO.Compression;
using System.Net;
using System.Numerics;
using System.Security.Cryptography;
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

[Collection("Localization")]
public sealed class AliasBundleTests : IDisposable
{
    private const string PublicKey = "d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a";
    private readonly string _root = Directory.CreateTempSubdirectory("DirTome-alias-").FullName;

    public void Dispose()
    {
        ChineseDisplayNameMapper.ResetAliasPacks();
        AppLocale.Reset();
        Microsoft.Data.Sqlite.SqliteConnection.ClearAllPools();
        Directory.Delete(_root, recursive: true);
    }

    [Theory]
    [InlineData("zh-TW", "aliases.zh-TW.v1.json.gz")]
    [InlineData("zh-CN", "aliases.zh-CN.v1.json.gz")]
    [InlineData("en", null)]
    [InlineData("../evil", null)]
    [InlineData("", null)]
    public void FileNameForLocaleIsStrictlyWhitelisted(string locale, string? expected) =>
        Assert.Equal(expected, AliasBundleLoader.FileNameForLocale(locale));

    [Fact]
    public void ParsesValidGzipBundleCaseInsensitivelyAndRejectsInvalidSchema()
    {
        var raw = JsonSerializer.Serialize(new
        {
            schema = 1,
            kind = "aliases",
            revision = 12,
            locale = "zh-TW",
            folders = new Dictionary<string, string>
            {
                [".aws"] = "AWS 設定",
                ["MySpecialFolder"] = "特別資料夾",
                ["   "] = "忽略空白鍵"
            },
            files = new Dictionary<string, string>
            {
                [".dockerignore"] = "Docker 忽略清單",
                ["Custom.MD"] = "自訂說明.md"
            }
        });
        var path = WriteGzip("aliases.zh-TW.v1.json.gz", raw);

        var loaded = AliasBundleLoader.LoadFile(path);
        Assert.True(loaded.IsLoaded);
        Assert.Equal("zh-TW", loaded.Locale);
        Assert.Equal(12, loaded.Revision);
        Assert.Equal(2, loaded.Folders.Count);
        Assert.Equal(2, loaded.Files.Count);
        Assert.Equal(4, loaded.TotalCount);
        Assert.Equal("AWS 設定", loaded.Folders[".AWS"]);
        Assert.Equal("Docker 忽略清單", loaded.Files[".DOCKERIGNORE"]);

        var badKind = WriteGzip("bad-kind.json.gz", """{"schema":1,"kind":"rules","revision":1,"locale":"zh-TW","folders":{},"files":{}}""");
        Assert.False(AliasBundleLoader.LoadFile(badKind).IsLoaded);

        var badSchema = WriteGzip("bad-schema.json.gz", """{"schema":2,"kind":"aliases","revision":1,"locale":"zh-TW","folders":{},"files":{}}""");
        Assert.False(AliasBundleLoader.LoadFile(badSchema).IsLoaded);

        var badLocale = WriteGzip("bad-locale.json.gz", """{"schema":1,"kind":"aliases","revision":1,"locale":"en","folders":{},"files":{}}""");
        Assert.False(AliasBundleLoader.LoadFile(badLocale).IsLoaded);
    }

    [Fact]
    public void ExternalAliasPackOverridesBuiltInTableWhileOwnRuleNameStillWins()
    {
        var tw = AliasBundleLoader.LoadFile(WriteGzip("aliases.zh-TW.v1.json.gz", JsonSerializer.Serialize(new
        {
            schema = 1,
            kind = "aliases",
            revision = 12,
            locale = "zh-TW",
            folders = new Dictionary<string, string>
            {
                [".aws"] = "AWS 設定",
                ["Downloads"] = "我的下載匣"
            },
            files = new Dictionary<string, string>
            {
                [".dockerignore"] = "Docker 忽略清單",
                ["README.md"] = "說明檔.md"
            }
        })));
        var cn = AliasBundleLoader.LoadFile(WriteGzip("aliases.zh-CN.v1.json.gz", JsonSerializer.Serialize(new
        {
            schema = 1,
            kind = "aliases",
            revision = 12,
            locale = "zh-CN",
            folders = new Dictionary<string, string>
            {
                [".aws"] = "AWS 配置"
            },
            files = new Dictionary<string, string>
            {
                [".dockerignore"] = "Docker 忽略列表"
            }
        })));

        ChineseDisplayNameMapper.SetAliasPacks(tw, cn);

        Assert.True(ChineseDisplayNameMapper.HasLoadedAliasPack(AppLocale.ZhTw));
        Assert.True(ChineseDisplayNameMapper.HasLoadedAliasPack(AppLocale.ZhCn));
        Assert.False(ChineseDisplayNameMapper.HasLoadedAliasPack(AppLocale.En));

        // External pack adds names not in the built-in minimal table and overrides built-in wording.
        Assert.Equal("AWS 設定", ChineseDisplayNameMapper.TryMap(".aws", true, locale: AppLocale.ZhTw));
        Assert.Equal("AWS 配置", ChineseDisplayNameMapper.TryMap(".aws", true, locale: AppLocale.ZhCn));
        Assert.Equal("我的下載匣", ChineseDisplayNameMapper.TryMap("Downloads", true, locale: AppLocale.ZhTw));
        Assert.Equal("Docker 忽略清單", ChineseDisplayNameMapper.TryMap(".dockerignore", false, locale: AppLocale.ZhTw));
        Assert.Equal("Docker 忽略列表", ChineseDisplayNameMapper.TryMap(".dockerignore", false, locale: AppLocale.ZhCn));
        // Extension casing from disk is preserved.
        Assert.Equal("說明檔.MD", ChineseDisplayNameMapper.TryMap("README.MD", false, locale: AppLocale.ZhTw));
        // Specific Chinese rule name still wins over generic alias pack.
        Assert.Equal("專屬軟體資料", ChineseDisplayNameMapper.TryMap(".aws", true, ruleName: "專屬軟體資料", locale: AppLocale.ZhTw));
        // English never shows Chinese aliases.
        Assert.Null(ChineseDisplayNameMapper.TryMap(".aws", true, locale: AppLocale.En));
    }

    [Fact]
    public void LoadDefaultWithInfoFindsLocaleSpecificPackFromExtraDirectory()
    {
        var dir = Directory.CreateDirectory(Path.Combine(_root, "rules")).FullName;
        WriteGzip(Path.Combine(dir, "aliases.zh-TW.v1.json.gz"),
            """{"schema":1,"kind":"aliases","revision":12,"locale":"zh-TW","folders":{".agents":"AI 代理設定"},"files":{}}""");
        WriteGzip(Path.Combine(dir, "aliases.zh-CN.v1.json.gz"),
            """{"schema":1,"kind":"aliases","revision":12,"locale":"zh-CN","folders":{".agents":"AI 代理配置"},"files":{}}""");

        var tw = AliasBundleLoader.LoadDefaultWithInfo(AppLocale.ZhTw, [dir]);
        var cn = AliasBundleLoader.LoadDefaultWithInfo(AppLocale.ZhCn, [dir]);

        Assert.True(tw.IsLoaded);
        Assert.Equal("AI 代理設定", tw.Folders[".agents"]);
        Assert.True(cn.IsLoaded);
        Assert.Equal("AI 代理配置", cn.Folders[".agents"]);
    }

    [Fact]
    public async Task UpdaterDownloadsAndVerifiesAliasPacksAlongsideRulesAndBackfillsMissingAliases()
    {
        var targetDir = Path.Combine(_root, "install-rules");
        var ruleGz = GzipBytes("""{"schema":1,"platform":"windows","locale":"zh-TW","revision":12,"rules":[]}""", out var ruleRaw);
        var aliasTwGz = GzipBytes("""{"schema":1,"kind":"aliases","revision":12,"locale":"zh-TW","folders":{".aws":"AWS 設定"},"files":{}}""", out var aliasTwRaw);
        var aliasCnGz = GzipBytes("""{"schema":1,"kind":"aliases","revision":12,"locale":"zh-CN","folders":{".aws":"AWS 配置"},"files":{}}""", out var aliasCnRaw);

        var manifestBytes = Encoding.UTF8.GetBytes(JsonSerializer.Serialize(new
        {
            manifest_schema = 1,
            schema = 1,
            revision = 12,
            min_app_version = "0.1.0",
            artifacts = new object[]
            {
                new { platform = "windows", locale = "zh-TW", file = "rules.windows.zh-TW.v1.json.gz", gzip_bytes = ruleGz.Length, raw_bytes = ruleRaw, sha256 = Sha256Hex(ruleGz) },
                new { kind = "aliases", platform = "common", locale = "zh-TW", file = "aliases.zh-TW.v1.json.gz", gzip_bytes = aliasTwGz.Length, raw_bytes = aliasTwRaw, sha256 = Sha256Hex(aliasTwGz) },
                new { kind = "aliases", platform = "common", locale = "zh-CN", file = "aliases.zh-CN.v1.json.gz", gzip_bytes = aliasCnGz.Length, raw_bytes = aliasCnRaw, sha256 = Sha256Hex(aliasCnGz) }
            }
        }));
        var signature = Sign(manifestBytes);
        var releaseJson = Encoding.UTF8.GetBytes(JsonSerializer.Serialize(new
        {
            assets = new object[]
            {
                new { name = "manifest.json", browser_download_url = "https://github.com/test/manifest.json" },
                new { name = "manifest.json.sig", browser_download_url = "https://github.com/test/manifest.json.sig" },
                new { name = "rules.windows.zh-TW.v1.json.gz", browser_download_url = "https://github.com/test/rules.windows.zh-TW.v1.json.gz" },
                new { name = "aliases.zh-TW.v1.json.gz", browser_download_url = "https://github.com/test/aliases.zh-TW.v1.json.gz" },
                new { name = "aliases.zh-CN.v1.json.gz", browser_download_url = "https://github.com/test/aliases.zh-CN.v1.json.gz" }
            }
        }));

        var handler = new StubHttpHandler(new Dictionary<string, byte[]>
        {
            ["https://api.github.com/repos/jason87216/dirtome/releases/latest"] = releaseJson,
            ["https://github.com/test/manifest.json"] = manifestBytes,
            ["https://github.com/test/manifest.json.sig"] = signature,
            ["https://github.com/test/rules.windows.zh-TW.v1.json.gz"] = ruleGz,
            ["https://github.com/test/aliases.zh-TW.v1.json.gz"] = aliasTwGz,
            ["https://github.com/test/aliases.zh-CN.v1.json.gz"] = aliasCnGz
        });

        var updater = new RuleBundleUpdater(new RuleUpdateOptions
        {
            Ed25519PublicKey = PublicKey,
            CurrentAppVersion = new Version(0, 2, 6),
            TargetRulesDirectory = targetDir,
            TargetLocale = AppLocale.ZhTw
        }, handler);

        var first = await updater.UpdateAsync(currentRevision: 10);
        Assert.Equal(RuleUpdateStatus.Updated, first.Status);
        Assert.True(File.Exists(Path.Combine(targetDir, "rules.windows.zh-TW.v1.json.gz")));
        Assert.True(File.Exists(Path.Combine(targetDir, "aliases.zh-TW.v1.json.gz")));
        Assert.True(File.Exists(Path.Combine(targetDir, "aliases.zh-CN.v1.json.gz")));

        // Deleting local alias packs while rules are already at rev 12 should still backfill them.
        File.Delete(Path.Combine(targetDir, "aliases.zh-TW.v1.json.gz"));
        File.Delete(Path.Combine(targetDir, "aliases.zh-CN.v1.json.gz"));

        var backfill = await updater.UpdateAsync(currentRevision: 12);
        Assert.True(backfill.Succeeded);
        Assert.True(File.Exists(Path.Combine(targetDir, "aliases.zh-TW.v1.json.gz")));
        Assert.True(File.Exists(Path.Combine(targetDir, "aliases.zh-CN.v1.json.gz")));
    }

    [Fact]
    public async Task UpdaterRejectsTamperedAliasPackWithoutLeavingFileOnDisk()
    {
        var targetDir = Path.Combine(_root, "tampered-rules");
        var ruleGz = GzipBytes("""{"schema":1,"platform":"windows","locale":"zh-TW","revision":12,"rules":[]}""", out var ruleRaw);
        var aliasTwGz = GzipBytes("""{"schema":1,"kind":"aliases","revision":12,"locale":"zh-TW","folders":{".aws":"AWS 設定"},"files":{}}""", out var aliasTwRaw);
        var tamperedGz = GzipBytes("""{"schema":1,"kind":"aliases","revision":12,"locale":"zh-TW","folders":{".aws":"被竄改"},"files":{}}""", out _);

        var manifestBytes = Encoding.UTF8.GetBytes(JsonSerializer.Serialize(new
        {
            manifest_schema = 1,
            schema = 1,
            revision = 12,
            min_app_version = "0.1.0",
            artifacts = new object[]
            {
                new { platform = "windows", locale = "zh-TW", file = "rules.windows.zh-TW.v1.json.gz", gzip_bytes = ruleGz.Length, raw_bytes = ruleRaw, sha256 = Sha256Hex(ruleGz) },
                new { kind = "aliases", platform = "common", locale = "zh-TW", file = "aliases.zh-TW.v1.json.gz", gzip_bytes = aliasTwGz.Length, raw_bytes = aliasTwRaw, sha256 = Sha256Hex(aliasTwGz) }
            }
        }));
        var signature = Sign(manifestBytes);
        var releaseJson = Encoding.UTF8.GetBytes(JsonSerializer.Serialize(new
        {
            assets = new object[]
            {
                new { name = "manifest.json", browser_download_url = "https://github.com/test/manifest.json" },
                new { name = "manifest.json.sig", browser_download_url = "https://github.com/test/manifest.json.sig" },
                new { name = "rules.windows.zh-TW.v1.json.gz", browser_download_url = "https://github.com/test/rules.windows.zh-TW.v1.json.gz" },
                new { name = "aliases.zh-TW.v1.json.gz", browser_download_url = "https://github.com/test/aliases.zh-TW.v1.json.gz" }
            }
        }));

        var handler = new StubHttpHandler(new Dictionary<string, byte[]>
        {
            ["https://api.github.com/repos/jason87216/dirtome/releases/latest"] = releaseJson,
            ["https://github.com/test/manifest.json"] = manifestBytes,
            ["https://github.com/test/manifest.json.sig"] = signature,
            ["https://github.com/test/rules.windows.zh-TW.v1.json.gz"] = ruleGz,
            ["https://github.com/test/aliases.zh-TW.v1.json.gz"] = tamperedGz
        });

        var updater = new RuleBundleUpdater(new RuleUpdateOptions
        {
            Ed25519PublicKey = PublicKey,
            CurrentAppVersion = new Version(0, 2, 6),
            TargetRulesDirectory = targetDir,
            TargetLocale = AppLocale.ZhTw
        }, handler);

        var result = await updater.UpdateAsync(currentRevision: 10);
        Assert.Equal(RuleUpdateStatus.IntegrityCheckFailed, result.Status);
        Assert.True(result.ShouldReloadLocalBundles);
        Assert.True(File.Exists(Path.Combine(targetDir, "rules.windows.zh-TW.v1.json.gz")));
        Assert.False(File.Exists(Path.Combine(targetDir, "aliases.zh-TW.v1.json.gz")));

        // An outdated/corrupted alias pack on disk at the same rules revision is repaired by SHA-256 mismatch.
        File.WriteAllBytes(Path.Combine(targetDir, "aliases.zh-TW.v1.json.gz"), tamperedGz);
        var fixedHandler = new StubHttpHandler(new Dictionary<string, byte[]>
        {
            ["https://api.github.com/repos/jason87216/dirtome/releases/latest"] = releaseJson,
            ["https://github.com/test/manifest.json"] = manifestBytes,
            ["https://github.com/test/manifest.json.sig"] = signature,
            ["https://github.com/test/rules.windows.zh-TW.v1.json.gz"] = ruleGz,
            ["https://github.com/test/aliases.zh-TW.v1.json.gz"] = aliasTwGz
        });
        var retryUpdater = new RuleBundleUpdater(new RuleUpdateOptions
        {
            Ed25519PublicKey = PublicKey,
            CurrentAppVersion = new Version(0, 2, 6),
            TargetRulesDirectory = targetDir,
            TargetLocale = AppLocale.ZhTw
        }, fixedHandler);
        var repaired = await retryUpdater.UpdateAsync(currentRevision: 12);
        Assert.Equal(RuleUpdateStatus.Updated, repaired.Status);
        Assert.Equal("AWS 設定", AliasBundleLoader.LoadFile(Path.Combine(targetDir, "aliases.zh-TW.v1.json.gz")).Folders[".aws"]);
    }

    [Fact]
    public void SettingsAndMainViewModelExposeAliasPackStatusAndAllowFunModeWhenAliasPackLoaded()
    {
        var tw = AliasBundleLoader.LoadFile(WriteGzip("aliases.zh-TW.v1.json.gz",
            """{"schema":1,"kind":"aliases","revision":12,"locale":"zh-TW","folders":{".aws":"AWS 設定"},"files":{".dockerignore":"Docker 忽略清單"}}"""));
        ChineseDisplayNameMapper.SetAliasPacks(tw, null);

        var enRules = new RuleBundleLoadResult([], null, 12, true, null);
        var repo = new SqliteNoteRepository(Path.Combine(_root, "data", "notes.db"));
        var store = new JsonSettingsStore(Path.Combine(_root, "settings.json"));
        var folders = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
        var browser = new FolderBrowserService(repo, folders, enRules.Rules, new LocalProbeService([], folders));
        var main = new MainViewModel(browser, repo, new NoopShell(), folders, store, new FakeSecrets(), repo, new FakeAi(), enRules, new AppSettings());

        Assert.True(main.HasChineseAliasPack);
        Assert.True(main.CanEnableChineseDisplayNames);

        var settings = main.CreateSettingsViewModel();
        Assert.True(settings.HasChineseAliasPack);
        Assert.Equal(2, settings.AliasPackCount);
        Assert.Equal(12, settings.AliasPackRevision);
        Assert.True(settings.CanEnableChineseDisplayNames);
    }

    private string WriteGzip(string nameOrPath, string json)
    {
        var path = Path.IsPathFullyQualified(nameOrPath) ? nameOrPath : Path.Combine(_root, nameOrPath);
        File.WriteAllBytes(path, GzipBytes(json, out _));
        return path;
    }

    private static byte[] GzipBytes(string json, out int rawBytes)
    {
        var utf8 = Encoding.UTF8.GetBytes(json);
        rawBytes = utf8.Length;
        using var ms = new MemoryStream();
        using (var gz = new GZipStream(ms, CompressionLevel.SmallestSize, leaveOpen: true))
            gz.Write(utf8, 0, utf8.Length);
        return ms.ToArray();
    }

    private static string Sha256Hex(byte[] bytes) => Convert.ToHexString(SHA256.HashData(bytes)).ToLowerInvariant();

    // RFC 8032 §7.1 Test 1 public example seed (test-only).
    private static readonly BigInteger P = (BigInteger.One << 255) - 19;
    private static readonly BigInteger L = (BigInteger.One << 252) + BigInteger.Parse("27742317777372353535851937790883648493");
    private static readonly BigInteger D = Mod(-121665 * Inv(121666));
    private static readonly (BigInteger X, BigInteger Y) Base = (
        BigInteger.Parse("15112221349535400772501151409588531511454012693041857206046113283949847762202"),
        BigInteger.Parse("46316835694926478169428394003475163141307993866256225615783033603165251855960"));

    private static byte[] Sign(byte[] message)
    {
        var seed = Convert.FromHexString("9d61b19deffd5a60ba844af492ec2cc44449c5697b326919703bac031cae7f60");
        var h = SHA512.HashData(seed);
        h[0] &= 248; h[31] &= 127; h[31] |= 64;
        var a = new BigInteger(h.AsSpan(0, 32), isUnsigned: true);
        var pub = EncodePoint(Mul(Base, a));
        var r = new BigInteger(SHA512.HashData([.. h.AsSpan(32, 32), .. message]), isUnsigned: true) % L;
        var R = EncodePoint(Mul(Base, r));
        var k = new BigInteger(SHA512.HashData([.. R, .. pub, .. message]), isUnsigned: true) % L;
        var s = (r + k * a) % L;
        var sig = new byte[64];
        R.CopyTo(sig, 0);
        s.ToByteArray(isUnsigned: true).CopyTo(sig, 32);
        return sig;
    }

    private static BigInteger Mod(BigInteger v) => ((v % P) + P) % P;
    private static BigInteger Inv(BigInteger v) => BigInteger.ModPow(Mod(v), P - 2, P);

    private static (BigInteger X, BigInteger Y) Add((BigInteger X, BigInteger Y) a, (BigInteger X, BigInteger Y) b)
    {
        var t = Mod(D * a.X * b.X * a.Y * b.Y);
        var x = Mod((a.X * b.Y + b.X * a.Y) * Inv(1 + t));
        var y = Mod((a.Y * b.Y + a.X * b.X) * Inv(1 - t));
        return (x, y);
    }

    private static (BigInteger X, BigInteger Y) Mul((BigInteger X, BigInteger Y) p, BigInteger s)
    {
        var r = (BigInteger.Zero, BigInteger.One);
        for (var cur = p; s > 0; s >>= 1, cur = Add(cur, cur))
            if (!s.IsEven) r = Add(r, cur);
        return r;
    }

    private static byte[] EncodePoint((BigInteger X, BigInteger Y) p)
    {
        var bytes = new byte[32];
        p.Y.ToByteArray(isUnsigned: true).CopyTo(bytes, 0);
        if (!p.X.IsEven) bytes[31] |= 0x80;
        return bytes;
    }

    private sealed class StubHttpHandler(Dictionary<string, byte[]> responses) : HttpMessageHandler
    {
        protected override Task<HttpResponseMessage> SendAsync(HttpRequestMessage request, CancellationToken cancellationToken)
        {
            var url = request.RequestUri!.AbsoluteUri;
            if (!responses.TryGetValue(url, out var data))
                return Task.FromResult(new HttpResponseMessage(HttpStatusCode.NotFound));
            return Task.FromResult(new HttpResponseMessage(HttpStatusCode.OK) { Content = new ByteArrayContent(data) });
        }
    }

    private sealed class NoopShell : IPlatformShellService
    {
        public string? PickFolder() => null;
        public string? PickFile() => null;
        public string? PickFile(string? filter) => null;
        public void OpenInExplorer(string path, bool selectFile = false) { }
        public void OpenFolder(string path) { }
        public void OpenSource(string url) { }
        public void CopyText(string text) { }
    }

    private sealed class FakeSecrets : ISecretStore
    {
        public string? GetSecret(string key) => null;
        public void SetSecret(string key, string value) { }
        public void DeleteSecret(string key) { }
        public bool HasSecret(string key) => false;
    }

    private sealed class FakeAi : IAiExplanationClient
    {
        public Task<string> AskAsync(AppSettings s, string? key, string prompt, CancellationToken ct = default) =>
            Task.FromResult("ok");
        public Task<ConnectionTestResult> TestConnectionAsync(AppSettings s, string? key, CancellationToken ct = default) =>
            Task.FromResult(new ConnectionTestResult(true, "ok", []));
    }
}
