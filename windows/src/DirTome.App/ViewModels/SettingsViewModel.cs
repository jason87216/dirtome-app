using System.Reflection;
using System.Runtime.CompilerServices;
using DirTome.App.Services;
using DirTome.Core.Ai;
using DirTome.Core.Rules;
using DirTome.Core.Services;
using DirTome.Core.Settings;
using DirTome.Core.Localization;

namespace DirTome.App.ViewModels;

public sealed class SettingsViewModel : ObservableObject
{
    private readonly ISettingsStore _store;
    private readonly ISecretStore _secrets;
    private readonly IAiExplanationClient _client;
    private readonly Action<AppSettings?, RuleBundleLoadResult?> _apply;
    private AgentIntegrationInfo _agentIntegration;
    private readonly IRuleBundleUpdater? _ruleUpdater;
    private bool _updatingRules, _ruleUpdateSucceeded;
    private CancellationTokenSource? _updateCts;
    private bool _disposed;
    private string? _ruleUpdateMessage;
    private AppSettings _saved, _draft;
    private RuleBundleLoadResult _rules;
    private string? _activeRulesPath;
    private string _key = "";
    private string? _status, _testMessage;
    private bool _testing, _succeeded, _hasKey, _loading;
    private IReadOnlyList<string> _models = [];

    public SettingsViewModel(AppSettings settings, ISettingsStore store, ISecretStore secrets,
        IAiExplanationClient client, IPlatformShellService shell, RuleBundleLoadResult rules,
        string dataDirectory, string databasePath, Action<AppSettings?, RuleBundleLoadResult?> apply,
        AgentIntegrationInfo? agentIntegration = null, IRuleBundleUpdater? ruleUpdater = null)
    {
        (_saved, _draft, _store, _secrets, _client, _rules, _apply) = (settings, settings, store, secrets, client, rules, apply);
        _activeRulesPath = settings.CustomRulesFilePath;
        (DataDirectoryPath, DatabasePath) = (dataDirectory, databasePath);
        _agentIntegration = agentIntegration ?? AgentIntegrationLocator.Detect();
        _ruleUpdater = ruleUpdater;
        try { _hasKey = secrets.HasSecret(ISecretStore.OpenAiApiKey); }
        catch (Exception) { StatusMessage = AppLocale.Pick("無法讀取 Windows 認證管理員。", "无法读取 Windows 凭据管理器。", "Could not read Windows Credential Manager."); }
        TestConnectionCommand = new(_ => TestAsync(), Report, () => CanEdit && AiMode != AiConnectionMode.ManualPrompt);
        ClearApiKeyCommand = new(_ => TryRun(() =>
        {
            _secrets.DeleteSecret(ISecretStore.OpenAiApiKey);
            HasSavedApiKey = false;
            ApiKeyInput = "";
            ResetTest();
            StatusMessage = AppLocale.Pick("已清除儲存的金鑰。", "已清除保存的密钥。", "Saved key removed.");
        }), () => CanEdit && HasSavedApiKey);
        PickCustomRulesCommand = new(_ => TryRun(() =>
        {
            if (shell.PickFile(AppLocale.Pick("規則包 (*.json.gz)|*.json.gz", "规则包 (*.json.gz)|*.json.gz", "Rule packs (*.json.gz)|*.json.gz")) is { } path) CustomRulesFilePath = path;
        }), () => CanEdit);
        PickLocalAgentCommand = new(_ => TryRun(() =>
        {
            if (shell.PickFile(AppLocale.Pick("執行檔 (*.exe;*.cmd;*.bat)|*.exe;*.cmd;*.bat|所有檔案 (*.*)|*.*", "可执行文件 (*.exe;*.cmd;*.bat)|*.exe;*.cmd;*.bat|所有文件 (*.*)|*.*", "Programs (*.exe;*.cmd;*.bat)|*.exe;*.cmd;*.bat|All files (*.*)|*.*")) is { } path)
                LocalAgentExecutablePath = path;
        }), () => CanEdit);
        ClearLocalAgentPathCommand = new(_ => LocalAgentExecutablePath = null, () => CanEdit && !string.IsNullOrWhiteSpace(LocalAgentExecutablePath));
        ResetCustomRulesCommand = new(_ => CustomRulesFilePath = null, () => CanEdit);
        ReloadRulesCommand = new(_ => ApplyAsync(save: false), Report, () => CanEdit);
        CheckRuleUpdateCommand = new(_ => CheckRuleUpdateAsync(), _ =>
            RuleUpdateMessage = AppLocale.Pick("無法完成規則更新，請稍後再試。", "无法完成规则更新，请稍后再试。", "The rule update failed. Try again later."), () => CanEdit);
        OpenDataFolderCommand = new(_ => TryRun(() => shell.OpenFolder(DataDirectoryPath)),
            () => !string.IsNullOrEmpty(DataDirectoryPath));
        CopyAgentPromptCommand = new(_ => TryRun(() =>
        {
            shell.CopyText(AgentSetupPrompt);
            StatusMessage = AppLocale.Pick("已複製給 AI Agent 的接入提示。", "已复制给 AI Agent 的接入提示。", "Setup prompt for your AI agent copied.");
        }, AppLocale.Pick("無法複製提示，請稍後再試。", "无法复制提示，请稍后再试。", "Could not copy the prompt. Try again later.")));
        OpenCliFolderCommand = new(_ => TryRun(() => shell.OpenFolder(CliDirectoryPath!), AppLocale.Pick("無法開啟命令列工具所在的資料夾。", "无法打开命令行工具所在的文件夹。", "Could not open the command-line tool folder.")),
            () => !string.IsNullOrWhiteSpace(CliDirectoryPath));
        OpenSkillFolderCommand = new(_ => TryRun(() => shell.OpenFolder(SkillDirectoryPath!), AppLocale.Pick("無法開啟 Skill 所在的資料夾。", "无法打开 Skill 所在的文件夹。", "Could not open the Skill folder.")),
            () => !string.IsNullOrWhiteSpace(SkillDirectoryPath));
        SaveCommand = new(_ => ApplyAsync(save: true), Report, () => CanEdit && HasUnsavedChanges);
    }

