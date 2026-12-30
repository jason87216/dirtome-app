using System.Text.Json;
using System.Text.Json.Serialization;
using DirTome.Core.Localization;

namespace DirTome.Core.Settings;

public enum AiConnectionMode { ManualPrompt, OpenAiCompatible, Ollama, LocalAgent }

public enum AiExplanationLevel { FoldersOnly = 1, IncludeFileNames = 2, ReadFilePreview = 3 }

public enum LocalAgentKind { Auto, Antigravity, Claude, Codex, Gemini }

public enum EntrySortField { Name, Modified, Size, Type }

public enum AppLanguage { Auto, ZhTw, ZhCn, En }

public sealed record AppSettings
{
    public AiConnectionMode AiMode { get; init; } = AiConnectionMode.ManualPrompt;
    public AiExplanationLevel AiExplanationLevel { get; init; } = AiExplanationLevel.FoldersOnly;
    public int FilePreviewLineCount { get; init; } = 3;
    public LocalAgentKind LocalAgent { get; init; } = LocalAgentKind.Auto;
    public string? LocalAgentExecutablePath { get; init; }
    public string OpenAiBaseUrl { get; init; } = "https://api.openai.com/v1";
    public string OpenAiModel { get; init; } = "gpt-4o-mini";
    public string OllamaBaseUrl { get; init; } = "http://127.0.0.1:11434";
    public string OllamaModel { get; init; } = "qwen2.5:7b";
    public string? CustomRulesFilePath { get; init; }
    public bool ShowHiddenFiles { get; init; }
    public EntrySortField DefaultSortField { get; init; } = EntrySortField.Name;
    public bool DefaultSortDescending { get; init; }
    public bool SortDownloadsByModifiedDesc { get; init; } = true;
    public IReadOnlyList<string> PinnedFolders { get; init; } = [];
    public AppLanguage Language { get; init; } = AppLanguage.Auto;
    public bool ShowChineseDisplayNames { get; init; }
    public bool ShowListDescriptions { get; init; } = true;
    public bool ShowListNotes { get; init; } = true;

    public bool Equals(AppSettings? other) => other is not null
        && AiMode == other.AiMode
        && AiExplanationLevel == other.AiExplanationLevel
        && FilePreviewLineCount == other.FilePreviewLineCount
        && LocalAgent == other.LocalAgent
        && LocalAgentExecutablePath == other.LocalAgentExecutablePath
        && OpenAiBaseUrl == other.OpenAiBaseUrl
        && OpenAiModel == other.OpenAiModel
        && OllamaBaseUrl == other.OllamaBaseUrl
        && OllamaModel == other.OllamaModel
        && CustomRulesFilePath == other.CustomRulesFilePath
        && ShowHiddenFiles == other.ShowHiddenFiles
        && DefaultSortField == other.DefaultSortField
        && DefaultSortDescending == other.DefaultSortDescending
        && SortDownloadsByModifiedDesc == other.SortDownloadsByModifiedDesc
        && Language == other.Language
        && ShowChineseDisplayNames == other.ShowChineseDisplayNames
        && ShowListDescriptions == other.ShowListDescriptions
        && ShowListNotes == other.ShowListNotes
        && PinnedFolders.SequenceEqual(other.PinnedFolders, StringComparer.OrdinalIgnoreCase);

    public override int GetHashCode()
    {
        var hash = new HashCode();
        hash.Add(AiMode);
        hash.Add(AiExplanationLevel);
        hash.Add(FilePreviewLineCount);
        hash.Add(LocalAgent);
        hash.Add(LocalAgentExecutablePath);
        hash.Add(OpenAiBaseUrl);
        hash.Add(OpenAiModel);
        hash.Add(OllamaBaseUrl);
        hash.Add(OllamaModel);
        hash.Add(CustomRulesFilePath);
        hash.Add(ShowHiddenFiles);
        hash.Add(DefaultSortField);
        hash.Add(DefaultSortDescending);
        hash.Add(SortDownloadsByModifiedDesc);
        hash.Add(Language);
        hash.Add(ShowChineseDisplayNames);
        hash.Add(ShowListDescriptions);
        hash.Add(ShowListNotes);
        foreach (var path in PinnedFolders) hash.Add(path, StringComparer.OrdinalIgnoreCase);
        return hash.ToHashCode();
    }
}

public interface ISettingsStore
{
    AppSettings Load();
    void Save(AppSettings settings);
}

public sealed class JsonSettingsStore : ISettingsStore
{
    private static readonly JsonSerializerOptions Options = new()
    {
        WriteIndented = true,
        Converters =
        {
            new JsonStringEnumConverter<AiConnectionMode>(allowIntegerValues: false),
            new JsonStringEnumConverter<AiExplanationLevel>(allowIntegerValues: false),
            new JsonStringEnumConverter<LocalAgentKind>(allowIntegerValues: false),
            new JsonStringEnumConverter<EntrySortField>(allowIntegerValues: false),
            new JsonStringEnumConverter<AppLanguage>(allowIntegerValues: false)
        }
    };
    private readonly string _path;

    public JsonSettingsStore(string? path = null)
    {
        if (path == null)
        {
            var local = Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData);
            if (!Path.IsPathFullyQualified(local)) throw new IOException(AppLocale.Pick("找不到本機應用程式資料夾。", "找不到本机应用数据文件夹。", "The local application data folder was not found."));
            path = Path.Combine(local, "DirTome", "settings.json");
        }
        _path = Path.GetFullPath(path);
    }

    public AppSettings Load()
    {
        try
        {
            Win32.Win32FileMetadata.EnsureNoReparseOrCloud(_path);
            var value = JsonSerializer.Deserialize<AppSettings>(File.ReadAllText(_path), Options);
            if (value is { OpenAiBaseUrl: not null, OpenAiModel: not null, OllamaBaseUrl: not null, OllamaModel: not null }
                && Enum.IsDefined(value.AiMode) && Enum.IsDefined(value.AiExplanationLevel)
                && Enum.IsDefined(value.LocalAgent) && Enum.IsDefined(value.DefaultSortField)
                && Enum.IsDefined(value.Language))
            {
                var pinned = value.PinnedFolders is null
                    ? []
                    : value.PinnedFolders.Where(p => !string.IsNullOrWhiteSpace(p))
                        .Distinct(StringComparer.OrdinalIgnoreCase).ToArray();
                var agentPath = string.IsNullOrWhiteSpace(value.LocalAgentExecutablePath)
                    ? null : value.LocalAgentExecutablePath.Trim();
                return value with
                {
                    LocalAgentExecutablePath = agentPath,
                    PinnedFolders = pinned,
                    FilePreviewLineCount = Math.Clamp(value.FilePreviewLineCount, 1, 50)
                };
            }
        }
        catch (Exception ex) when (ex is IOException or UnauthorizedAccessException or JsonException) { }
        return new();
    }

    public void Save(AppSettings settings)
    {
        Win32.Win32FileMetadata.EnsureNoReparseOrCloud(_path);
        Directory.CreateDirectory(Path.GetDirectoryName(_path)!);
        var temp = $"{_path}.{Guid.NewGuid():N}.tmp";
        try
        {
            File.WriteAllText(temp, JsonSerializer.Serialize(settings, Options));
            File.Move(temp, _path, overwrite: true);
        }
        finally { File.Delete(temp); }
    }
}
