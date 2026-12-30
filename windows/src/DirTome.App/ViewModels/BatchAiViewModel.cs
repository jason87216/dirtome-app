using System.IO;
using System.Text;
using DirTome.App.Services;
using DirTome.Core.Ai;
using DirTome.Core.Rules;
using DirTome.Core.Settings;
using DirTome.Core.Storage;
using DirTome.Core.Win32;
using DirTome.Core.Localization;

namespace DirTome.App.ViewModels;

public sealed class BatchAiViewModel : ObservableObject
{
    public const int DefaultBatchSize = 120;
    private enum Activity { None, Export, Ask, Preview, Commit }
    private readonly FolderTreeExporter _exporter;
    private readonly BatchAiImportService _import = new();
    private readonly IReadOnlyDictionary<string, string> _folders;
    private readonly IReadOnlyList<Rule>? _rules;
    private readonly IAiRecordRepository _records;
    private readonly IAiExplanationClient _client;
    private readonly ISecretStore _secrets;
    private readonly IPlatformShellService _shell;
    private readonly AppSettings _settings;
    private readonly Action _onCommitted;
    private FolderTreeExportResult? _session, _replySession;
    private BatchAiImportPreview? _preview;
    private CancellationTokenSource? _request;
    private Activity _activity;
    private int _depth = 6, _limit = 1500, _batchSize = DefaultBatchSize, _batchIndex;
    private bool _hidden, _includeFiles, _includeFilePreview, _excludeNoise, _skipExplained, _overwrite, _completed;
    private string _prompt = "", _raw = "";
    private string? _directPrompt, _status, _error;

    public BatchAiViewModel(string targetFolderPath, IReadOnlyDictionary<string, string> knownFolders,
        IAiRecordRepository aiRecords, IAiExplanationClient client, ISecretStore secrets, IPlatformShellService shell,
        AppSettings settings, Action onCommitted, IReadOnlyList<Rule>? rules = null, int batchSize = DefaultBatchSize)
    {
        TargetFolderPath = targetFolderPath;
        TargetFolderName = WindowsPathHelper.DisplayName(WindowsPathHelper.NormalizePath(targetFolderPath) ?? targetFolderPath);
        _batchSize = Math.Clamp(batchSize, 1, 500);
        _hidden = settings.ShowHiddenFiles;
        _includeFiles = settings.AiExplanationLevel != AiExplanationLevel.FoldersOnly;
        _includeFilePreview = settings.AiMode != AiConnectionMode.ManualPrompt
            && settings.AiExplanationLevel == AiExplanationLevel.ReadFilePreview;
        (_folders, _records, _client, _secrets, _shell, _settings, _onCommitted, _rules) =
            (knownFolders, aiRecords, client, secrets, shell, settings, onCommitted, rules);
        _exporter = new(knownFolders);
        ExportStructureCommand = new(_ => RunAsync(Activity.Export, ExportAsync), Failed, () => !IsBusy);
        PreviousBatchCommand = new(_ => SelectBatch(_batchIndex - 1), () => !IsBusy && _batchIndex > 0);
        NextBatchCommand = new(_ => SelectBatch(_batchIndex + 1), () => !IsBusy && _batchIndex + 1 < TotalBatches);
        CopyExportedPromptCommand = new(_ => RunShell(CopyPrompt), CanUsePrompt);
        SaveExportedPromptCommand = new(_ => RunShell(SavePrompt), CanUsePrompt);
        AskAiDirectBatchCommand = new(_ => RunAsync(Activity.Ask, AskAsync), Failed, () => CanAskAiDirect);
        LoadImportFileCommand = new(_ => RunShell(LoadReply), () => !IsBusy);
        PreviewImportCommand = new(_ => RunAsync(Activity.Preview, PreviewImportAsync), Failed,
            () => !IsBusy && !string.IsNullOrWhiteSpace(ImportRawText));
        CommitImportCommand = new(_ => RunAsync(Activity.Commit, CommitAsync), Failed,
            () => !IsBusy && !ImportCompleted && TotalWillWriteCount > 0);
    }