    public AppLanguage Language { get => _draft.Language; set => Edit(_draft with { Language = value }); }
    public AiConnectionMode AiMode { get => _draft.AiMode; set => Edit(_draft with { AiMode = value }); }
    public AiExplanationLevel AiExplanationLevel
    {
        get => _draft.AiExplanationLevel;
        set => Edit(_draft with { AiExplanationLevel = value });
    }
    public int FilePreviewLineCount
    {
        get => _draft.FilePreviewLineCount;
        set
        {
            var clamped = Math.Clamp(value, 1, 50);
            Edit(_draft with { FilePreviewLineCount = clamped });
            Changed(nameof(FilePreviewLineCountText));
        }
    }
    public string FilePreviewLineCountText
    {
        get => _draft.FilePreviewLineCount.ToString();
        set
        {
            if (int.TryParse(value?.Trim(), out var parsed))
                FilePreviewLineCount = parsed;
        }
    }
    public LocalAgentKind LocalAgent { get => _draft.LocalAgent; set => Edit(_draft with { LocalAgent = value }); }
    public string? LocalAgentExecutablePath
    {
        get => _draft.LocalAgentExecutablePath;
        set
        {
            var clean = string.IsNullOrWhiteSpace(value) ? null : value.Trim();
            Edit(_draft with { LocalAgentExecutablePath = clean });
        }
    }
    public string OpenAiBaseUrl { get => _draft.OpenAiBaseUrl; set => Edit(_draft with { OpenAiBaseUrl = value }); }
    public string OpenAiModel { get => _draft.OpenAiModel; set => Edit(_draft with { OpenAiModel = value }); }
    public string OllamaBaseUrl { get => _draft.OllamaBaseUrl; set => Edit(_draft with { OllamaBaseUrl = value }); }
    public string OllamaModel { get => _draft.OllamaModel; set => Edit(_draft with { OllamaModel = value }); }
    public string? CustomRulesFilePath
    {
        get => _draft.CustomRulesFilePath;
        set => Edit(_draft with { CustomRulesFilePath = string.IsNullOrWhiteSpace(value) ? null : value });
    }
    public bool ShowHiddenFiles { get => _draft.ShowHiddenFiles; set => Edit(_draft with { ShowHiddenFiles = value }); }
    public bool IsChineseDisplayNamesAvailable => !AppLocale.IsEnglish;
    public bool HasChineseRulesBundle => _rules.HasChineseRules;
    public bool HasChineseAliasPack => ChineseDisplayNameMapper.HasLoadedAliasPack();
    public int AliasPackCount => ChineseDisplayNameMapper.GetActiveAliasPack()?.TotalCount ?? 0;
    public int? AliasPackRevision => ChineseDisplayNameMapper.GetActiveAliasPack()?.Revision;
    public bool CanEnableChineseDisplayNames => !AppLocale.IsEnglish && (HasChineseRulesBundle || HasChineseAliasPack);
    public bool ShowChineseDisplayNames { get => _draft.ShowChineseDisplayNames; set => Edit(_draft with { ShowChineseDisplayNames = value }); }
    public bool ShowListDescriptions { get => _draft.ShowListDescriptions; set => Edit(_draft with { ShowListDescriptions = value }); }
    public bool ShowListNotes { get => _draft.ShowListNotes; set => Edit(_draft with { ShowListNotes = value }); }
    public EntrySortField DefaultSortField { get => _draft.DefaultSortField; set => Edit(_draft with { DefaultSortField = value }); }
    public bool DefaultSortDescending { get => _draft.DefaultSortDescending; set => Edit(_draft with { DefaultSortDescending = value }); }
    public bool SortDownloadsByModifiedDesc
    {
        get => _draft.SortDownloadsByModifiedDesc;
        set => Edit(_draft with { SortDownloadsByModifiedDesc = value });
    }
    public string ApiKeyInput
    {
        get => _key;
        set { if (Set(ref _key, value ?? "")) DraftChanged(); }
    }

