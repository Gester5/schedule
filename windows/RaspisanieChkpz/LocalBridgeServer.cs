using System.Net;
using System.Net.Sockets;
using System.Reflection;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;

namespace RaspisanieChkpz;

/// <summary>
/// Локальный защищённый HTTP-сервер строго на 127.0.0.1:&lt;port&gt;:
/// - Использует детерминированный предпочтительный порт (47831..47839), чтобы localStorage WebView2 сохранялся между перезапусками;
/// - Защищён проверкой Origin, Sec-Fetch-Site и одноразовым секретным токеном X-Bridge-Token от межсайтовых атак;
/// - Отдаёт встроенный интерфейс (index.html, иконки, манифест) мгновенно и офлайн;
/// - Проксирует /sgo/* НАПРЯМУЮ на https://poo.susu.ru через NativeSgoClient (без VPN и таймаутов моста);
/// - Проксирует /edu/* НАПРЯМУЮ на https://edu.susu.ru (без CORS и без VPN);
/// - Перенаправляет /ai/*, /support/*, /tg/*, /sgo/group-benchmark на Netlify/Cloudflare Worker;
/// - Отдаёт живое /schedule.json через ScheduleWatcher.
/// </summary>
public sealed class LocalBridgeServer : IDisposable
{
    private static readonly string[] CloudBridges =
    [
        "https://chkpz-schedule.netlify.app",
        "https://chkpz-schedule-worker.chkpz-schedule.workers.dev"
    ];

    private const string EduOrigin = "https://edu.susu.ru";
    private const int PreferredPortStart = 47831;
    private const int PreferredPortEnd = 47839;
    private const int MaxRequestBodyBytes = 25 * 1024 * 1024; // 25 MB (фото/видео/PDF для ИИ)

    private readonly ScheduleWatcher _watcher;
    private readonly NativeSgoClient _sgo;
    private readonly HttpClient _upstreamHttp;
    private readonly CancellationTokenSource _cts = new();
    private readonly byte[] _bridgeTokenBytes;
    private HttpListener? _listener;
    private Task? _loopTask;
    private int _disposed;

    public int Port { get; private set; }
    public string BaseUrl => $"http://127.0.0.1:{Port}";
    public string BridgeToken { get; }

    public LocalBridgeServer(ScheduleWatcher watcher)
    {
        _watcher = watcher;
        _sgo = new NativeSgoClient();
        BridgeToken = Convert.ToHexString(RandomNumberGenerator.GetBytes(16)).ToLowerInvariant();
        _bridgeTokenBytes = Encoding.ASCII.GetBytes(BridgeToken);

        _upstreamHttp = new HttpClient(new SocketsHttpHandler
        {
            UseCookies = false,
            AllowAutoRedirect = false,
            AutomaticDecompression = DecompressionMethods.GZip | DecompressionMethods.Deflate,
            ConnectTimeout = TimeSpan.FromSeconds(10)
        })
        { Timeout = TimeSpan.FromSeconds(50) };
        _upstreamHttp.DefaultRequestHeaders.UserAgent.ParseAdd($"chkpz-schedule-windows/{AppSettings.AppVersion}");
    }

    public void Start()
    {
        // Пробуем фиксированный порт 47831..47839 напрямую через HttpListener (без TOCTOU), чтобы WebView2 сохранял localStorage!
        for (int p = PreferredPortStart; p <= PreferredPortEnd; p++)
        {
            if (TryBindPort(p))
            {
                _loopTask = Task.Run(() => AcceptLoopAsync(_cts.Token));
                return;
            }
        }
        // Резерв: если все 9 портов заняты, подбираем свободный эфемерный порт
        for (int attempt = 0; attempt < 5; attempt++)
        {
            int ephem = FindEphemeralPort();
            if (TryBindPort(ephem))
            {
                _loopTask = Task.Run(() => AcceptLoopAsync(_cts.Token));
                return;
            }
        }
        throw new InvalidOperationException("Не удалось запустить локальный мост на 127.0.0.1 (все порты заняты)");
    }

    private bool TryBindPort(int port)
    {
        var l = new HttpListener();
        l.Prefixes.Add($"http://127.0.0.1:{port}/");
        try
        {
            l.Start();
            _listener = l;
            Port = port;
            return true;
        }
        catch
        {
            try { l.Close(); } catch { }
            return false;
        }
    }

    private static int FindEphemeralPort()
    {
        using var tcp = new TcpListener(IPAddress.Loopback, 0);
        tcp.Start();
        return ((IPEndPoint)tcp.LocalEndpoint).Port;
    }