    public string TargetFolderPath { get; }
    public string TargetFolderName { get; }
    public int MaxDepth { get => _depth; set => Set(ref _depth, Math.Clamp(value, 1, 8)); }
    public int MaxEntries { get => _limit; set => Set(ref _limit, Math.Clamp(value, 1, 1500)); }
    public int BatchSize => _batchSize;
    public bool IncludeHidden { get => _hidden; set => Set(ref _hidden, value); }
    public bool IncludeFiles
    {
        get => _includeFiles;
        set
        {
            if (Set(ref _includeFiles, value))
            {
                Changed(nameof(CanIncludeFilePreview));
                Changed(nameof(IncludeFilePreview));
            }
        }
    }
    public bool CanIncludeFilePreview => IsDirectAiMode
        && _settings.AiExplanationLevel == AiExplanationLevel.ReadFilePreview && IncludeFiles;
    public int ConfiguredPreviewLines => _settings.FilePreviewLineCount;
    public bool IncludeFilePreview
    {
        get => CanIncludeFilePreview && _includeFilePreview;
        set
        {
            if (!CanIncludeFilePreview)
            {
                if (_includeFilePreview) { _includeFilePreview = false; Changed(); }
                return;
            }
            Set(ref _includeFilePreview, value);
        }
    }
    public bool ExcludeNoiseFolders { get => _excludeNoise; set => Set(ref _excludeNoise, value); }
    public bool SkipAlreadyExplained { get => _skipExplained; set => Set(ref _skipExplained, value); }
    public bool IsExporting => _activity == Activity.Export;
    public bool HasExported => _session != null;
    public int ExportedItemCount => _session?.Items.Count ?? 0;
    public bool WasTruncated => _session?.WasTruncated == true;
    public int TotalBatches => _session is not { Items.Count: > 0 } s ? 0 : (s.Items.Count + _batchSize - 1) / _batchSize;
    public int CurrentBatchIndex => _batchIndex;
    public int CurrentBatchNumber => TotalBatches == 0 ? 0 : _batchIndex + 1;
    public bool IsMultiBatch => TotalBatches > 1;
    public bool HasLargeFolderWarning => IsMultiBatch || WasTruncated;
    public string? LargeFolderNoticeText => !HasLargeFolderWarning ? null : WasTruncated
        ? AppLocale.Pick($"這個資料夾內容非常多，難以一次整理完。先幫你收錄前 {ExportedItemCount} 項並分成 {TotalBatches} 批，建議改選裡面的子資料夾分別整理。", $"这个文件夹内容非常多，难以一次整理完。先帮你收录前 {ExportedItemCount} 项并分成 {TotalBatches} 批，建议改选里面的子文件夹分别整理。", $"This folder is very large. The first {ExportedItemCount} items were collected in {TotalBatches} batches; consider organizing its subfolders one at a time.")
        : AppLocale.Pick($"這個資料夾共有 {ExportedItemCount} 項，一次交給 AI 容易漏掉，已自動分成 {TotalBatches} 批（每批最多 {_batchSize} 項）；也可以改選子資料夾單獨整理。", $"这个文件夹共有 {ExportedItemCount} 项，一次交给 AI 容易遗漏，已自动分成 {TotalBatches} 批（每批最多 {_batchSize} 项）；也可以改选子文件夹单独整理。", $"This folder has {ExportedItemCount} items. AI tends to miss some when given all at once, so they were split into {TotalBatches} batches (up to {_batchSize} each). You can also organize a subfolder on its own.");
    public string? BatchPositionText
    {
        get
        {
            if (_session is not { Items.Count: > 0 } s || TotalBatches <= 1) return null;
            var start = _batchIndex * _batchSize + 1;
            var end = Math.Min(s.Items.Count, (_batchIndex + 1) * _batchSize);
            return AppLocale.Pick($"第 {CurrentBatchNumber} / {TotalBatches} 批（第 {start}–{end} 項，共 {s.Items.Count} 項）", $"第 {CurrentBatchNumber} / {TotalBatches} 批（第 {start}–{end} 项，共 {s.Items.Count} 项）", $"Batch {CurrentBatchNumber} of {TotalBatches} (items {start}–{end} of {s.Items.Count})");
        }
    }
    public string ExportedPrompt
    {
        get => _prompt;
        set { if (Set(ref _prompt, value ?? "")) RefreshPromptCommands(); }
    }
    public string? ExportSummaryText
    {
        get
        {
            if (_session is not { } s) return null;
            var scope = s.IncludeFiles
                ? AppLocale.Pick("資料夾與檔案名稱", "文件夹与文件名称", "folder and file names")
                : AppLocale.Pick("資料夾", "文件夹", "folders");
            if (s.Items.Count == 0)
                return s.SkippedExplainedCount > 0
                    ? AppLocale.Pick($"這次選取的{scope}都已有說明，共略過 {s.SkippedExplainedCount} 項。", $"这次选取的{scope}都已有说明，共跳过 {s.SkippedExplainedCount} 项。", $"All selected {scope} already have explanations; skipped {s.SkippedExplainedCount}.")
                    : AppLocale.Pick($"這裡沒有可整理的{scope}。", $"这里没有可整理的{scope}。", $"There are no {scope} to organize here.");
            var parts = new List<string> { AppLocale.Pick($"已整理{scope}，共 {s.Items.Count} 項", $"已整理{scope}，共 {s.Items.Count} 项", $"Collected {scope}: {s.Items.Count} items") };
            if (s.SkippedFileCount > 0) parts.Add(AppLocale.Pick($"略過 {s.SkippedFileCount} 個檔案", $"跳过 {s.SkippedFileCount} 个文件", $"skipped files: {s.SkippedFileCount}"));
            if (s.SkippedExplainedCount > 0) parts.Add(AppLocale.Pick($"已略過 {s.SkippedExplainedCount} 項已有說明", $"已跳过 {s.SkippedExplainedCount} 项已有说明", $"already explained: {s.SkippedExplainedCount}"));
            if (s.SkippedReparseCount > 0) parts.Add(AppLocale.Pick($"略過 {s.SkippedReparseCount} 個連結", $"跳过 {s.SkippedReparseCount} 个链接", $"skipped links: {s.SkippedReparseCount}"));
            return AppLocale.IsEnglish ? string.Join(", ", parts) + "." : string.Join("，", parts) + "。";
        }
    }