    public bool HasSavedApiKey { get => _hasKey; private set => Set(ref _hasKey, value); }
    public IReadOnlyList<string> AvailableOllamaModels
    {
        get => _models;
        private set
        {
            // 可編輯的 ComboBox 換清單時會清空文字，並透過雙向綁定寫回空白的模型名稱。
            var model = OllamaModel;
            if (Set(ref _models, value)) OllamaModel = model;
        }
    }
    public bool IsTestingConnection { get => _testing; private set => Set(ref _testing, value); }
    public string? ConnectionTestMessage { get => _testMessage; private set => Set(ref _testMessage, value); }
    public bool ConnectionTestSucceeded { get => _succeeded; private set => Set(ref _succeeded, value); }
    public bool RulesLoaded => _rules.IsLoaded;
    public int RulesCount => _rules.Rules.Count;
    public int? RulesRevision => _rules.Revision;
    public string? RulesSourcePath => _rules.SourcePath;
    public string? RulesErrorMessage => _rules.ErrorMessage;
    public bool IsUpdatingRules { get => _updatingRules; private set => Set(ref _updatingRules, value); }
    public string? RuleUpdateMessage { get => _ruleUpdateMessage; private set => Set(ref _ruleUpdateMessage, value); }
    public bool RuleUpdateSucceeded { get => _ruleUpdateSucceeded; private set => Set(ref _ruleUpdateSucceeded, value); }
    public string DataDirectoryPath { get; }
    public string DatabasePath { get; }
    public bool IsCliDetected => _agentIntegration.IsCliDetected;
    public string? CliExecutablePath => _agentIntegration.CliExecutablePath;
    public string? CliDirectoryPath => _agentIntegration.CliDirectoryPath;
    public bool IsSkillDetected => _agentIntegration.IsSkillDetected;
    public string? SkillFilePath => _agentIntegration.SkillFilePath;
    public string? SkillDirectoryPath => _agentIntegration.SkillDirectoryPath;
    public string AgentSetupPrompt => _agentIntegration.AgentSetupPrompt;
    public string? StatusMessage { get => _status; private set => Set(ref _status, value); }
    public bool HasUnsavedChanges => _draft != _saved || ApiKeyInput.Length > 0;
    public bool CanEdit => !_disposed && !IsTestingConnection && !_loading && !IsUpdatingRules;