    private async Task AcceptLoopAsync(CancellationToken ct)
    {
        while (!ct.IsCancellationRequested)
        {
            var listener = _listener;
            if (listener == null) break;
            HttpListenerContext? ctx;
            try
            {
                if (!listener.IsListening) break;
                ctx = await listener.GetContextAsync();
            }
            catch
            {
                if (ct.IsCancellationRequested || Volatile.Read(ref _disposed) != 0) break;
                continue;
            }
            // Всегда передаём CancellationToken.None в Task.Run, чтобы гарантированно закрыть ctx.Response в finally!
            _ = Task.Run(() => HandleRequestSafeAsync(ctx, ct), CancellationToken.None);
        }
    }

    private bool IsAllowedOrigin(HttpListenerRequest req)
    {
        var origin = req.Headers["Origin"];
        if (!string.IsNullOrEmpty(origin) && !string.Equals(origin, BaseUrl, StringComparison.OrdinalIgnoreCase))
        {
            return false;
        }
        var secFetchSite = req.Headers["Sec-Fetch-Site"];
        if (string.Equals(secFetchSite, "cross-site", StringComparison.OrdinalIgnoreCase))
        {
            return false;
        }
        return true;
    }

    private bool HasValidBridgeToken(HttpListenerRequest req)
    {
        var raw = req.Headers["X-Bridge-Token"];
        if (string.IsNullOrEmpty(raw)) return false;
        var provided = Encoding.ASCII.GetBytes(raw);
        return provided.Length == _bridgeTokenBytes.Length &&
               CryptographicOperations.FixedTimeEquals(provided, _bridgeTokenBytes);
    }

    private static bool IsSafeSubPath(string subPath)
    {
        if (string.IsNullOrEmpty(subPath) || !subPath.StartsWith('/')) return false;
        if (subPath.StartsWith("//") || subPath.Contains('\\') || subPath.Contains("..") ||
            subPath.Contains('\r') || subPath.Contains('\n') || subPath.Contains('@'))
        {
            return false;
        }
        return true;
    }

    private static bool IsAllowedSgoPath(string subPath)
    {
        if (!IsSafeSubPath(subPath)) return false;
        var pathOnly = subPath.Split('?')[0];
        return pathOnly.StartsWith("/webapi/", StringComparison.OrdinalIgnoreCase) ||
               pathOnly.StartsWith("/asp/", StringComparison.OrdinalIgnoreCase);
    }

    private static bool IsAllowedEduPath(string subPath)
    {
        if (!IsSafeSubPath(subPath)) return false;
        var pathOnly = subPath.Split('?')[0];
        return pathOnly.Equals("/login/token.php", StringComparison.OrdinalIgnoreCase) ||
               pathOnly.Equals("/webservice/rest/server.php", StringComparison.OrdinalIgnoreCase);
    }

