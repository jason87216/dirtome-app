using System.Net;
using System.Net.Http.Headers;
using System.Net.Http.Json;
using System.Text.Json;
using DirTome.Core.Settings;
using DirTome.Core.Localization;

namespace DirTome.Core.Ai;

public sealed record ConnectionTestResult(bool Succeeded, string Message, IReadOnlyList<string> Models);
public sealed class AiExplanationException(string message) : Exception(message);

public interface IAiExplanationClient
{
    Task<string> AskAsync(AppSettings settings, string? apiKey, string prompt, CancellationToken ct);
    Task<ConnectionTestResult> TestConnectionAsync(AppSettings settings, string? apiKey, CancellationToken ct);
}

public sealed class HttpAiExplanationClient(HttpClient? client = null, LocalAgentAiClient? localAgent = null) : IAiExplanationClient
{
    private static readonly HttpClient Shared = new(new HttpClientHandler { AllowAutoRedirect = false });
    private readonly LocalAgentAiClient _localAgent = localAgent ?? new LocalAgentAiClient();

    public static Uri ValidateBaseUrl(string url, AiConnectionMode mode)
    {
        if (!Uri.TryCreate(url, UriKind.Absolute, out var uri) || uri.Host.Length == 0
            || uri.UserInfo.Length > 0 || uri.Query.Length > 0 || uri.Fragment.Length > 0
            || uri.Scheme != "https" && !(uri.Scheme == "http"
                && (mode == AiConnectionMode.Ollama || uri.Host is "localhost" or "127.0.0.1")))
            throw new AiExplanationException(mode == AiConnectionMode.Ollama
                ? AppLocale.Pick("請填寫 HTTP 或 HTTPS 的 Ollama 服務網址。", "请填写 HTTP 或 HTTPS 的 Ollama 服务网址。", "Enter an HTTP or HTTPS address for Ollama.") : AppLocale.Pick("請填寫 HTTPS 服務網址。只有本機服務可用 HTTP。", "请填写 HTTPS 服务网址。只有本机服务可用 HTTP。", "Enter an HTTPS service address. HTTP is only allowed for local services."));
        return uri;
    }

    public async Task<string> AskAsync(AppSettings settings, string? apiKey, string prompt, CancellationToken ct)
    {
        if (settings.AiMode == AiConnectionMode.LocalAgent)
            return await _localAgent.AskAsync(settings.LocalAgent, settings.LocalAgentExecutablePath, prompt, ct).ConfigureAwait(false);
        var root = await SendAsync(settings, apiKey, prompt, ct).ConfigureAwait(false);
        if (settings.AiMode == AiConnectionMode.OpenAiCompatible)
        {
            if (Field(root, "choices") is not { ValueKind: JsonValueKind.Array } choices || choices.GetArrayLength() == 0)
                throw InvalidResponse();
            root = choices[0];
        }
        var content = Field(Field(root, "message"), "content");
        if (content.ValueKind != JsonValueKind.String || string.IsNullOrWhiteSpace(content.GetString()))
            throw InvalidResponse();
        return content.GetString()!.Trim();
    }

    public async Task<ConnectionTestResult> TestConnectionAsync(AppSettings settings, string? apiKey, CancellationToken ct)
    {
        if (settings.AiMode == AiConnectionMode.LocalAgent)
            return await _localAgent.TestConnectionAsync(settings.LocalAgent, settings.LocalAgentExecutablePath).ConfigureAwait(false);
        try
        {
            var root = await SendAsync(settings, apiKey, null, ct).ConfigureAwait(false);
            if (settings.AiMode == AiConnectionMode.OpenAiCompatible)
            {
                if (Field(root, "data").ValueKind != JsonValueKind.Array) throw InvalidResponse();
                return new(true, AppLocale.Pick("已連上服務，金鑰可用。", "已连接服务，密钥可用。", "Connected. The key works."), []);
            }
            if (Field(root, "models") is not { ValueKind: JsonValueKind.Array } models) throw InvalidResponse();
            var names = models.EnumerateArray().Select(x => Field(x, "name"))
                .Where(x => x.ValueKind == JsonValueKind.String).Select(x => x.GetString()!).ToArray();
            var found = names.Contains(settings.OllamaModel) || names.Contains(settings.OllamaModel + ":latest");
            return new(found, found ? AppLocale.Pick("已連上 Ollama，指定的模型可以使用。", "已连接 Ollama，指定的模型可以使用。", "Connected to Ollama. The selected model is available.") : AppLocale.Pick("已連上 Ollama，請下載或選擇可用的模型。", "已连接 Ollama，请下载或选择可用的模型。", "Connected to Ollama. Download or choose an available model."), names);
        }
        catch (AiExplanationException ex) { return new(false, ex.Message, []); }
    }

    private static JsonElement Field(JsonElement element, string key) =>
        element.ValueKind == JsonValueKind.Object && element.TryGetProperty(key, out var field) ? field : default;