    public AiConnectionMode CurrentAiMode => _settings.AiMode;
    public bool IsDirectAiMode => CurrentAiMode is AiConnectionMode.OpenAiCompatible or AiConnectionMode.Ollama or AiConnectionMode.LocalAgent;
    public bool IsAskingAiDirect => _activity == Activity.Ask;
    public bool CanAskAiDirect => IsDirectAiMode && CanUsePrompt();
    public string ImportRawText
    {
        get => _raw;
        set { if (_raw != (value ?? "")) SetReply(value ?? ""); }
    }
    public bool OverwriteExistingAi
    {
        get => _overwrite;
        set
        {
            if (Set(ref _overwrite, value) && HasPreview && !IsBusy)
                PreviewImportCommand.Execute(null);
        }
    }
    public bool IsPreviewing => _activity == Activity.Preview;
    public bool IsCommitting => _activity == Activity.Commit;
    public bool IsBusy => _activity != Activity.None;
    public bool HasPreview => _preview != null;
    public IReadOnlyList<BatchAiImportPreviewItem> PreviewItems => _preview?.Items ?? [];
    public int ReadyNewCount => _preview?.NewCount ?? 0;
    public int ReadyOverwriteCount => _preview?.OverwriteCount ?? 0;
    public int SkippedCount => _preview?.SkippedCount ?? 0;
    public int UnmatchedCount => _preview?.UnmatchedCount ?? 0;
    public int InvalidCount => _preview?.InvalidCount ?? 0;
    public int TotalWillWriteCount => ReadyNewCount + ReadyOverwriteCount;
    public string? PreviewSummaryText => !HasPreview ? null :
        AppLocale.Pick(
            $"將新增 {ReadyNewCount} 筆、覆蓋 {ReadyOverwriteCount} 筆。保留舊說明 {SkippedCount} 筆，找不到項目 {UnmatchedCount} 筆，無法匯入 {InvalidCount} 筆。",
            $"将新增 {ReadyNewCount} 条、覆盖 {ReadyOverwriteCount} 条。保留旧说明 {SkippedCount} 条，找不到项目 {UnmatchedCount} 条，无法导入 {InvalidCount} 条。",
            $"New: {ReadyNewCount}, overwrite: {ReadyOverwriteCount}, kept as is: {SkippedCount}, not found: {UnmatchedCount}, cannot import: {InvalidCount}.");
    public bool ImportCompleted { get => _completed; private set => Set(ref _completed, value); }
    public string? StatusMessage { get => _status; private set => Set(ref _status, value); }
    public string? ErrorMessage { get => _error; private set => Set(ref _error, value); }