    private async Task HandleRequestSafeAsync(HttpListenerContext ctx, CancellationToken ct)
    {
        var req = ctx.Request;
        var res = ctx.Response;
        try
        {
            res.Headers["Vary"] = "Origin";
            if (!IsAllowedOrigin(req))
            {
                await WriteJsonAsync(res, 403, "{\"ok\":false,\"error\":\"Forbidden origin\"}", ct);
                return;
            }
            ApplyLoopbackCors(req, res);
            if (req.HttpMethod.Equals("OPTIONS", StringComparison.OrdinalIgnoreCase))
            {
                res.StatusCode = 204;
                return;
            }

            var path = req.Url?.AbsolutePath ?? "/";
            var pathAndQuery = req.Url?.PathAndQuery ?? "/";

            // 1. Встроенные статические ресурсы приложения (офлайн-готовность)
            if (path is "/" or "/index.html")
            {
                await ServeEmbeddedAsync(res, "RaspisanieChkpz.Web.index.html", "text/html; charset=utf-8", ct);
                return;
            }
            if (path == "/icon-512.png")
            {
                await ServeEmbeddedAsync(res, "RaspisanieChkpz.Web.icon-512.png", "image/png", ct);
                return;
            }
            if (path == "/icon-180.png")
            {
                await ServeEmbeddedAsync(res, "RaspisanieChkpz.Web.icon-180.png", "image/png", ct);
                return;
            }
            if (path == "/manifest.json")
            {
                await ServeEmbeddedAsync(res, "RaspisanieChkpz.Web.manifest.json", "application/manifest+json; charset=utf-8", ct);
                return;
            }
            if (path == "/health")
            {
                await WriteJsonAsync(res, 200, JsonSerializer.Serialize(new
                {
                    ok = true,
                    service = "chkpz-windows-bridge",
                    version = AppSettings.AppVersion,
                    directSgo = true,
                    directEdu = true
                }), ct);
                return;
            }

            // 2. Свежее расписание schedule.json
            if (path == "/schedule.json")
            {
                res.Headers["Cache-Control"] = "no-store, no-cache, must-revalidate, max-age=0";
                bool cachedOnly = string.Equals(req.QueryString["cached"], "1", StringComparison.Ordinal);
                var json = await _watcher.GetFreshScheduleJsonAsync(cachedOnly, ct);
                if (string.IsNullOrWhiteSpace(json))
                {
                    await WriteJsonAsync(res, 502, "{\"ok\":false,\"error\":\"Schedule unavailable\"}", ct);
                }
                else
                {
                    await WriteJsonAsync(res, 200, json, ct);
                }
                return;
            }

            // Все API-маршруты ниже требуют одноразовый токен запуска X-Bridge-Token (защита от localhost CSRF!)
            if (path.StartsWith("/sgo/", StringComparison.OrdinalIgnoreCase) ||
                path.StartsWith("/edu/", StringComparison.OrdinalIgnoreCase) ||
                path.StartsWith("/ai/", StringComparison.OrdinalIgnoreCase) ||
                path.StartsWith("/support/", StringComparison.OrdinalIgnoreCase) ||
                path.StartsWith("/tg/", StringComparison.OrdinalIgnoreCase))
            {
                if (!HasValidBridgeToken(req))
                {
                    await WriteJsonAsync(res, 403, "{\"ok\":false,\"error\":\"Invalid bridge token\"}", ct);
                    return;
                }
            }

            // 3. Прямой нативный Сетевой город (poo.susu.ru)
            if (path == "/sgo/full-sync")
            {
                var body = await ReadBodyStringAsync(req, ct);
                var (status, json) = await _sgo.HandleFullSyncAsync(body, ct);
                await WriteJsonAsync(res, status, json, ct);
                return;
            }
            if (path == "/sgo/official-report")
            {
                var body = await ReadBodyStringAsync(req, ct);
                var (status, json) = await _sgo.HandleOfficialReportAsync(body, ct);
                await WriteJsonAsync(res, status, json, ct);
                return;
            }
            if (path == "/sgo/class-average")
            {
                var body = await ReadBodyStringAsync(req, ct);
                var (status, json) = await _sgo.HandleClassAverageAsync(body, ct);
                await WriteJsonAsync(res, status, json, ct);
                return;
            }
            if (path == "/sgo/weights-batch")
            {
                var body = await ReadBodyStringAsync(req, ct);
                var (status, json) = await _sgo.HandleWeightsBatchAsync(body, ct);
                await WriteJsonAsync(res, status, json, ct);
                return;
            }
            if (path == "/sgo/group-benchmark")
            {
                await ForwardToCloudBridgeAsync(req, res, pathAndQuery, ct);
                return;
            }
            if (path.StartsWith("/sgo/", StringComparison.OrdinalIgnoreCase))
            {
                var target = pathAndQuery["/sgo".Length..];
                if (!IsAllowedSgoPath(target))
                {
                    await WriteJsonAsync(res, 403, "{\"ok\":false,\"error\":\"Path not allowed\"}", ct);
                    return;
                }
                var bodyBytes = req.HttpMethod.Equals("POST", StringComparison.OrdinalIgnoreCase)
                    ? await ReadBodyBytesAsync(req, ct) : null;
                await _sgo.HandleGenericProxyAsync(
                    target, req.HttpMethod,
                    req.Headers["X-Sgo-Cookie"],
                    req.Headers["X-Sgo-At"] ?? req.Headers["at"],
                    req.ContentType,
                    bodyBytes, res, ct);
                return;
            }

            // 4. Прямой нативный Электронный ЮУрГУ (edu.susu.ru)
            if (path.StartsWith("/edu/", StringComparison.OrdinalIgnoreCase))
            {
                var sub = pathAndQuery["/edu".Length..];
                if (!IsAllowedEduPath(sub))
                {
                    await WriteJsonAsync(res, 403, "{\"ok\":false,\"error\":\"Edu path not allowed\"}", ct);
                    return;
                }
                await ForwardDirectAsync(req, res, EduOrigin + sub, ct);
                return;
            }

            // 5. Облачные сервисы: ИИ-помощник (/ai/*), Поддержка (/support/*), Telegram (/tg/*)
            if (path.StartsWith("/ai/", StringComparison.OrdinalIgnoreCase) ||
                path.StartsWith("/support/", StringComparison.OrdinalIgnoreCase) ||
                path.StartsWith("/tg/", StringComparison.OrdinalIgnoreCase))
            {
                if (!IsSafeSubPath(pathAndQuery))
                {
                    await WriteJsonAsync(res, 400, "{\"ok\":false,\"error\":\"Bad path\"}", ct);
                    return;
                }
                await ForwardToCloudBridgeAsync(req, res, pathAndQuery, ct);
                return;
            }

            await WriteJsonAsync(res, 404, "{\"ok\":false,\"error\":\"Not found\"}", ct);
        }
        catch (InvalidOperationException ex) when (ex.Message.Contains("too large", StringComparison.OrdinalIgnoreCase))
        {
            try { await WriteJsonAsync(res, 413, "{\"ok\":false,\"error\":\"Запрос слишком большой (лимит 25 МБ)\"}", CancellationToken.None); } catch { }
        }
        catch (OperationCanceledException) when (!ct.IsCancellationRequested)
        {
            try { await WriteJsonAsync(res, 504, "{\"ok\":false,\"error\":\"Превышено время ожидания удалённого сервера\"}", CancellationToken.None); } catch { }
        }
        catch (Exception ex)
        {
            try
            {
                await WriteJsonAsync(res, 502, JsonSerializer.Serialize(new { ok = false, error = ex.Message }), CancellationToken.None);
            }
            catch { }
        }
        finally
        {
            try { res.Close(); } catch { }
        }
    }

