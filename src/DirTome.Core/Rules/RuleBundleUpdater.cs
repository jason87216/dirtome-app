using System.Buffers.Binary;
using System.Net;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using DirTome.Core.Win32;
using DirTome.Core.Localization;

namespace DirTome.Core.Rules;

public interface IRuleBundleUpdater
{
    Task<RuleUpdateResult> UpdateAsync(int? currentRevision, CancellationToken cancellationToken = default);
}

public enum RuleUpdateStatus
{
    Updated, AlreadyUpToDate, NotConfigured, MissingSignature, InvalidSignature,
    IntegrityCheckFailed, AppVersionTooOld, NetworkError, InvalidManifest, FileSystemError
}

public sealed record RuleUpdateResult(RuleUpdateStatus Status, string Message,
    int? RemoteRevision = null, string? InstalledPath = null)
{
    public bool Succeeded => Status is RuleUpdateStatus.Updated or RuleUpdateStatus.AlreadyUpToDate;
    public bool InstalledNewBundle => Status == RuleUpdateStatus.Updated;
}

public sealed record RuleUpdateOptions
{
    public const string OfficialPublicKey = "6232a9747ba814b8a15b8e4d55b2f222c1b712a679164da39860a086f57acb07";

    public string LatestReleaseApiUrl { get; init; } = "https://api.github.com/repos/jason87216/dirtome/releases/latest";
    public string? Ed25519PublicKey { get; init; } = OfficialPublicKey;
    public Version CurrentAppVersion { get; init; } = new(0, 1, 0);
    public string? TargetRulesDirectory { get; init; }
    public string TargetLocale { get; init; } = "zh-TW";
    public IReadOnlyCollection<string>? AllowedDownloadHosts { get; init; }
}

public sealed class RuleBundleUpdater : IRuleBundleUpdater
{
    private const int JsonLimit = 1024 * 1024, GzipLimit = 8 * JsonLimit, RawLimit = 64 * JsonLimit;
    private const string ManifestName = "manifest.json", SignatureName = ManifestName + ".sig";
    private static readonly string[] DefaultHosts =
    [
        "github.com", "api.github.com", "objects.githubusercontent.com",
        "release-assets.githubusercontent.com", "raw.githubusercontent.com"
    ];
    private static readonly HttpMessageHandler Transport = new HttpClientHandler
    {
        AllowAutoRedirect = false, UseCookies = false
    };
    private readonly RuleUpdateOptions _options;
    private readonly HttpMessageHandler _handler;

    public RuleBundleUpdater(RuleUpdateOptions? options = null) : this(options, Transport) { }

    internal RuleBundleUpdater(RuleUpdateOptions? options, HttpMessageHandler handler)
    {
        _options = options ?? new();
        _handler = handler;
    }