    public AsyncRelayCommand TestConnectionCommand { get; }
    public RelayCommand ClearApiKeyCommand { get; }
    public RelayCommand PickLocalAgentCommand { get; }
    public RelayCommand ClearLocalAgentPathCommand { get; }
    public RelayCommand PickCustomRulesCommand { get; }
    public RelayCommand ResetCustomRulesCommand { get; }
    public AsyncRelayCommand ReloadRulesCommand { get; }
    public AsyncRelayCommand CheckRuleUpdateCommand { get; }
    public RelayCommand OpenDataFolderCommand { get; }
    public RelayCommand CopyAgentPromptCommand { get; }
    public RelayCommand OpenCliFolderCommand { get; }
    public RelayCommand OpenSkillFolderCommand { get; }
    public AsyncRelayCommand SaveCommand { get; }

    private void Edit(AppSettings value, [CallerMemberName] string? property = null)
    {
        if (!Set(ref _draft, value, property)) return;
        if (property == nameof(OllamaBaseUrl)) AvailableOllamaModels = [];
        DraftChanged();
    }

    private void DraftChanged()
    {
        StatusMessage = null;
        ResetTest();
        Refresh();
    }

    private void ResetTest()
    {
        ConnectionTestMessage = null;
        ConnectionTestSucceeded = false;
    }

    private void Refresh()
    {
        Changed(nameof(CanEdit));
        Changed(nameof(HasUnsavedChanges));
        TestConnectionCommand.Refresh();
        ClearApiKeyCommand.Refresh();
        PickLocalAgentCommand.Refresh();
        ClearLocalAgentPathCommand.Refresh();
        PickCustomRulesCommand.Refresh();
        ResetCustomRulesCommand.Refresh();
        ReloadRulesCommand.Refresh();
        CheckRuleUpdateCommand.Refresh();
        SaveCommand.Refresh();
    }

    private void TryRun(Action action, string? failureMessage = null)
    {
        try { action(); }
        catch (Exception) when (failureMessage != null) { StatusMessage = failureMessage; }
        catch (Exception ex) { Report(ex); }
    }

    private void Report(Exception ex) => StatusMessage = ex is AiExplanationException
        ? ex.Message : AppLocale.Pick("操作失敗，請確認存取權限或 Windows 認證管理員。", "操作失败，请确认访问权限或 Windows 凭据管理器。", "The action failed. Check your permissions or Windows Credential Manager.");

    private void CheckKeyDestination()
    {
        if (_saved.OpenAiBaseUrl.TrimEnd('/') != OpenAiBaseUrl.TrimEnd('/')
            && string.IsNullOrWhiteSpace(ApiKeyInput) && _secrets.HasSecret(ISecretStore.OpenAiApiKey))
            throw new AiExplanationException(AppLocale.Pick("服務網址已變更，請重新輸入金鑰或先清除舊金鑰。", "服务网址已更改，请重新输入密钥或先清除旧密钥。", "The service address changed. Enter the key again or remove the old one first."));
    }

    private async Task TestAsync()
    {
        IsTestingConnection = true;
        ResetTest();
        Refresh();
        try
        {
            string? key = null;
            if (AiMode == AiConnectionMode.OpenAiCompatible)
            {
                CheckKeyDestination();
                key = string.IsNullOrWhiteSpace(ApiKeyInput) ? _secrets.GetSecret(ISecretStore.OpenAiApiKey) : ApiKeyInput.Trim();
            }
            var result = await _client.TestConnectionAsync(_draft, key, CancellationToken.None);
            AvailableOllamaModels = result.Models;
            ConnectionTestSucceeded = result.Succeeded;
            ConnectionTestMessage = result.Message;
        }
        catch (Exception ex)
        {
            ConnectionTestMessage = ex is AiExplanationException ? ex.Message : AppLocale.Pick("無法測試連線，請確認設定和金鑰。", "无法测试连接，请确认设置和密钥。", "Could not test the connection. Check your settings and key.");
        }
        finally { IsTestingConnection = false; Refresh(); }
    }