    private async Task ForwardToCloudBridgeAsync(HttpListenerRequest req, HttpListenerResponse res, string pathAndQuery, CancellationToken ct)
    {
        var bodyBytes = req.HttpMethod.Equals("POST", StringComparison.OrdinalIgnoreCase)
            ? await ReadBodyBytesAsync(req, ct) : null;
        Exception? lastErr = null;
        (int status, string contentType, byte[] bytes)? last5xx = null;

        foreach (var bridge in CloudBridges)
        {
            try
            {
                using var msg = new HttpRequestMessage(new HttpMethod(req.HttpMethod), bridge + pathAndQuery);
                msg.Headers.TryAddWithoutValidation("Origin", "https://gester5.github.io");
                msg.Headers.TryAddWithoutValidation("Accept", "application/json, text/plain, */*");
                if (bodyBytes != null)
                {
                    var c = new ByteArrayContent(bodyBytes);
                    c.Headers.TryAddWithoutValidation("Content-Type", string.IsNullOrWhiteSpace(req.ContentType)
                        ? "application/json; charset=utf-8" : req.ContentType);
                    msg.Content = c;
                }
                using var up = await _upstreamHttp.SendAsync(msg, HttpCompletionOption.ResponseContentRead, ct);
                var bytes = await up.Content.ReadAsByteArrayAsync(ct);
                int status = (int)up.StatusCode;
                string cType = up.Content.Headers.ContentType?.ToString() ?? "application/json; charset=utf-8";
                if (status >= 500)
                {
                    // Если мост вернул структурированный JSON-ответ от Worker (или 504 таймаут после ~38с),
                    // не тратим 10+ секунд на заблокированный в РФ workers.dev.
                    // Но при быстром 502 «Upstream bridge temporarily unavailable» от Netlify-прокси — пробуем резервный мост.
                    if (cType.Contains("application/json", StringComparison.OrdinalIgnoreCase) && bytes.Length > 0)
                    {
                        var prefix = Encoding.UTF8.GetString(bytes, 0, Math.Min(bytes.Length, 256)).TrimStart('\uFEFF', ' ', '\t', '\r', '\n');
                        bool isNetlifyTransport502 = status == 502 && prefix.Contains("Upstream bridge temporarily unavailable", StringComparison.OrdinalIgnoreCase);
                        if (prefix.StartsWith('{') && !isNetlifyTransport502)
                        {
                            await WriteBytesAsync(res, status, cType, bytes, ct);
                            return;
                        }
                    }
                    last5xx = (status, cType, bytes);
                    continue;
                }
                await WriteBytesAsync(res, status, cType, bytes, ct);
                return;
            }
            catch (OperationCanceledException) when (ct.IsCancellationRequested)
            {
                throw;
            }
            catch (Exception ex)
            {
                lastErr = ex;
            }
        }
        if (last5xx is var (st5, ct5, b5))
        {
            await WriteBytesAsync(res, st5, ct5, b5, ct);
            return;
        }
        await WriteJsonAsync(res, 502, JsonSerializer.Serialize(new
        {
            ok = false,
            error = lastErr?.Message ?? "Не удалось связаться с облачным сервером"
        }), ct);
    }