    public async Task<RuleUpdateResult> UpdateAsync(int? currentRevision, CancellationToken cancellationToken = default)
    {
        if (!Ed25519Verifier.TryParsePublicKey(_options.Ed25519PublicKey, out var key)
            || !Ed25519Verifier.IsValidPublicKey(key))
            return new(RuleUpdateStatus.NotConfigured, AppLocale.Pick("這個版本尚未設定驗證規則來源的公鑰，已暫停線上更新。", "此版本尚未设置验证规则来源的公钥，已暂停在线更新。", "This version has no key to verify rule sources, so online updates are paused."));

        using var timeout = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken);
        timeout.CancelAfter(TimeSpan.FromMinutes(2));
        var token = timeout.Token;
        using var client = new HttpClient(_handler, disposeHandler: false);
        int? revision = null;
        try
        {
            var api = TrustedUri(_options.LatestReleaseApiUrl);
            var release = await DownloadAsync(client, api, JsonLimit, token, api: true).ConfigureAwait(false);
            var assets = ReadAssets(release);
            if (!assets.TryGetValue(SignatureName, out var signatureUrl))
                return new(RuleUpdateStatus.MissingSignature, AppLocale.Pick("這次發布缺少簽章，已停止更新。", "本次发布缺少签名，已停止更新。", "This release has no signature, so the update was stopped."));
            if (!assets.TryGetValue(ManifestName, out var manifestUrl)
                || !TargetLocales().Any(l => assets.ContainsKey(RuleBundleLoader.FileNameForLocale(l))))
                return InvalidManifest();

            var bytes = await DownloadAsync(client, manifestUrl, JsonLimit, token).ConfigureAwait(false);
            var signed = await DownloadAsync(client, signatureUrl, 1024, token).ConfigureAwait(false);
            if (!Ed25519Verifier.TryParseSignature(signed, out var signature)
                || !Ed25519Verifier.Verify(key, bytes, signature))
                return new(RuleUpdateStatus.InvalidSignature, AppLocale.Pick("無法確認這份規則的來源，已停止更新。", "无法确认这份规则的来源，已停止更新。", "The source of these rules could not be verified, so the update was stopped."));

            using var manifest = JsonDocument.Parse(bytes);
            var root = manifest.RootElement;
            if (Number(root, "manifest_schema") != 1 || Number(root, "schema") != 1
                || Number(root, "revision") <= 0) return InvalidManifest();
            revision = Number(root, "revision");
            if (!Version.TryParse(Text(root, "min_app_version"), out var minimum) || minimum > _options.CurrentAppVersion)
                return new(RuleUpdateStatus.AppVersionTooOld, AppLocale.Pick("請先更新 DirTome，再更新規則。", "请先更新 DirTome，再更新规则。", "Update DirTome first, then update the rules."), revision);
            if (revision <= currentRevision) return UpToDate(revision.Value, currentRevision.Value);

            var artifact = ReadArtifact(root);
            if (!assets.TryGetValue(artifact.FileName, out var bundleUrl)) return InvalidManifest();
            return await InstallAsync(client, bundleUrl, artifact, revision.Value, token).ConfigureAwait(false);
        }
        catch (OperationCanceledException) when (cancellationToken.IsCancellationRequested) { throw; }
        catch (Exception ex) when (ex is HttpRequestException or IOException or OperationCanceledException)
        {
            return new(RuleUpdateStatus.NetworkError, AppLocale.Pick("無法下載規則，請確認網路連線後再試。", "无法下载规则，请确认网络连接后再试。", "Could not download the rules. Check your connection and try again."), revision);
        }
        catch (InvalidDataException) when (revision.HasValue) { return IntegrityFailure(revision); }
        catch (Exception ex) when (ex is JsonException or InvalidDataException or UriFormatException or InvalidOperationException)
        {
            return InvalidManifest();
        }
    }

    private static RuleUpdateResult InvalidManifest() =>
        new(RuleUpdateStatus.InvalidManifest, AppLocale.Pick("更新資料不完整或下載位置不受信任，已停止更新。", "更新数据不完整或下载位置不受信任，已停止更新。", "The update data is incomplete or comes from an untrusted location, so the update was stopped."));

    private static RuleUpdateResult IntegrityFailure(int? revision) =>
        new(RuleUpdateStatus.IntegrityCheckFailed, AppLocale.Pick("下載的規則與發布資料不符或無法讀取，已保留原有規則。", "下载的规则与发布数据不符或无法读取，已保留原有规则。", "The downloaded rules do not match the release or cannot be read. Your current rules were kept."), revision);

    // 訊息顯示使用者手上的版號；本機可能比線上發布的還新。
    private static RuleUpdateResult UpToDate(int revision, int current) =>
        new(RuleUpdateStatus.AlreadyUpToDate, AppLocale.Pick($"目前已是最新規則（v1-rev{current}）。", $"当前已是最新规则（v1-rev{current}）。", $"Rules are already up to date (v1-rev{current})."), revision);

    private Dictionary<string, Uri> ReadAssets(byte[] release)
    {
        using var json = JsonDocument.Parse(release);
        var result = new Dictionary<string, Uri>(StringComparer.Ordinal);
        foreach (var asset in Items(json.RootElement, "assets"))
        {
            var name = Text(asset, "name");
            if ((name is not (ManifestName or SignatureName) && !TargetLocales().Any(l => name == RuleBundleLoader.FileNameForLocale(l)))) continue;
            if (!result.TryAdd(name, TrustedUri(Text(asset, "browser_download_url")))) throw new JsonException();
        }
        return result;
    }

    private sealed record Artifact(int Compressed, int Raw, string Hash, string FileName);

    // Releases that do not publish Simplified Chinese rules still update the Traditional Chinese ones.
    private string[] TargetLocales() => _options.TargetLocale == AppLocale.ZhCn
        ? [AppLocale.ZhCn, AppLocale.ZhTw] : [_options.TargetLocale];

    private Artifact ReadArtifact(JsonElement root)
    {
        JsonElement? match = null;
        var fileName = "";
        foreach (var locale in TargetLocales())
        {
            var expected = $"rules.windows.{locale}.v1.json.gz";
            foreach (var item in Items(root, "artifacts"))
            {
                if (Text(item, "platform") != "windows" || Text(item, "locale") != locale
                    || Text(item, "file") != expected
                    || RuleBundleLoader.FileNameForLocale(locale) != expected) continue;
                if (match.HasValue) throw new JsonException();
                (match, fileName) = (item, expected);
            }
            if (match.HasValue) break;
        }
        var artifact = match ?? throw new JsonException();
        var compressed = Number(artifact, "gzip_bytes");
        var raw = Number(artifact, "raw_bytes");
        if (compressed is <= 0 or > GzipLimit || raw is <= 0 or > RawLimit) throw new InvalidDataException();
        return new(compressed, raw, Text(artifact, "sha256"), fileName);
    }

    private static JsonElement Required(JsonElement element, string name)
    {
        if (element.ValueKind != JsonValueKind.Object || !element.TryGetProperty(name, out var value)
            || element.EnumerateObject().Count(p => p.NameEquals(name)) != 1) throw new JsonException();
        return value;
    }

    private static string Text(JsonElement obj, string name) =>
        Required(obj, name) is { ValueKind: JsonValueKind.String } value ? value.GetString()! : throw new JsonException();

    private static int Number(JsonElement obj, string name) =>
        Required(obj, name) is { ValueKind: JsonValueKind.Number } value && value.TryGetInt32(out var n) ? n : throw new JsonException();

    private static JsonElement.ArrayEnumerator Items(JsonElement obj, string name) =>
        Required(obj, name) is { ValueKind: JsonValueKind.Array } value ? value.EnumerateArray() : throw new JsonException();

    private Uri TrustedUri(string url)
    {
        if (!Uri.TryCreate(url, UriKind.Absolute, out var uri) || uri.Scheme != Uri.UriSchemeHttps
            || uri.UserInfo.Length != 0 || !(_options.AllowedDownloadHosts ?? DefaultHosts)
                .Contains(uri.IdnHost, StringComparer.OrdinalIgnoreCase)) throw new JsonException();
        return uri;
    }

    private async Task<byte[]> DownloadAsync(HttpClient client, Uri url, int limit, CancellationToken token, bool api = false)
    {
        using var output = new MemoryStream();
        await DownloadToAsync(client, url, output, limit, token, api).ConfigureAwait(false);
        return output.ToArray();
    }

    private async Task DownloadToAsync(HttpClient client, Uri url, Stream output, int limit, CancellationToken token, bool api = false)
    {
        // GitHub release assets redirect to signed URLs. Check each hop before making the request.
        for (var redirects = 0; redirects <= 5; redirects++)
        {
            using var request = new HttpRequestMessage(HttpMethod.Get, url);
            request.Headers.UserAgent.ParseAdd("DirTome-Desktop");
            if (api) request.Headers.Accept.ParseAdd("application/vnd.github+json");
            using var response = await client.SendAsync(request, HttpCompletionOption.ResponseHeadersRead, token)
                .ConfigureAwait(false);
            if (response.StatusCode is HttpStatusCode.MovedPermanently or HttpStatusCode.Found or HttpStatusCode.SeeOther
                or HttpStatusCode.TemporaryRedirect or HttpStatusCode.PermanentRedirect)
            {
                var location = response.Headers.Location ?? throw new HttpRequestException();
                url = TrustedUri(new Uri(url, location).AbsoluteUri);
                continue;
            }
            response.EnsureSuccessStatusCode();
            if (response.Content.Headers.ContentLength > limit) throw new InvalidDataException();
            using var input = await response.Content.ReadAsStreamAsync(token).ConfigureAwait(false);
            var buffer = new byte[Math.Min(64 * 1024, limit + 1)];
            while (true)
            {
                var count = Math.Min(buffer.Length, limit - (int)output.Position + 1);
                int read;
                try { read = await input.ReadAsync(buffer.AsMemory(0, count), token).ConfigureAwait(false); }
                catch (IOException ex) { throw new HttpRequestException(AppLocale.Pick("下載中斷。", "下载中断。", "The download was interrupted."), ex); }
                if (read == 0) return;
                if (output.Position + read > limit) throw new InvalidDataException();
                await output.WriteAsync(buffer.AsMemory(0, read), token).ConfigureAwait(false);
            }
        }
        throw new HttpRequestException();
    }

    private async Task<RuleUpdateResult> InstallAsync(HttpClient client, Uri url, Artifact artifact, int revision,
        CancellationToken token)
    {
        string? temporary = null;
        FolderIdentity? stagedId = null;
        try
        {
            var directory = _options.TargetRulesDirectory ?? Path.Combine(
                Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "DirTome", "rules");
            if (!Path.IsPathFullyQualified(directory)) throw new IOException();
            directory = Path.TrimEndingDirectorySeparator(Path.GetFullPath(directory));
            var target = Path.Combine(directory, artifact.FileName);
            Win32FileMetadata.EnsureNoReparseOrCloud(directory);
            Win32FileMetadata.EnsureNoReparseOrCloud(target);
            Directory.CreateDirectory(directory);
            var directoryId = Win32FileMetadata.TryGetFolderIdentity(directory) ?? throw new IOException();
            var path = Path.Combine(directory, Path.GetRandomFileName());
            Win32FileMetadata.EnsureNoReparseOrCloud(path);
            await using (var file = new FileStream(path, FileMode.CreateNew, FileAccess.Write, FileShare.None,
                bufferSize: 65536, useAsync: true))
            {
                temporary = path;
                stagedId = Win32FileMetadata.TryGetHandleIdentity(file.SafeFileHandle) ?? throw new IOException();
                await DownloadToAsync(client, url, file, artifact.Compressed, token).ConfigureAwait(false);
            }

            var result = InstallStaged(directory, directoryId, path, stagedId.Value, target, artifact, revision, token);
            if (result.InstalledNewBundle) temporary = null;
            return result;
        }
        catch (Exception ex) when (ex is IOException or UnauthorizedAccessException or ArgumentException or NotSupportedException)
        {
            return new(RuleUpdateStatus.FileSystemError, AppLocale.Pick("無法儲存規則，請確認資料夾可寫入且有足夠空間。", "无法保存规则，请确认文件夹可写入且空间充足。", "Could not save the rules. Check that the folder is writable and has enough space."), revision);
        }
        finally
        {
            if (temporary != null)
            {
                try
                {
                    Win32FileMetadata.EnsureNoReparseOrCloud(temporary);
                    if (stagedId != null && Win32FileMetadata.TryGetItemIdentity(temporary) == stagedId)
                        File.Delete(temporary);
                }
                catch (Exception ex) when (ex is IOException or UnauthorizedAccessException) { }
            }
        }
    }

    // Mutex ownership is thread-affine. Keep the entire installation synchronous after downloading.
    private static RuleUpdateResult InstallStaged(string directory, FolderIdentity directoryId, string path,
        FolderIdentity stagedId, string target, Artifact artifact, int revision, CancellationToken token)
    {
        var hash = SHA256.HashData(Encoding.UTF8.GetBytes(directory.ToUpperInvariant()));
        using var mutex = new Mutex(false, @"Local\DirTome-RulesUpdate-" + Convert.ToHexString(hash));
        try
        {
            while (!mutex.WaitOne(100)) token.ThrowIfCancellationRequested();
        }
        catch (AbandonedMutexException) { /* We own the mutex and must recheck the on-disk state. */ }
        try
        {
            token.ThrowIfCancellationRequested();
            if (Win32FileMetadata.TryGetFolderIdentity(directory) != directoryId) throw new IOException();
            Win32FileMetadata.EnsureNoReparseOrCloud(target);
            if (File.Exists(target))
            {
                var installed = RuleBundleLoader.LoadDefaultWithInfo(target);
                if (installed.SourcePath != target || !installed.IsLoaded) throw new IOException();
                if (installed.Revision >= revision) return UpToDate(revision, installed.Revision.Value);
            }

            Win32FileMetadata.EnsureNoReparseOrCloud(path);
            using var file = new FileStream(path, FileMode.Open, FileAccess.Read, FileShare.Read);
            if (Win32FileMetadata.TryGetHandleIdentity(file.SafeFileHandle) != stagedId) throw new IOException();
            if (!ValidateStagedFile(file, path, artifact, revision)) return IntegrityFailure(revision);

            // Windows requires delete sharing to rename. Overlap the two handles so writes stay denied.
            using var renameGuard = new FileStream(path, FileMode.Open, FileAccess.Read, FileShare.Read | FileShare.Delete);
            if (Win32FileMetadata.TryGetHandleIdentity(renameGuard.SafeFileHandle) != stagedId) throw new IOException();
            file.Dispose();
            Win32FileMetadata.EnsureNoReparseOrCloud(target);
            if (Win32FileMetadata.TryGetFolderIdentity(directory) != directoryId ||
                renameGuard.Length != artifact.Compressed || Win32FileMetadata.TryGetItemIdentity(path) != stagedId)
                throw new IOException();
            token.ThrowIfCancellationRequested();
            File.Move(path, target, overwrite: true);
            return new(RuleUpdateStatus.Updated, AppLocale.Pick($"已下載並安裝最新規則（v1-rev{revision}）。", $"已下载并安装最新规则（v1-rev{revision}）。", $"Downloaded and installed the latest rules (v1-rev{revision})."), revision, target);
        }
        finally { mutex.ReleaseMutex(); }
    }

    private static bool ValidateStagedFile(FileStream file, string path, Artifact artifact, int revision)
    {
        if (file.Length != artifact.Compressed || file.Length < 18
            || Convert.ToHexString(SHA256.HashData(file)).ToLowerInvariant() != artifact.Hash) return false;
        Span<byte> trailer = stackalloc byte[4];
        file.Seek(-4, SeekOrigin.End);
        file.ReadExactly(trailer);
        // ReadGzip also checks that the actual decompressed length matches this trailer.
        if (BinaryPrimitives.ReadUInt32LittleEndian(trailer) != artifact.Raw) return false;

        try { return RuleBundleLoader.ReadGzip(file, path).Revision == revision; }
        catch (Exception ex) when (ex is InvalidDataException or JsonException or InvalidOperationException)
        {
            return false;
        }
    }
}
