using System.Diagnostics;
using System.Text;
using DirTome.Core.Settings;
using DirTome.Core.Win32;
using DirTome.Core.Localization;

namespace DirTome.Core.Ai;

public sealed record LocalAgentExecutable(LocalAgentKind Kind, string DisplayName, string ExecutablePath);

public sealed class LocalAgentAiClient
{
    public const int MaxOutputBytes = 4 * 1024 * 1024;
    private static readonly string[] Extensions = [".exe", ".cmd", ".bat"];
    private readonly Func<string?> _getPathEnv;
    private readonly Func<string, bool> _isSafeFile;
    private readonly Func<LocalAgentExecutable, string, CancellationToken, Task<string>> _runner;

    public LocalAgentAiClient(
        Func<string?>? getPathEnv = null,
        Func<string, bool>? isSafeFile = null,
        Func<LocalAgentExecutable, string, CancellationToken, Task<string>>? runner = null)
    {
        _getPathEnv = getPathEnv ?? (() => Environment.GetEnvironmentVariable("PATH"));
        _isSafeFile = isSafeFile ?? DefaultIsSafeFile;
        _runner = runner ?? RunProcessAsync;
    }

    public static string DisplayNameOf(LocalAgentKind kind) => kind switch
    {
        LocalAgentKind.Antigravity => "Antigravity (agy)",
        LocalAgentKind.Claude => "Claude Code",
        LocalAgentKind.Codex => "Codex",
        LocalAgentKind.Gemini => "Gemini CLI",
        _ => AppLocale.Pick("自動偵測", "自动检测", "Auto-detect")
    };

    public IReadOnlyList<LocalAgentExecutable> DetectAvailable()
    {
        var list = new List<LocalAgentExecutable>();
        if (FindOnPath("agy") is { } agy) list.Add(new(LocalAgentKind.Antigravity, DisplayNameOf(LocalAgentKind.Antigravity), agy));
        if (FindOnPath("claude") is { } claude) list.Add(new(LocalAgentKind.Claude, DisplayNameOf(LocalAgentKind.Claude), claude));
        if (FindOnPath("codex") is { } codex) list.Add(new(LocalAgentKind.Codex, DisplayNameOf(LocalAgentKind.Codex), codex));
        if (FindOnPath("gemini") is { } gemini) list.Add(new(LocalAgentKind.Gemini, DisplayNameOf(LocalAgentKind.Gemini), gemini));
        return list;
    }

    public LocalAgentExecutable? Resolve(LocalAgentKind preferred, string? customExecutablePath = null) =>
        TryResolve(preferred, customExecutablePath, out _);

    private LocalAgentExecutable? TryResolve(LocalAgentKind preferred, string? customExecutablePath, out string? customError)
    {
        customError = null;
        if (!string.IsNullOrWhiteSpace(customExecutablePath))
        {
            var raw = customExecutablePath.Trim();
            if (raw.Length >= 2 && raw[0] == '"' && raw[^1] == '"') raw = raw[1..^1].Trim();
            if (raw.Contains('%')) raw = Environment.ExpandEnvironmentVariables(raw).Trim();
            string full;
            try
            {
                if (!Path.IsPathFullyQualified(raw))
                {
                    customError = AppLocale.Pick("手動指定的助理執行檔請填寫完整本機路徑。", "手动指定的助手可执行文件请填写完整本机路径。", "Enter the full local path of the assistant program.");
                    return null;
                }
                full = Path.GetFullPath(raw);
            }
            catch (Exception ex) when (ex is ArgumentException or NotSupportedException or PathTooLongException)
            {
                customError = AppLocale.Pick("無法辨識手動指定的助理執行檔路徑。", "无法识别手动指定的助手可执行文件路径。", "The assistant program path is not recognized.");
                return null;
            }
            if (!_isSafeFile(full))
            {
                customError = AppLocale.Pick("找不到手動指定的助理執行檔，或是檔案屬於連結／僅限雲端而無法執行。", "找不到手动指定的助手可执行文件，或该文件是链接／仅限云端而无法运行。", "The assistant program was not found, or it is a link or online-only file and cannot run.");
                return null;
            }
            var kind = preferred != LocalAgentKind.Auto ? preferred : InferKindFromFileName(Path.GetFileNameWithoutExtension(full));
            if (kind == LocalAgentKind.Auto)
            {
                customError = AppLocale.Pick("無法從檔名判斷助理類型，請在上方一併選擇對應的助理（Antigravity／Claude Code／Codex／Gemini CLI）。", "无法从文件名判断助手类型，请在上方一并选择对应的助手（Antigravity／Claude Code／Codex／Gemini CLI）。", "The assistant type cannot be told from the file name. Also choose it above (Antigravity, Claude Code, Codex or Gemini CLI).");
                return null;
            }
            return new(kind, DisplayNameOf(kind), full);
        }

        var available = DetectAvailable();
        return preferred switch
        {
            LocalAgentKind.Antigravity => available.FirstOrDefault(a => a.Kind == LocalAgentKind.Antigravity),
            LocalAgentKind.Claude => available.FirstOrDefault(a => a.Kind == LocalAgentKind.Claude),
            LocalAgentKind.Codex => available.FirstOrDefault(a => a.Kind == LocalAgentKind.Codex),
            LocalAgentKind.Gemini => available.FirstOrDefault(a => a.Kind == LocalAgentKind.Gemini),
            _ => available.FirstOrDefault()
        };
    }