    private async Task ForwardDirectAsync(HttpListenerRequest req, HttpListenerResponse res, string targetUrl, CancellationToken ct)
    {
        var bodyBytes = req.HttpMethod.Equals("POST", StringComparison.OrdinalIgnoreCase)
            ? await ReadBodyBytesAsync(req, ct) : null;
        using var cts = CancellationTokenSource.CreateLinkedTokenSource(ct);
        cts.CancelAfter(TimeSpan.FromSeconds(22));
        using var msg = new HttpRequestMessage(new HttpMethod(req.HttpMethod), targetUrl);
        msg.Headers.TryAddWithoutValidation("Accept", "application/json, text/plain, */*");
        if (bodyBytes != null)
        {
            var c = new ByteArrayContent(bodyBytes);
            c.Headers.TryAddWithoutValidation("Content-Type", string.IsNullOrWhiteSpace(req.ContentType)
                ? "application/x-www-form-urlencoded; charset=UTF-8" : req.ContentType);
            msg.Content = c;
        }
        using var up = await _upstreamHttp.SendAsync(msg, HttpCompletionOption.ResponseContentRead, cts.Token);
        var bytes = await up.Content.ReadAsByteArrayAsync(cts.Token);
        await WriteBytesAsync(res, (int)up.StatusCode, up.Content.Headers.ContentType?.ToString() ?? "application/json; charset=utf-8", bytes, ct);
    }

    private void ApplyLoopbackCors(HttpListenerRequest req, HttpListenerResponse res)
    {
        var origin = req.Headers["Origin"];
        if (string.Equals(origin, BaseUrl, StringComparison.OrdinalIgnoreCase))
        {
            res.Headers["Access-Control-Allow-Origin"] = BaseUrl;
        }
        res.Headers["Access-Control-Allow-Methods"] = "GET, POST, OPTIONS";
        res.Headers["Access-Control-Allow-Headers"] = "Content-Type, Accept, X-Bridge-Token, X-Sgo-Cookie, X-Sgo-At, at";
        res.Headers["Access-Control-Expose-Headers"] = "X-Sgo-Set-Cookie, X-Sgo-Location";
    }

    private static async Task ServeEmbeddedAsync(HttpListenerResponse res, string resourceName, string contentType, CancellationToken ct)
    {
        using var stream = Assembly.GetExecutingAssembly().GetManifestResourceStream(resourceName);
        if (stream == null)
        {
            res.StatusCode = 404;
            return;
        }
        res.StatusCode = 200;
        res.ContentType = contentType;
        res.Headers["Cache-Control"] = "no-cache";
        res.ContentLength64 = stream.Length;
        await stream.CopyToAsync(res.OutputStream, ct);
    }

    private static async Task WriteBytesAsync(HttpListenerResponse res, int status, string contentType, byte[] bytes, CancellationToken ct)
    {
        res.StatusCode = status;
        if (status is 204 or 304)
        {
            res.ContentLength64 = 0;
            return;
        }
        res.ContentType = contentType;
        res.ContentLength64 = bytes.Length;
        if (bytes.Length > 0)
        {
            await res.OutputStream.WriteAsync(bytes, ct);
        }
    }

    private static Task WriteJsonAsync(HttpListenerResponse res, int status, string json, CancellationToken ct)
    {
        var bytes = Encoding.UTF8.GetBytes(json);
        return WriteBytesAsync(res, status, "application/json; charset=utf-8", bytes, ct);
    }

    private static async Task<byte[]> ReadBodyBytesAsync(HttpListenerRequest req, CancellationToken ct)
    {
        if (req.ContentLength64 > MaxRequestBodyBytes)
            throw new InvalidOperationException("Request body too large");

        using var ms = new MemoryStream();
        var buf = new byte[16384];
        int total = 0;
        int read;
        while ((read = await req.InputStream.ReadAsync(buf, ct)) > 0)
        {
            total += read;
            if (total > MaxRequestBodyBytes)
                throw new InvalidOperationException("Request body too large");
            ms.Write(buf, 0, read);
        }
        return ms.ToArray();
    }

    private static async Task<string> ReadBodyStringAsync(HttpListenerRequest req, CancellationToken ct)
    {
        var bytes = await ReadBodyBytesAsync(req, ct);
        return Encoding.UTF8.GetString(bytes);
    }

    public void Dispose()
    {
        if (Interlocked.Exchange(ref _disposed, 1) != 0) return;
        try { _cts.Cancel(); } catch { }
        try { _listener?.Stop(); } catch { }
        try { _listener?.Close(); } catch { }
        try { _sgo.Dispose(); } catch { }
        try { _upstreamHttp.Dispose(); } catch { }
        try { _cts.Dispose(); } catch { }
    }
}