    public AsyncRelayCommand ExportStructureCommand { get; }
    public RelayCommand PreviousBatchCommand { get; }
    public RelayCommand NextBatchCommand { get; }
    public RelayCommand CopyExportedPromptCommand { get; }
    public RelayCommand SaveExportedPromptCommand { get; }
    public AsyncRelayCommand AskAiDirectBatchCommand { get; }
    public RelayCommand LoadImportFileCommand { get; }
    public AsyncRelayCommand PreviewImportCommand { get; }
    public AsyncRelayCommand CommitImportCommand { get; }

    public void CancelPending() => _request?.Cancel();

    private void SelectBatch(int index)
    {
        if (_session is not { Items.Count: > 0 } s || TotalBatches == 0) return;
        var clamped = Math.Clamp(index, 0, TotalBatches - 1);
        _batchIndex = clamped;
        var batchItems = s.Items.Skip(clamped * _batchSize).Take(_batchSize).ToArray();
        var prompt = TotalBatches == 1
            ? s.PromptText
            : FolderTreeExporter.BuildBatchPrompt(s, batchItems, clamped + 1, TotalBatches);
        CheckSecret(prompt, SavedKey());
        ExportedPrompt = prompt;
        NotifyBatchState();
    }

    private void NotifyBatchState()
    {
        Changed(nameof(TotalBatches));
        Changed(nameof(CurrentBatchIndex));
        Changed(nameof(CurrentBatchNumber));
        Changed(nameof(IsMultiBatch));
        Changed(nameof(HasLargeFolderWarning));
        Changed(nameof(LargeFolderNoticeText));
        Changed(nameof(BatchPositionText));
        PreviousBatchCommand.Refresh();
        NextBatchCommand.Refresh();
    }

    private void SetReply(string text, string? directPrompt = null)
    {
        _replySession = _session;
        _directPrompt = directPrompt;
        SetPreview(null);
        ErrorMessage = StatusMessage = null;
        Set(ref _raw, text, nameof(ImportRawText));
        PreviewImportCommand.Refresh();
    }

    private bool CanUsePrompt() => !IsBusy && !string.IsNullOrWhiteSpace(ExportedPrompt);

    private void RefreshPromptCommands()
    {
        Changed(nameof(CanAskAiDirect));
        CopyExportedPromptCommand.Refresh();
        SaveExportedPromptCommand.Refresh();
        AskAiDirectBatchCommand.Refresh();
    }

    private void SetActivity(Activity activity)
    {
        _activity = activity;
        Changed(nameof(IsExporting));
        Changed(nameof(IsAskingAiDirect));
        Changed(nameof(IsPreviewing));
        Changed(nameof(IsCommitting));
        Changed(nameof(IsBusy));
        RefreshPromptCommands();
        ExportStructureCommand.Refresh();
        PreviousBatchCommand.Refresh();
        NextBatchCommand.Refresh();
        LoadImportFileCommand.Refresh();
        PreviewImportCommand.Refresh();
        CommitImportCommand.Refresh();
    }

    private void SetPreview(BatchAiImportPreview? preview)
    {
        _preview = preview;
        ImportCompleted = false;
        Changed(nameof(HasPreview));
        Changed(nameof(PreviewItems));
        Changed(nameof(ReadyNewCount));
        Changed(nameof(ReadyOverwriteCount));
        Changed(nameof(SkippedCount));
        Changed(nameof(UnmatchedCount));
        Changed(nameof(InvalidCount));
        Changed(nameof(TotalWillWriteCount));
        Changed(nameof(PreviewSummaryText));
        CommitImportCommand.Refresh();
    }