    private static LocalAgentKind InferKindFromFileName(string name)
    {
        if (name.Contains("agy", StringComparison.OrdinalIgnoreCase)
            || name.Contains("antigravity", StringComparison.OrdinalIgnoreCase)) return LocalAgentKind.Antigravity;
        if (name.Contains("claude", StringComparison.OrdinalIgnoreCase)) return LocalAgentKind.Claude;
        if (name.Contains("codex", StringComparison.OrdinalIgnoreCase)) return LocalAgentKind.Codex;
        if (name.Contains("gemini", StringComparison.OrdinalIgnoreCase)) return LocalAgentKind.Gemini;
        return LocalAgentKind.Auto;
    }

    public Task<ConnectionTestResult> TestConnectionAsync(LocalAgentKind preferred, string? customExecutablePath = null)
    {
        var available = DetectAvailable();
        var chosen = TryResolve(preferred, customExecutablePath, out var customError);
        var names = available.Select(a => a.DisplayName).ToArray();
        if (chosen != null)
        {
            var sourceNote = !string.IsNullOrWhiteSpace(customExecutablePath)
                ? AppLocale.Pick("（使用手動指定路徑）", "（使用手动指定路径）", " (using the path you entered)")
                : available.Count > 1 ? AppLocale.Pick($"（本機共找到：{string.Join("、", names)}）", $"（本机共找到：{string.Join("、", names)}）", $" (found on this PC: {string.Join(", ", names)})") : "";
            return Task.FromResult(new ConnectionTestResult(true,
                AppLocale.Pick($"已偵測到本機 {chosen.DisplayName}，可以直接提問，不用填金鑰{sourceNote}。", $"已检测到本机 {chosen.DisplayName}，可以直接提问，不用填密钥{sourceNote}。", $"Found {chosen.DisplayName} on this PC. You can ask right away, no key needed{sourceNote}."), names));
        }
        if (customError != null) return Task.FromResult(new ConnectionTestResult(false, customError, names));

        var missing = preferred switch
        {
            LocalAgentKind.Antigravity => AppLocale.Pick("找不到本機的 Antigravity（agy）。請確認已安裝並加入 PATH，或在下方手動貼上執行檔路徑。", "找不到本机的 Antigravity（agy）。请确认已安装并加入 PATH，或在下方手动粘贴可执行文件路径。", "Antigravity (agy) was not found. Install it and add it to PATH, or paste its program path below."),
            LocalAgentKind.Claude => AppLocale.Pick("找不到本機的 Claude Code（claude）。請確認已安裝並加入 PATH，或在下方手動貼上執行檔路徑。", "找不到本机的 Claude Code（claude）。请确认已安装并加入 PATH，或在下方手动粘贴可执行文件路径。", "Claude Code (claude) was not found. Install it and add it to PATH, or paste its program path below."),
            LocalAgentKind.Codex => AppLocale.Pick("找不到本機的 Codex（codex）。請確認已安裝並加入 PATH，或在下方手動貼上執行檔路徑。", "找不到本机的 Codex（codex）。请确认已安装并加入 PATH，或在下方手动粘贴可执行文件路径。", "Codex (codex) was not found. Install it and add it to PATH, or paste its program path below."),
            LocalAgentKind.Gemini => AppLocale.Pick("找不到本機的 Gemini CLI（gemini）。請確認已安裝並加入 PATH，或在下方手動貼上執行檔路徑。", "找不到本机的 Gemini CLI（gemini）。请确认已安装并加入 PATH，或在下方手动粘贴可执行文件路径。", "Gemini CLI (gemini) was not found. Install it and add it to PATH, or paste its program path below."),
            _ => AppLocale.Pick("這台電腦目前沒有偵測到 Antigravity、Claude Code、Codex 或 Gemini CLI。你可以手動貼上執行檔路徑，或改用其他連線方式。", "这台电脑目前没有检测到 Antigravity、Claude Code、Codex 或 Gemini CLI。你可以手动粘贴可执行文件路径，或改用其他连接方式。", "Antigravity, Claude Code, Codex and Gemini CLI were not found on this PC. Paste a program path, or use another connection type.")
        };
        return Task.FromResult(new ConnectionTestResult(false, missing, names));
    }

