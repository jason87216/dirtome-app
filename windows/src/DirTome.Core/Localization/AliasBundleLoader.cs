using System.Buffers.Binary;
using System.IO.Compression;
using System.Text.Json;
using DirTome.Core.Win32;

namespace DirTome.Core.Localization;

public sealed record AliasBundleLoadResult(
    IReadOnlyDictionary<string, string> Folders,
    IReadOnlyDictionary<string, string> Files,
    string? Locale,
    int? Revision,
    string? SourcePath,
    bool IsLoaded,
    string? ErrorMessage)
{
    public int TotalCount => Folders.Count + Files.Count;

    public static AliasBundleLoadResult Empty(string? error = null) =>
        new(new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase),
            new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase),
            null, null, null, false, error);
}

/// <summary>
/// Loads standalone Chinese display-name alias bundles (aliases.zh-TW/zh-CN.v1.json.gz)
/// produced by the DirTome knowledge base. Strictly read-only and display-only.
/// </summary>
public static class AliasBundleLoader
{
    public const string ZhTwFileName = "aliases.zh-TW.v1.json.gz";
    public const string ZhCnFileName = "aliases.zh-CN.v1.json.gz";
    private const int MaxCompressed = 2 * 1024 * 1024, MaxRaw = 16 * 1024 * 1024;

    public static string? FileNameForLocale(string? locale) => locale switch
    {
        AppLocale.ZhTw => ZhTwFileName,
        AppLocale.ZhCn => ZhCnFileName,
        _ => null
    };

    public static AliasBundleLoadResult LoadDefaultWithInfo(string? locale = null,
        IReadOnlyList<string>? extraSearchDirectories = null)
    {
        var active = locale ?? AppLocale.Current;
        var primary = FileNameForLocale(active);
        if (primary == null) return AliasBundleLoadResult.Empty();

        var names = new List<string> { primary };
        if (primary != ZhTwFileName) names.Add(ZhTwFileName);

        var folders = BuildSearchDirectories(extraSearchDirectories);
        AliasBundleLoadResult? failure = null;
        foreach (var name in names)
        {
            foreach (var folder in folders)
            {
                var result = TryLoad(Path.Combine(folder, name));
                if (result == null) continue;
                if (result.IsLoaded) return result;
                failure ??= result;
            }
        }
        return failure ?? AliasBundleLoadResult.Empty();
    }

    public static (AliasBundleLoadResult ZhTw, AliasBundleLoadResult ZhCn) LoadAllDefaults(
        IReadOnlyList<string>? extraSearchDirectories = null)
    {
        var folders = BuildSearchDirectories(extraSearchDirectories);
        var tw = LoadExactFromDirectories(ZhTwFileName, folders);
        var cn = LoadExactFromDirectories(ZhCnFileName, folders);
        return (tw, cn);
    }

    public static AliasBundleLoadResult LoadFile(string path) =>
        TryLoad(path) ?? AliasBundleLoadResult.Empty(AppLocale.Pick(
            "找不到中文別名包。", "找不到中文别名包。", "Chinese alias pack not found."));

    private static AliasBundleLoadResult LoadExactFromDirectories(string fileName, IReadOnlyList<string> folders)
    {
        AliasBundleLoadResult? failure = null;
        foreach (var folder in folders)
        {
            var result = TryLoad(Path.Combine(folder, fileName));
            if (result == null) continue;
            if (result.IsLoaded) return result;
            failure ??= result;
        }
        return failure ?? AliasBundleLoadResult.Empty();
    }