    private async Task RunAsync(Activity activity, Func<CancellationToken, Task> work)
    {
        using var request = new CancellationTokenSource();
        _request = request;
        StatusMessage = ErrorMessage = null;
        SetActivity(activity);
        try { await work(request.Token); }
        catch (OperationCanceledException) when (request.IsCancellationRequested) { }
        finally
        {
            _request = null;
            SetActivity(Activity.None);
        }
    }

    private void RunShell(Action action)
    {
        StatusMessage = ErrorMessage = null;
        try { action(); }
        catch (Exception ex) { Failed(ex); }
    }

    private void Failed(Exception ex) => ErrorMessage = ex switch
    {
        AiExplanationException => ex.Message,
        IOException or UnauthorizedAccessException or DecoderFallbackException =>
            AppLocale.Pick("無法讀寫。請選擇有權限的本機位置，避開連結或僅限線上的檔案，並確認回覆是 4 MiB 以內的 UTF-8 文字檔。", "无法读写。请选择有权限的本机位置，避开链接或仅限在线的文件，并确认回复是 4 MiB 以内的 UTF-8 文本文件。", "Cannot read or write. Choose a local location you have access to, not a link or online-only file, and make sure the reply is a UTF-8 text file up to 4 MiB."),
        _ => AppLocale.Pick("無法完成操作，請檢查設定或稍後再試。", "无法完成操作，请检查设置或稍后再试。", "The action failed. Check your settings or try again later.")
    };

    private string? SavedKey() => _secrets.GetSecret(ISecretStore.OpenAiApiKey)?.Trim();

    private static void CheckSecret(string text, string? key)
    {
        if (!string.IsNullOrEmpty(key) && text.Contains(key, StringComparison.Ordinal))
            throw new AiExplanationException(AppLocale.Pick("內容包含已儲存的 API 金鑰，請先移除金鑰。", "内容包含已保存的 API 密钥，请先移除密钥。", "The content contains your saved API key. Remove the key first."));
    }

    private async Task ExportAsync(CancellationToken token)
    {
        SetPreview(null);
        var usePreview = CanIncludeFilePreview && _includeFilePreview;
        var allowLight = _settings.AiExplanationLevel == AiExplanationLevel.ReadFilePreview;
        var options = new FolderTreeExportOptions(MaxDepth, MaxEntries, IncludeHidden, ExcludeNoiseFolders,
            SkipAlreadyExplained, IncludeRoot: true, IncludeFiles: IncludeFiles,
            IncludeFilePreview: usePreview, PreviewLineCount: _settings.FilePreviewLineCount,
            IncludeLightSuggestion: allowLight);
        IReadOnlySet<string>? keys = null;
        if (options.SkipAlreadyExplained)
        {
            var set = new HashSet<string>(await _records.GetAiRecordPathKeysUnderFolderAsync(TargetFolderPath), StringComparer.OrdinalIgnoreCase);
            if (await _records.GetAiRecordByPathAsync(TargetFolderPath) is { } rootRec) set.Add(rootRec.PathKey);
            keys = set;
        }
        var hints = _rules is { Count: > 0 } ? new RuleHints(new(_rules, _folders)) : null;
        var savedKey = SavedKey();
        var session = await _exporter.ExportAsync(TargetFolderPath, options, keys, token, hints, savedKey);
        token.ThrowIfCancellationRequested();
        CheckSecret(session.PromptText, savedKey);
        _session = session;
        _batchIndex = 0;
        if (session.Items.Count == 0)
        {
            ExportedPrompt = "";
        }
        else if (TotalBatches == 1)
        {
            ExportedPrompt = session.PromptText;
        }
        else
        {
            var firstBatch = session.Items.Take(_batchSize).ToArray();
            ExportedPrompt = FolderTreeExporter.BuildBatchPrompt(session, firstBatch, 1, TotalBatches);
        }
        if (!string.IsNullOrWhiteSpace(ImportRawText))
            StatusMessage = AppLocale.Pick("已保留先前的回覆，仍使用原本的編號。請貼上或載入新的回覆。", "已保留先前的回复，仍使用原来的编号。请粘贴或载入新的回复。", "The previous reply was kept and the same numbers are used. Paste or load a new reply.");
        Changed(nameof(HasExported));
        Changed(nameof(ExportedItemCount));
        Changed(nameof(WasTruncated));
        Changed(nameof(ExportSummaryText));
        NotifyBatchState();
    }