    public Task<string> AskAsync(LocalAgentKind preferred, string prompt, CancellationToken ct) =>
        AskAsync(preferred, null, prompt, ct);

    public async Task<string> AskAsync(LocalAgentKind preferred, string? customExecutablePath, string prompt, CancellationToken ct)
    {
        if (string.IsNullOrWhiteSpace(prompt))
            throw new AiExplanationException(AppLocale.Pick("提問內容是空的。", "提问内容是空的。", "The question is empty."));
        var chosen = TryResolve(preferred, customExecutablePath, out var customError)
            ?? throw new AiExplanationException(customError ?? preferred switch
            {
                LocalAgentKind.Antigravity => AppLocale.Pick("找不到本機的 Antigravity（agy），請確認已安裝或手動指定路徑。", "找不到本机的 Antigravity（agy），请确认已安装或手动指定路径。", "Antigravity (agy) was not found. Install it or set the path manually."),
                LocalAgentKind.Claude => AppLocale.Pick("找不到本機的 Claude Code（claude），請確認已安裝或手動指定路徑。", "找不到本机的 Claude Code（claude），请确认已安装或手动指定路径。", "Claude Code (claude) was not found. Install it or set the path manually."),
                LocalAgentKind.Codex => AppLocale.Pick("找不到本機的 Codex（codex），請確認已安裝或手動指定路徑。", "找不到本机的 Codex（codex），请确认已安装或手动指定路径。", "Codex (codex) was not found. Install it or set the path manually."),
                LocalAgentKind.Gemini => AppLocale.Pick("找不到本機的 Gemini CLI（gemini），請確認已安裝或手動指定路徑。", "找不到本机的 Gemini CLI（gemini），请确认已安装或手动指定路径。", "Gemini CLI (gemini) was not found. Install it or set the path manually."),
                _ => AppLocale.Pick("找不到本機的 AI 助理（Antigravity／Claude Code／Codex／Gemini CLI），請先安裝或手動指定執行檔路徑。", "找不到本机的 AI 助手（Antigravity／Claude Code／Codex／Gemini CLI），请先安装或手动指定可执行文件路径。", "No local AI assistant (Antigravity, Claude Code, Codex or Gemini CLI) was found. Install one or set the program path.")
            });
        var answer = await _runner(chosen, prompt, ct).ConfigureAwait(false);
        if (string.IsNullOrWhiteSpace(answer))
            throw new AiExplanationException(AppLocale.Pick($"本機 {chosen.DisplayName} 沒有回傳內容，請稍後再試或檢查登入狀態。", $"本机 {chosen.DisplayName} 没有返回内容，请稍后再试或检查登录状态。", $"{chosen.DisplayName} returned nothing. Try again later or check that you are signed in."));
        return answer.Trim();
    }

    private string? FindOnPath(string commandName)
    {
        var pathEnv = _getPathEnv();
        if (string.IsNullOrWhiteSpace(pathEnv)) return null;
        foreach (var rawDir in pathEnv.Split(Path.PathSeparator, StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries))
        {
            var dir = rawDir.Trim('"');
            if (string.IsNullOrWhiteSpace(dir)) continue;
            foreach (var ext in Extensions)
            {
                string candidate;
                try { candidate = Path.GetFullPath(Path.Combine(dir, commandName + ext)); }
                catch (Exception ex) when (ex is ArgumentException or NotSupportedException or PathTooLongException) { continue; }
                if (_isSafeFile(candidate)) return candidate;
            }
        }
        return null;
    }

    private static bool DefaultIsSafeFile(string path) =>
        Win32FileMetadata.Read(path, out var missing) is { IsReparsePoint: false, IsCloudPlaceholder: false, IsDirectory: false }
        && !missing;