    public void CancelPending()
    {
        if (_disposed) return;
        _disposed = true;
        _updateCts?.Cancel();
        Refresh();
    }

    private async Task CheckRuleUpdateAsync()
    {
        using var update = new CancellationTokenSource();
        _updateCts = update;
        IsUpdatingRules = true;
        RuleUpdateMessage = null;
        RuleUpdateSucceeded = false;
        Refresh();
        try
        {
            var locale = AppLocale.PreferredRuleLocale;
            var updater = _ruleUpdater ?? new RuleBundleUpdater(
                new RuleUpdateOptions { CurrentAppVersion = ResolveAppVersion(), TargetLocale = locale });
            // A fallback bundle in another language does not mean this language is already installed.
            var fallback = _activeRulesPath == null && RulesSourcePath is { } source
                && System.IO.Path.GetFileName(source) != RuleBundleLoader.FileNameForLocale(locale);
            var result = await updater.UpdateAsync(fallback ? null : RulesRevision, update.Token);
            if (_disposed) return;
            if (!result.ShouldReloadLocalBundles)
            {
                RuleUpdateSucceeded = result.Succeeded;
                RuleUpdateMessage = result.Message;
                return;
            }

            var customPath = _activeRulesPath;
            var bundle = await Task.Run(() =>
            {
                var loaded = RuleBundleLoader.LoadDefaultWithInfo(customPath);
                var extraDir = string.IsNullOrWhiteSpace(customPath) ? null : System.IO.Path.GetDirectoryName(customPath);
                ChineseDisplayNameMapper.ReloadDefaultAliasPacks(extraDir != null ? [extraDir] : null);
                return loaded;
            }, update.Token);
            if (_disposed) return;
            if (!bundle.IsLoaded)
            {
                RuleUpdateMessage = AppLocale.Pick("規則已下載，但無法重新載入。已保留原有規則，請檢查規則檔位置。", "规则已下载，但无法重新加载。已保留原有规则，请检查规则文件位置。", "Rules were downloaded but could not be reloaded. Your current rules were kept; check the rules file location.");
                return;
            }
            SetRules(customPath, bundle);
            if (_disposed) return;
            _apply(null, bundle);
            RuleUpdateSucceeded = result.Succeeded;
            RuleUpdateMessage = result.Succeeded && !string.IsNullOrWhiteSpace(customPath)
                ? AppLocale.Pick("新規則已下載到預設位置，載入時仍會優先使用自訂規則檔。", "新规则已下载到默认位置，加载时仍会优先使用自定义规则文件。", "New rules were saved to the default location. Your custom rules file still takes priority.")
                : result.Message;
        }
        catch (OperationCanceledException) when (update.IsCancellationRequested) { }
        finally
        {
            _updateCts = null;
            IsUpdatingRules = false;
            Refresh();
        }
    }

    private static Version ResolveAppVersion()
    {
        var v = Assembly.GetEntryAssembly()?.GetName().Version;
        return v is { Major: > 0 } or { Minor: > 0 } ? new Version(v.Major, v.Minor, Math.Max(0, v.Build)) : new Version(0, 2, 4);
    }

    private void SetRules(string? customPath, RuleBundleLoadResult bundle)
    {
        _activeRulesPath = customPath;
        _rules = bundle;
        Changed(nameof(RulesLoaded));
        Changed(nameof(RulesCount));
        Changed(nameof(RulesRevision));
        Changed(nameof(RulesSourcePath));
        Changed(nameof(RulesErrorMessage));
        Changed(nameof(HasChineseRulesBundle));
        Changed(nameof(HasChineseAliasPack));
        Changed(nameof(AliasPackCount));
        Changed(nameof(AliasPackRevision));
        Changed(nameof(CanEnableChineseDisplayNames));
    }