    // The exporter requests hints by path key as it walks. Match only those folders, avoiding a second scan.
    private sealed class RuleHints(RuleMatcher matcher) : Dictionary<string, string>, IReadOnlyDictionary<string, string>
    {
        bool IReadOnlyDictionary<string, string>.TryGetValue(string key, out string value)
        {
            if (Win32FileMetadata.Read(key) is { CanEnter: true }
                && matcher.Evaluate(key).PrimaryRule?.Text.Name is { Length: > 0 } name)
            {
                value = name;
                return true;
            }
            value = "";
            return false;
        }
    }

    private void CopyPrompt()
    {
        CheckSecret(ExportedPrompt, SavedKey());
        _shell.CopyText(ExportedPrompt);
        StatusMessage = IsMultiBatch
            ? AppLocale.Pick($"已複製第 {CurrentBatchNumber} / {TotalBatches} 批提問內容。", $"已复制第 {CurrentBatchNumber} / {TotalBatches} 批提问内容。", $"Copied the question for batch {CurrentBatchNumber} of {TotalBatches}.")
            : AppLocale.Pick("已複製提問內容。", "已复制提问内容。", "Question copied.");
    }

    private void SavePrompt()
    {
        var prompt = ExportedPrompt;
        CheckSecret(prompt, SavedKey());
        var fileName = IsMultiBatch ? $"DirTome-batch-{CurrentBatchNumber}-of-{TotalBatches}.txt" : "DirTome.txt";
        if (_shell.SaveFile(fileName, AppLocale.Pick("文字檔 (*.txt)|*.txt", "文本文件 (*.txt)|*.txt", "Text files (*.txt)|*.txt")) is not { } path) return;
        WriteAllTextSafe(path, prompt);
        StatusMessage = AppLocale.Pick("已儲存提問內容。", "已保存提问内容。", "Question saved.");
    }

    private void LoadReply()
    {
        if (_shell.PickFile(AppLocale.Pick("文字與 JSON 檔案 (*.json;*.txt;*.md)|*.json;*.txt;*.md|所有檔案 (*.*)|*.*", "文本和 JSON 文件 (*.json;*.txt;*.md)|*.json;*.txt;*.md|所有文件 (*.*)|*.*", "Text and JSON files (*.json;*.txt;*.md)|*.json;*.txt;*.md|All files (*.*)|*.*")) is not { } path) return;
        var reply = ReadAllTextSafe(path);
        CheckSecret(reply, SavedKey());
        SetReply(reply);
        StatusMessage = AppLocale.Pick("已載入回覆，請預覽後再匯入。", "已载入回复，请预览后再导入。", "Reply loaded. Preview it before importing.");
    }

    private static void WriteAllTextSafe(string path, string content)
    {
        Win32FileMetadata.EnsureNoReparseOrCloud(path);
        File.WriteAllText(path, content, new UTF8Encoding(false));
    }

    private static string ReadAllTextSafe(string path, int maxBytes = 4 * 1024 * 1024)
    {
        Win32FileMetadata.EnsureNoReparseOrCloud(path);
        using var file = File.OpenRead(path);
        var length = file.Length;
        if (length > maxBytes) throw new AiExplanationException(AppLocale.Pick("回覆檔案太大，請選擇 4 MiB 以內的檔案。", "回复文件太大，请选择 4 MiB 以内的文件。", "The reply file is too large. Choose a file up to 4 MiB."));
        var bytes = new byte[length];
        file.ReadExactly(bytes);
        var offset = bytes.AsSpan().StartsWith(Encoding.UTF8.Preamble) ? Encoding.UTF8.Preamble.Length : 0;
        return new UTF8Encoding(false, true).GetString(bytes, offset, bytes.Length - offset);
    }