    private static AiExplanationException InvalidResponse() => new(AppLocale.Pick("無法讀取服務回覆，請確認服務網址與模型。", "无法读取服务回复，请确认服务网址和模型。", "The service reply could not be read. Check the address and model."));

    private async Task<JsonElement> SendAsync(AppSettings settings, string? key, string? prompt, CancellationToken ct)
    {
        var openAi = settings.AiMode == AiConnectionMode.OpenAiCompatible;
        if (!openAi && settings.AiMode != AiConnectionMode.Ollama)
            throw new AiExplanationException(AppLocale.Pick("請先選擇直連服務。", "请先选择直连服务。", "Choose a direct service first."));
        var url = ValidateBaseUrl(openAi ? settings.OpenAiBaseUrl : settings.OllamaBaseUrl, settings.AiMode);
        var endpoint = openAi ? (prompt == null ? "models" : "chat/completions")
            : (prompt == null ? "api/tags" : "api/chat");
        using var request = new HttpRequestMessage(prompt == null ? HttpMethod.Get : HttpMethod.Post,
            url.AbsoluteUri.TrimEnd('/') + "/" + endpoint);
        if (openAi)
        {
            if (string.IsNullOrWhiteSpace(key)) throw new AiExplanationException(AppLocale.Pick("請先在設定中填入 API 金鑰。", "请先在设置中填写 API 密钥。", "Enter an API key in Settings first."));
            if (key.Any(ch => ch <= ' ' || ch > '~')) throw new AiExplanationException(AppLocale.Pick("金鑰格式不正確。", "密钥格式不正确。", "The API key format is not valid."));
            request.Headers.Authorization = new AuthenticationHeaderValue("Bearer", key);
        }
        if (prompt != null)
        {
            var model = openAi ? settings.OpenAiModel : settings.OllamaModel;
            if (string.IsNullOrWhiteSpace(model)) throw new AiExplanationException(AppLocale.Pick("請先填寫模型名稱。", "请先填写模型名称。", "Enter a model name first."));
            var messages = new[]
            {
                new { role = "system", content = AppLocale.Pick("請用繁體中文純文字精簡解釋檔案與資料夾用途，不要使用 Markdown 標題，不要建議刪除或判定安全燈號。", "请用简体中文纯文本简要解释文件和文件夹用途，不要使用 Markdown 标题，不要建议删除或判定安全灯号。", "Briefly explain what files and folders are for, in plain English. Do not use Markdown headings, suggest deleting, or assign a safety light.") },
                new { role = "user", content = prompt }
            };
            request.Content = openAi ? JsonContent.Create(new { model, messages })
                : JsonContent.Create(new { model, messages, stream = false });
        }

        using var timeout = CancellationTokenSource.CreateLinkedTokenSource(ct);
        timeout.CancelAfter(TimeSpan.FromSeconds(60));
        try
        {
            using var response = await (client ?? Shared).SendAsync(request, timeout.Token).ConfigureAwait(false);
            if (!response.IsSuccessStatusCode)
                throw new AiExplanationException(response.StatusCode switch
                {
                    HttpStatusCode.Unauthorized or HttpStatusCode.Forbidden => AppLocale.Pick("無法通過驗證，請確認金鑰與使用權限。", "无法通过验证，请确认密钥和使用权限。", "Sign-in failed. Check the key and its permissions."),
                    HttpStatusCode.NotFound => AppLocale.Pick("找不到服務或模型，請確認網址和模型名稱。", "找不到服务或模型，请确认网址和模型名称。", "Service or model not found. Check the address and model name."),
                    _ => AppLocale.Pick($"服務暫時無法回應（{(int)response.StatusCode}），請稍後重試。", $"服务暂时无法响应（{(int)response.StatusCode}），请稍后重试。", $"The service is not responding ({(int)response.StatusCode}). Try again later.")
                });
            var bytes = await response.Content.ReadAsByteArrayAsync(timeout.Token).ConfigureAwait(false);
            return JsonSerializer.Deserialize<JsonElement>(bytes);
        }
        catch (OperationCanceledException) when (!ct.IsCancellationRequested)
        { throw new AiExplanationException(AppLocale.Pick("等候服務回應逾時，請稍後重試。", "等待服务响应超时，请稍后重试。", "Timed out waiting for the service. Try again later.")); }
        catch (HttpRequestException)
        { throw new AiExplanationException(openAi ? AppLocale.Pick("無法連線，請確認網路與服務網址。", "无法连接，请确认网络和服务网址。", "Cannot connect. Check your network and the service address.") : AppLocale.Pick("無法連上 Ollama，請確認服務已啟動及網址正確。", "无法连接 Ollama，请确认服务已启动且网址正确。", "Cannot connect to Ollama. Check that it is running and the address is correct.")); }
        catch (JsonException) { throw InvalidResponse(); }
    }
}
