using System.Windows.Input;
using DirTome.Core.Probe;
using DirTome.Core.Rules;
using DirTome.Core.Services;
using DirTome.Core.Storage;
using DirTome.Core.Localization;

namespace DirTome.App.ViewModels;

public sealed record HotspotItemViewModel(string Title, string? Path, ICommand Command, string Key = "", ICommand? RemoveCommand = null);
public sealed record BreadcrumbItemViewModel(string Title, string Path, ICommand Command);
public sealed record TagFilterItemViewModel(string Tag, int Count, bool IsSelected, ICommand Command);

public sealed class AtlasEntryViewModel(AtlasItemSnapshot snapshot, bool allowAiLight = false,
    bool showChineseDisplayNames = false) : ObservableObject
{
    private bool _showChineseDisplayNames = showChineseDisplayNames;
    private bool _allowAiLight = allowAiLight;
    public AtlasItemSnapshot Snapshot { get; private set; } = snapshot;
    public long? ItemId => Snapshot.Note?.ItemId;
    public string Path => Snapshot.NormalizedPath;
    public string DisplayName => Snapshot.DisplayName;
    // Display-only alias; every file operation keeps using DisplayName and Path.
    // A rule inherited from a parent names the parent, so it must not rename this item.
    public string ShownName => _showChineseDisplayNames
        ? ChineseDisplayNameMapper.MapOrKeep(DisplayName, IsFolder,
            Snapshot.Evaluation.InheritedFrom == null ? RuleName : null)
        : DisplayName;
    /// <summary>給整筆項目的轉換器用：名稱顯示方式改變時可以通知它重算。</summary>
    public AtlasEntryViewModel Self => this;
    public string? OriginalNameHint => !ShownName.Equals(DisplayName, StringComparison.Ordinal) ? DisplayName : null;
    public AtlasItemType ItemType => Snapshot.ItemType;
    public BrowseZone Zone => Snapshot.Zone;
    public bool IsFolder => ItemType == AtlasItemType.Folder;
    public bool CanEnter => Snapshot.CanEnter;
    public bool IsMissing => Snapshot.IsMissing;
    public bool IsHidden => Snapshot.IsHidden;
    public bool IsReparsePoint => Snapshot.IsReparsePoint;
    public bool IsCloudPlaceholder => Snapshot.IsCloudPlaceholder;
    public DateTimeOffset? LastModifiedUtc => Snapshot.LastModifiedUtc;
    public long? FileSizeBytes => Snapshot.FileSizeBytes;
    public string FileExtension => IsFolder ? "" : System.IO.Path.GetExtension(DisplayName);
    private readonly FileTypeInfo? _fileType = snapshot.ItemType == AtlasItemType.Folder
        ? null : FileTypeClassifier.Classify(snapshot.NormalizedPath);
    public FileCategory FileCategory => _fileType?.Category ?? FileCategory.Unknown;
    public string? FileTypeLabel => FileCategory == FileCategory.Unknown ? null : _fileType?.Label;
    public bool CanOpenFile => !IsFolder && !IsMissing && !IsReparsePoint && !IsCloudPlaceholder
        && Shortcut?.IsTargetMissing != true && _fileType?.IsSafeToDirectOpen == true;
    public string? OpenFileBlockReason => IsFolder ? null
        : IsMissing ? AppLocale.Pick("找不到這個檔案。", "找不到这个文件。", "This file was not found.")
        : IsCloudPlaceholder ? AppLocale.Pick("為避免自動下載，無法直接開啟雲端檔案。", "为避免自动下载，无法直接打开云端文件。", "To avoid downloading it, an online-only file cannot be opened directly.")
        : IsReparsePoint ? AppLocale.Pick("無法直接開啟指向其他位置的連結。", "无法直接打开指向其他位置的链接。", "A link to another location cannot be opened directly.")
        : Shortcut?.IsTargetMissing == true ? AppLocale.Pick("這個捷徑指向的目標已經不存在，無法開啟。", "这个快捷方式指向的目标已不存在，无法打开。", "The target of this shortcut no longer exists, so it cannot be opened.")
        : _fileType?.BlockOpenReason;
    public string NoteText { get; private set; } = snapshot.Note?.NoteText ?? "";
    public IReadOnlyList<string> Tags { get; private set; } = snapshot.Note?.Tags ?? [];
    public bool HasNote => !string.IsNullOrWhiteSpace(NoteText) || Tags.Count > 0;
    public string NotePreview => NoteText.Split('\n').Select(line => line.Trim()).FirstOrDefault(line => line.Length > 0) ?? "";
    public AiRecord? AiRecord => Snapshot.AiRecord;
    public bool HasAiRecord => AiRecord != null;
    public string? AiSummaryLine => ExtractSummaryLine(AiRecord?.ResponseText);
    public bool PreferAiPurpose => AiRecord?.PreferAiPurpose == true;
    public bool PreferAiLight => AiRecord?.PreferAiLight == true;
    public SafetyLight? AiSuggestedLight => AiRecord?.SuggestedLight;
    public bool IsUsingAiLight => _allowAiLight && IsFolder && PreferAiLight && AiSuggestedLight.HasValue;
    public SafetyLight EffectiveSafetyLight => IsUsingAiLight ? AiSuggestedLight!.Value : SafetyLight;
    public bool EffectiveHasLight => IsFolder && EffectiveSafetyLight != SafetyLight.White;
    public bool ShowAiSummaryInList => !string.IsNullOrEmpty(AiSummaryLine)
        && (string.IsNullOrEmpty(RuleName) || PreferAiPurpose);

    internal void SetShowChineseDisplayNames(bool enabled)
    {
        if (_showChineseDisplayNames == enabled) return;
        _showChineseDisplayNames = enabled;
        Changed(nameof(ShownName));
        Changed(nameof(OriginalNameHint));
        Changed(nameof(Self));
    }

    internal void SetAllowAiLight(bool allow)
    {
        if (_allowAiLight == allow) return;
        _allowAiLight = allow;
        Changed(nameof(IsUsingAiLight));
        Changed(nameof(EffectiveSafetyLight));
        Changed(nameof(EffectiveHasLight));
    }

    internal static string? ExtractSummaryLine(string? responseText)
    {
        if (string.IsNullOrWhiteSpace(responseText)) return null;
        string? fallback = null;
        foreach (var raw in responseText.Split('\n'))
        {
            var line = raw.Trim();
            if (line.Length == 0 || IsDivider(line)) continue;
            var isHeading = line.StartsWith('#');
            var cleaned = CleanMarkdownLine(line);
            if (cleaned.Length == 0) continue;
            fallback ??= cleaned;
            if (!isHeading) return cleaned;
        }
        return fallback;
    }

    private static bool IsDivider(string line) =>
        line.Length >= 3 && line.All(ch => ch is '-' or '=' or '*' or '_' or ' ');

    private static string CleanMarkdownLine(string line)
    {
        var text = line.TrimStart('#', ' ', '\t', '-', '*', '•', '>');
        text = text.Replace("**", "", StringComparison.Ordinal)
            .Replace("__", "", StringComparison.Ordinal)
            .Replace("`", "", StringComparison.Ordinal)
            .Trim();
        return text;
    }

    internal void SetAiRecord(AiRecord? record)
    {
        Snapshot = Snapshot with { AiRecord = record };
        Changed(nameof(Snapshot));
        Changed(nameof(AiRecord));
        Changed(nameof(HasAiRecord));
        Changed(nameof(AiSummaryLine));
        Changed(nameof(PreferAiPurpose));
        Changed(nameof(PreferAiLight));
        Changed(nameof(AiSuggestedLight));
        Changed(nameof(IsUsingAiLight));
        Changed(nameof(EffectiveSafetyLight));
        Changed(nameof(EffectiveHasLight));
        Changed(nameof(ShowAiSummaryInList));
    }

    public bool HasLight => IsFolder && SafetyLight != SafetyLight.White;
    public SafetyLight SafetyLight => Snapshot.Evaluation.Light;
    public string ReasonCode => Snapshot.Evaluation.ReasonCode;
    public string? RuleName => Snapshot.Evaluation.PrimaryRule?.Text.Name;
    public string? Purpose => Snapshot.Evaluation.PrimaryRule?.Text.Purpose;
    public ProbeHit? ProbeHit => Snapshot.ProbeHit;
    public ShortcutInfo? Shortcut => Snapshot.Shortcut;
    public bool HasShortcut => Shortcut != null;
    public string? ParentHint => Snapshot.Evaluation.ParentHint;
    internal long Revision { get; private set; }

    internal void Edit(string text, IReadOnlyList<string> tags)
    {
        NoteText = text;
        Tags = tags;
        Revision++;
        Changed(nameof(NoteText));
        Changed(nameof(Tags));
        Changed(nameof(HasNote));
        Changed(nameof(NotePreview));
    }

    internal void Saved(NotedItem? note)
    {
        Snapshot = Snapshot with { Note = note };
        Changed(nameof(Snapshot));
        Changed(nameof(ItemId));
    }
}