    private async Task AskAsync(CancellationToken token)
    {
        var prompt = ExportedPrompt;
        var key = SavedKey();
        var openAi = CurrentAiMode == AiConnectionMode.OpenAiCompatible;
        CheckSecret(prompt, key);
        if (CurrentAiMode is AiConnectionMode.OpenAiCompatible or AiConnectionMode.Ollama)
        {
            CheckSecret(openAi ? _settings.OpenAiModel : _settings.OllamaModel, key);
            CheckSecret(openAi ? _settings.OpenAiBaseUrl : _settings.OllamaBaseUrl, key);
        }
        SetPreview(null);
        var priorText = ImportRawText;
        string answer;
        try { answer = await _client.AskAsync(_settings, openAi ? key : null, prompt, token); }
        catch (AiExplanationException ex)
        {
            CheckSecret(ex.Message, key);
            throw;
        }
        token.ThrowIfCancellationRequested();
        CheckSecret(answer, key);
        if (priorText != ImportRawText) return;
        SetReply(answer, prompt);
        SetActivity(Activity.Preview);
        await PreviewImportAsync(token);
    }

    private async Task PreviewImportAsync(CancellationToken token)
    {
        SetPreview(null);
        var raw = ImportRawText;
        while (true)
        {
            var overwrite = OverwriteExistingAi;
            // A retained reply's IDs belong to the export that was current when it arrived.
            var preview = await _import.PreviewImportAsync(TargetFolderPath, raw, _replySession, _records,
                overwrite, SavedKey(), token,
                allowLightSuggestion: _settings.AiExplanationLevel == AiExplanationLevel.ReadFilePreview);
            token.ThrowIfCancellationRequested();
            if (raw != ImportRawText) return;
            if (overwrite != OverwriteExistingAi) continue;
            if (preview.ParseError != null) ErrorMessage = preview.ParseError;
            else SetPreview(preview);
            return;
        }
    }

    private async Task CommitAsync(CancellationToken token)
    {
        if (_preview == null) return;
        var (source, provider, model) = (_directPrompt == null ? AiConnectionMode.ManualPrompt : CurrentAiMode) switch
        {
            AiConnectionMode.OpenAiCompatible => (AiSourceMode.OpenAiCompatible, AppLocale.Pick("OpenAI 相容服務", "OpenAI 兼容服务", "OpenAI-compatible service"), _settings.OpenAiModel),
            AiConnectionMode.Ollama => (AiSourceMode.Ollama, "Ollama", _settings.OllamaModel),
            AiConnectionMode.LocalAgent => (AiSourceMode.LocalAgent, AppLocale.Pick("本機 AI 助理", "本机 AI 助手", "Local AI assistant"), LocalAgentName(_settings.LocalAgent)),
            _ => (AiSourceMode.ManualPaste, AppLocale.Pick("批次手動匯入", "批量手动导入", "Manual batch import"), "")
        };
        var key = SavedKey();
        CheckSecret(ImportRawText, key);
        CheckSecret(ExportedPrompt, key);
        var prompt = _directPrompt ?? (_session == _replySession ? ExportedPrompt : _replySession?.PromptText ?? "");
        var result = await _import.CommitImportAsync(_preview, _records, source, provider, model, prompt, key, token);
        ImportCompleted = true;
        var nextHint = IsMultiBatch && _batchIndex + 1 < TotalBatches
            ? AppLocale.Pick(" 可點上方「下一批」繼續整理。", " 可点击上方“下一批”继续整理。", " Choose \"Next batch\" above to continue.")
            : "";
        StatusMessage = AppLocale.Pick(
            $"已儲存 {result.SavedCount} 筆 AI 說明，其中覆蓋 {result.OverwrittenCount} 筆，略過 {result.SkippedCount + result.UnmatchedCount} 筆。{nextHint}",
            $"已保存 {result.SavedCount} 条 AI 说明，其中覆盖 {result.OverwrittenCount} 条，跳过 {result.SkippedCount + result.UnmatchedCount} 条。{nextHint}",
            $"Saved {result.SavedCount} AI explanations ({result.OverwrittenCount} overwritten), skipped {result.SkippedCount + result.UnmatchedCount}.{nextHint}");
        _onCommitted();
    }

    private static string LocalAgentName(LocalAgentKind kind) => LocalAgentAiClient.DisplayNameOf(kind);
}