    private async Task ApplyAsync(bool save)
    {
        _loading = true;
        Refresh();
        try
        {
            var draft = _draft;
            var languageChanged = save && draft.Language != _saved.Language;
            if (save)
            {
                HttpAiExplanationClient.ValidateBaseUrl(draft.OpenAiBaseUrl, AiConnectionMode.OpenAiCompatible);
                HttpAiExplanationClient.ValidateBaseUrl(draft.OllamaBaseUrl, AiConnectionMode.Ollama);
                CheckKeyDestination();
            }
            RuleBundleLoadResult? bundle = null;
            if (!save || draft.CustomRulesFilePath != _activeRulesPath || draft.CustomRulesFilePath != _saved.CustomRulesFilePath
                || languageChanged && string.IsNullOrWhiteSpace(draft.CustomRulesFilePath))
            {
                var locale = languageChanged
                    ? AppLocale.RuleLocaleFor(AppLocale.Resolve(draft.Language)) : AppLocale.PreferredRuleLocale;
                bundle = await Task.Run(() =>
                {
                    var loaded = RuleBundleLoader.LoadDefaultWithInfo(draft.CustomRulesFilePath, locale);
                    var extraDir = string.IsNullOrWhiteSpace(draft.CustomRulesFilePath) ? null
                        : System.IO.Path.GetDirectoryName(draft.CustomRulesFilePath);
                    ChineseDisplayNameMapper.ReloadDefaultAliasPacks(extraDir != null ? [extraDir] : null);
                    return loaded;
                });
                if (_disposed) return;
            }
            if (save)
            {
                var key = ApiKeyInput.Trim();
                string? existingKey = null;
                if (HasSavedApiKey)
                {
                    try { existingKey = _secrets.GetSecret(ISecretStore.OpenAiApiKey)?.Trim(); }
                    catch (Exception) { }
                }
                var secretValues = new[] { key, existingKey }
                    .Where(v => !string.IsNullOrEmpty(v)).Distinct(StringComparer.Ordinal).ToArray();
                var plainFields = new[] { draft.OpenAiBaseUrl, draft.OpenAiModel, draft.OllamaBaseUrl,
                    draft.OllamaModel, draft.LocalAgentExecutablePath, draft.CustomRulesFilePath }.Concat(draft.PinnedFolders);
                if (secretValues.Any(secret => plainFields.Any(field => field?.Contains(secret!) == true)))
                    throw new AiExplanationException(AppLocale.Pick("其他設定欄位包含金鑰，請移除後再儲存。", "其他设置字段包含密钥，请移除后再保存。", "Another setting contains your key. Remove it before saving."));
                _store.Save(draft);
                if (key.Length > 0)
                {
                    try { _secrets.SetSecret(ISecretStore.OpenAiApiKey, key); }
                    catch { _store.Save(_saved); throw; }
                    HasSavedApiKey = true;
                }
                ApiKeyInput = "";
                _saved = draft;
            }
            if (languageChanged)
            {
                AppLocale.SetLanguage(draft.Language);
                _agentIntegration = _agentIntegration with
                {
                    AgentSetupPrompt = AgentIntegrationLocator.BuildSetupPrompt(CliExecutablePath, SkillFilePath)
                };
                // Every computed text may differ now.
                Changed(string.Empty);
            }
            if (bundle != null) SetRules(draft.CustomRulesFilePath, bundle);
            if (!_disposed) _apply(save ? _saved : null, bundle);
            // 主程式此時已換好文字資源，再通知一次讓設定頁就地更新。
            if (languageChanged)
            {
                Changed(nameof(IsChineseDisplayNamesAvailable));
                Changed(nameof(HasChineseRulesBundle));
                Changed(nameof(HasChineseAliasPack));
                Changed(nameof(AliasPackCount));
                Changed(nameof(AliasPackRevision));
                Changed(nameof(CanEnableChineseDisplayNames));
                Changed(string.Empty);
            }
            StatusMessage = save ? AppLocale.Pick("設定已儲存。", "设置已保存。", "Settings saved.") : RulesLoaded ? AppLocale.Pick("規則已重新載入。", "规则已重新加载。", "Rules reloaded.") : AppLocale.Pick("無法載入規則。", "无法加载规则。", "Could not load the rules.");
        }
        finally { _loading = false; Refresh(); }
    }
}