    private static async Task<string> RunProcessAsync(LocalAgentExecutable agent, string prompt, CancellationToken ct)
    {
        var workDir = Path.Combine(Path.GetTempPath(), "DirTome-agent-" + Guid.NewGuid().ToString("N"));
        Directory.CreateDirectory(workDir);
        var codexOutput = Path.Combine(workDir, "reply.txt");
        try
        {
            var psi = BuildStartInfo(agent, workDir, codexOutput);
            using var process = new Process { StartInfo = psi };
            try
            {
                if (!process.Start())
                    throw new AiExplanationException(AppLocale.Pick($"無法啟動本機 {agent.DisplayName}。", $"无法启动本机 {agent.DisplayName}。", $"Could not start {agent.DisplayName}."));
            }
            catch (Exception ex) when (ex is System.ComponentModel.Win32Exception or IOException)
            {
                throw new AiExplanationException(AppLocale.Pick($"無法啟動本機 {agent.DisplayName}，請確認執行檔可正常執行。", $"无法启动本机 {agent.DisplayName}，请确认可执行文件能正常运行。", $"Could not start {agent.DisplayName}. Check that the program runs."));
            }

            using var timeout = CancellationTokenSource.CreateLinkedTokenSource(ct);
            timeout.CancelAfter(TimeSpan.FromSeconds(180));
            using var killReg = timeout.Token.Register(() =>
            {
                try { if (!process.HasExited) process.Kill(entireProcessTree: true); }
                catch { }
            });

            var stdoutTask = ReadLimitedAsync(process.StandardOutput, MaxOutputBytes, timeout.Token);
            var stderrTask = ReadLimitedAsync(process.StandardError, 64 * 1024, timeout.Token);

            var fullPrompt = AppLocale.Pick("請只根據以下提供的文字資料，用繁體中文純文字精簡回答，不要使用 Markdown 標題，不要嘗試存取本機檔案，也不要建議刪除或判定可安全刪除。\n\n",
            "请只根据下面提供的文字数据，用简体中文纯文本简要回答，不要使用 Markdown 标题，不要尝试访问本机文件，也不要建议删除或判定可安全删除。\n\n",
            "Answer briefly in plain English using only the text below. Do not use Markdown headings, do not try to access local files, and do not suggest deleting or say it is safe to delete.\n\n") + prompt;
            await using (var writer = new StreamWriter(process.StandardInput.BaseStream, new UTF8Encoding(false), leaveOpen: false))
            {
                await writer.WriteAsync(fullPrompt.AsMemory(), timeout.Token).ConfigureAwait(false);
                await writer.FlushAsync(timeout.Token).ConfigureAwait(false);
            }

            await process.WaitForExitAsync(timeout.Token).ConfigureAwait(false);
            var stdout = await stdoutTask.ConfigureAwait(false);
            _ = await stderrTask.ConfigureAwait(false);

            if (process.ExitCode != 0)
                throw new AiExplanationException(AppLocale.Pick($"本機 {agent.DisplayName} 回傳錯誤（代碼 {process.ExitCode}），請確認已登入且額度足夠。", $"本机 {agent.DisplayName} 返回错误（代码 {process.ExitCode}），请确认已登录且额度充足。", $"{agent.DisplayName} returned an error (code {process.ExitCode}). Check that you are signed in and have quota left."));

            if (agent.Kind == LocalAgentKind.Codex && File.Exists(codexOutput))
            {
                var fileInfo = new FileInfo(codexOutput);
                if (fileInfo.Length > MaxOutputBytes)
                    throw new AiExplanationException(AppLocale.Pick($"本機 {agent.DisplayName} 回覆內容超過上限。", $"本机 {agent.DisplayName} 回复内容超过上限。", $"The reply from {agent.DisplayName} is too long."));
                var text = await File.ReadAllTextAsync(codexOutput, new UTF8Encoding(false), timeout.Token).ConfigureAwait(false);
                if (!string.IsNullOrWhiteSpace(text)) return text;
            }
            return stdout;
        }
        catch (OperationCanceledException) when (!ct.IsCancellationRequested)
        {
            throw new AiExplanationException(AppLocale.Pick($"等候本機 {agent.DisplayName} 回應逾時，請改用較小資料夾或稍後再試。", $"等待本机 {agent.DisplayName} 响应超时，请改用较小的文件夹或稍后再试。", $"Timed out waiting for {agent.DisplayName}. Try a smaller folder or try again later."));
        }
        finally
        {
            try { Directory.Delete(workDir, recursive: true); }
            catch { }
        }
    }