    private static List<string> BuildSearchDirectories(IReadOnlyList<string>? extraSearchDirectories)
    {
        var folders = new List<string>();
        if (extraSearchDirectories != null)
        {
            foreach (var dir in extraSearchDirectories)
                if (!string.IsNullOrWhiteSpace(dir)) folders.Add(dir);
        }
        var local = Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData);
        if (Path.IsPathFullyQualified(local)) folders.Add(Path.Combine(local, "DirTome", "rules"));
        folders.Add(Path.Combine(AppContext.BaseDirectory, "rules"));
#if DEBUG
        for (var dir = new DirectoryInfo(AppContext.BaseDirectory); dir != null; dir = dir.Parent)
        {
            if (!File.Exists(Path.Combine(dir.FullName, "DirTome.sln"))) continue;
            folders.Add(Path.Combine(dir.FullName, "..", "..", "dirtome", "dist"));
            folders.Add(Path.Combine(dir.FullName, "..", "dirtome", "dist"));
            break;
        }
#endif
        return folders;
    }

    private static AliasBundleLoadResult? TryLoad(string path)
    {
        try
        {
            path = Path.GetFullPath(path);
            var info = Win32FileMetadata.Read(path, out var missing);
            if (missing) return null;
            if (info is not { IsReparsePoint: false, IsCloudPlaceholder: false, IsDirectory: false })
                return AliasBundleLoadResult.Empty(AppLocale.Pick(
                    "中文別名包必須為可讀取的本機檔案。", "中文别名包必须为可读取的本机文件。", "Alias pack must be a readable local file."));
            Win32FileMetadata.EnsureNoReparseOrCloud(path);
            using var input = File.OpenRead(path);
            return ReadGzip(input, path);
        }
        catch (Exception ex) when (ex is IOException or InvalidDataException or JsonException
            or UnauthorizedAccessException or ArgumentException or NotSupportedException or InvalidOperationException)
        {
            return AliasBundleLoadResult.Empty(AppLocale.Pick(
                $"無法載入中文別名包「{Path.GetFileName(path)}」。",
                $"无法加载中文别名包“{Path.GetFileName(path)}”。",
                $"Could not load alias pack \"{Path.GetFileName(path)}\"."));
        }
    }

    internal static AliasBundleLoadResult ReadGzip(Stream input, string path)
    {
        if (input.Length is < 18 or > MaxCompressed)
            throw new InvalidDataException("Invalid alias pack size.");
        Span<byte> trailer = stackalloc byte[4];
        input.Seek(-4, SeekOrigin.End);
        input.ReadExactly(trailer);
        input.Position = 0;
        using var gzip = new GZipStream(input, CompressionMode.Decompress, leaveOpen: true);
        using var output = new MemoryStream();
        var buffer = new byte[65536];
        int read;
        while ((read = gzip.Read(buffer)) > 0)
        {
            if (output.Length + read > MaxRaw) throw new InvalidDataException("Alias pack exceeds size limit.");
            output.Write(buffer, 0, read);
        }
        if (output.Length != BinaryPrimitives.ReadUInt32LittleEndian(trailer))
            throw new InvalidDataException("Alias pack trailer mismatch.");
        output.Position = 0;
        using var document = JsonDocument.Parse(output);
        return Parse(document.RootElement, path);
    }

    private static AliasBundleLoadResult Parse(JsonElement root, string path)
    {
        if (root.ValueKind != JsonValueKind.Object) throw new InvalidDataException("Invalid alias pack root.");
        if (!root.TryGetProperty("schema", out var schema) || schema.ValueKind != JsonValueKind.Number
            || !schema.TryGetInt32(out var version) || version != 1)
            throw new InvalidDataException("Unsupported alias pack schema.");
        if (!root.TryGetProperty("kind", out var kind) || kind.ValueKind != JsonValueKind.String
            || kind.GetString() != "aliases")
            throw new InvalidDataException("Unsupported alias pack kind.");
        if (!root.TryGetProperty("locale", out var localeEl) || localeEl.ValueKind != JsonValueKind.String
            || localeEl.GetString() is not (AppLocale.ZhTw or AppLocale.ZhCn))
            throw new InvalidDataException("Unsupported alias pack locale.");
        var locale = localeEl.GetString()!;

        int? revision = root.TryGetProperty("revision", out var revEl) && revEl.ValueKind == JsonValueKind.Number
            && revEl.TryGetInt32(out var rev) && rev > 0 ? rev : null;

        var folders = ReadStringMap(root, "folders");
        var files = ReadStringMap(root, "files");
        return new(folders, files, locale, revision, path, true, null);
    }

    private static Dictionary<string, string> ReadStringMap(JsonElement root, string property)
    {
        var map = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
        if (!root.TryGetProperty(property, out var obj)) return map;
        if (obj.ValueKind != JsonValueKind.Object) throw new InvalidDataException($"Invalid {property} map.");
        foreach (var entry in obj.EnumerateObject())
        {
            if (string.IsNullOrWhiteSpace(entry.Name) || entry.Value.ValueKind != JsonValueKind.String) continue;
            var value = entry.Value.GetString();
            if (!string.IsNullOrWhiteSpace(value)) map[entry.Name.Trim()] = value.Trim();
        }
        return map;
    }
}