    internal static ProcessStartInfo BuildStartInfo(LocalAgentExecutable agent, string workDir, string codexOutputFile)
    {
        var ext = Path.GetExtension(agent.ExecutablePath);
        var isBatch = ext.Equals(".cmd", StringComparison.OrdinalIgnoreCase)
            || ext.Equals(".bat", StringComparison.OrdinalIgnoreCase);

        var psi = new ProcessStartInfo
        {
            WorkingDirectory = workDir,
            UseShellExecute = false,
            CreateNoWindow = true,
            RedirectStandardInput = true,
            RedirectStandardOutput = true,
            RedirectStandardError = true,
            StandardOutputEncoding = Encoding.UTF8,
            StandardErrorEncoding = Encoding.UTF8
        };

        if (!isBatch)
        {
            psi.FileName = agent.ExecutablePath;
            switch (agent.Kind)
            {
                case LocalAgentKind.Antigravity:
                    psi.ArgumentList.Add("--print");
                    psi.ArgumentList.Add("--sandbox");
                    psi.ArgumentList.Add("--mode");
                    psi.ArgumentList.Add("plan");
                    psi.ArgumentList.Add("--disable-slash-commands");
                    psi.ArgumentList.Add("--effort");
                    psi.ArgumentList.Add("low");
                    psi.ArgumentList.Add("--input-format");
                    psi.ArgumentList.Add("text");
                    psi.ArgumentList.Add("--output-format");
                    psi.ArgumentList.Add("text");
                    break;
                case LocalAgentKind.Claude:
                    psi.ArgumentList.Add("--print");
                    psi.ArgumentList.Add("--tools");
                    psi.ArgumentList.Add("");
                    psi.ArgumentList.Add("--disable-slash-commands");
                    psi.ArgumentList.Add("--no-session-persistence");
                    break;
                case LocalAgentKind.Gemini:
                    psi.ArgumentList.Add("--prompt");
                    psi.ArgumentList.Add("");
                    break;
                default:
                    psi.ArgumentList.Add("exec");
                    psi.ArgumentList.Add("--sandbox");
                    psi.ArgumentList.Add("read-only");
                    psi.ArgumentList.Add("--ephemeral");
                    psi.ArgumentList.Add("--skip-git-repo-check");
                    psi.ArgumentList.Add("--output-last-message");
                    psi.ArgumentList.Add(codexOutputFile);
                    psi.ArgumentList.Add("-");
                    break;
            }
            return psi;
        }

        if (agent.ExecutablePath.IndexOfAny(['"', '&', '|', '<', '>', '^', '%', '!']) >= 0
            || codexOutputFile.IndexOfAny(['"', '&', '|', '<', '>', '^', '%', '!']) >= 0)
            throw new AiExplanationException(AppLocale.Pick($"無法安全執行本機 {agent.DisplayName} 的路徑。", $"无法安全运行本机 {agent.DisplayName} 的路径。", $"The path of {agent.DisplayName} cannot be run safely."));

        psi.FileName = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.System), "cmd.exe");
        var inner = agent.Kind switch
        {
            LocalAgentKind.Antigravity => $"\"{agent.ExecutablePath}\" --print --sandbox --mode plan --disable-slash-commands --effort low --input-format text --output-format text",
            LocalAgentKind.Claude => $"\"{agent.ExecutablePath}\" --print --tools \"\" --disable-slash-commands --no-session-persistence",
            LocalAgentKind.Gemini => $"\"{agent.ExecutablePath}\" --prompt \"\"",
            _ => $"\"{agent.ExecutablePath}\" exec --sandbox read-only --ephemeral --skip-git-repo-check --output-last-message \"{codexOutputFile}\" -"
        };
        psi.Arguments = $"/d /s /c \"{inner}\"";
        return psi;
    }

    private static async Task<string> ReadLimitedAsync(StreamReader reader, int maxBytes, CancellationToken ct)
    {
        var sb = new StringBuilder();
        var buffer = new char[4096];
        var approxBytes = 0;
        while (true)
        {
            var read = await reader.ReadAsync(buffer.AsMemory(), ct).ConfigureAwait(false);
            if (read <= 0) break;
            approxBytes += Encoding.UTF8.GetByteCount(buffer, 0, read);
            if (approxBytes > maxBytes)
                throw new AiExplanationException(AppLocale.Pick("本機 AI 助理回覆內容過長，已停止讀取。", "本机 AI 助手回复内容过长，已停止读取。", "The assistant reply was too long, so reading stopped."));
            sb.Append(buffer, 0, read);
        }
        return sb.ToString();
    }
}
