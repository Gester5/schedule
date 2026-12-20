using System.Globalization;
using System.Net;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using System.Text.RegularExpressions;

namespace RaspisanieChkpz;

/// <summary>
/// Прямой нативный клиент Сетевого города (https://poo.susu.ru) на C# для Windows:
/// работает напрямую с ПК студента без VPN, без посредников и без ограничений Cloudflare/Netlify.
/// </summary>
public sealed class NativeSgoClient : IDisposable
{
    private const string SgoOrigin = "https://poo.susu.ru";
    private const string SgoPortalUrl = "https://poo.susu.ru/?AL=Y";
    private const string SgoUa = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";

    private readonly HttpClient _http;
    private readonly Encoding _cp1251;

    private sealed class SgoSessionState
    {
        public int Cid = 2, Sid = 74, Pid = 1, Cn = 3, Sft = 2;
        public string SchoolName = "Политех.отделение МпК";
        public string SchoolFullName = "";
        public string At = "";
        public string Ver = "";
        public int StudentId = -1;
        public int YearId = -1;
        public string StudentName = "";
        public string ServerDateFormat = "d.M.yy";
        public string ServerVersion = "5.23";
        public JsonElement? AssignTypes = null;
    }

    private sealed record InternalResp(int Code, string Body, string Location, List<string> SetCookies);

    public NativeSgoClient()
    {
        Encoding.RegisterProvider(CodePagesEncodingProvider.Instance);
        _cp1251 = Encoding.GetEncoding(1251);
        var handler = new SocketsHttpHandler
        {
            AllowAutoRedirect = false,
            UseCookies = false,
            AutomaticDecompression = DecompressionMethods.GZip | DecompressionMethods.Deflate,
            PooledConnectionLifetime = TimeSpan.FromMinutes(3),
            ConnectTimeout = TimeSpan.FromSeconds(10)
        };
        _http = new HttpClient(handler) { Timeout = Timeout.InfiniteTimeSpan };
    }

    public static byte[] SgoCp1251Bytes(string s)
    {
        var outBytes = new byte[s.Length];
        for (int i = 0; i < s.Length; i++)
        {
            int c = s[i];
            int b = c switch
            {
                >= 0 and <= 255 => c,
                >= 1040 and <= 1103 => c - 848,
                1025 => 168, // Ё
                1105 => 184, // ё
                8470 => 185, // №
                _ => 0
            };
            outBytes[i] = (byte)(b & 0xFF);
        }
        return outBytes;
    }

    private static string SgoMd5Hex(string s)
    {
        var hash = MD5.HashData(SgoCp1251Bytes(s));
        return Convert.ToHexString(hash).ToLowerInvariant();
    }

    private static string FormBodyUtf8(Dictionary<string, string> fields)
    {
        var sb = new StringBuilder();
        bool first = true;
        foreach (var (k, v) in fields)
        {
            if (!first) sb.Append('&');
            first = false;
            sb.Append(Uri.EscapeDataString(k)).Append('=').Append(Uri.EscapeDataString(v));
        }
        return sb.ToString();
    }

    private static string UrlEncCp1251(string s)
    {
        var bytes = SgoCp1251Bytes(s);
        var sb = new StringBuilder(bytes.Length * 2);
        foreach (var b in bytes)
        {
            if ((b >= 'A' && b <= 'Z') || (b >= 'a' && b <= 'z') || (b >= '0' && b <= '9') ||
                b == '-' || b == '_' || b == '.' || b == '*')
            {
                sb.Append((char)b);
            }
            else if (b == ' ')
            {
                sb.Append('+');
            }
            else
            {
                sb.Append('%').Append(b.ToString("X2", CultureInfo.InvariantCulture));
            }
        }
        return sb.ToString();
    }

    private static string FormBodyCp1251(Dictionary<string, string> fields)
    {
        var sb = new StringBuilder();
        bool first = true;
        foreach (var (k, v) in fields)
        {
            if (!first) sb.Append('&');
            first = false;
            sb.Append(UrlEncCp1251(k)).Append('=').Append(UrlEncCp1251(v));
        }
        return sb.ToString();
    }

    private static Dictionary<string, string> CloneCookies(JsonElement? el)
    {
        var jar = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
        if (el is { ValueKind: JsonValueKind.Object } obj)
        {
            foreach (var p in obj.EnumerateObject())
            {
                var val = p.Value.ValueKind == JsonValueKind.String ? p.Value.GetString() : p.Value.ToString();
                if (!string.IsNullOrWhiteSpace(p.Name) && val != null) jar[p.Name] = val;
            }
        }
        return jar;
    }

    private static void CaptureCookies(Dictionary<string, string> jar, IEnumerable<string> setCookies)
    {
        lock (jar)
        {
            foreach (var raw in setCookies)
            {
                var first = raw.Split(';')[0].Trim();
                int eq = first.IndexOf('=');
                if (eq <= 0) continue;
                var k = first[..eq].Trim();
                var v = first[(eq + 1)..].Trim();
                if (string.IsNullOrEmpty(k)) continue;
                if (string.IsNullOrEmpty(v) && Regex.IsMatch(raw, @"max-age\s*=\s*0|expires=.*1970", RegexOptions.IgnoreCase))
                    jar.Remove(k);
                else
                    jar[k] = v;
            }
        }
    }

    private static string BuildCookieHeader(Dictionary<string, string> jar)
    {
        lock (jar)
        {
            return string.Join("; ", jar.Select(kv => $"{kv.Key}={kv.Value}"));
        }
    }

    private string DecodeSgoBytes(byte[] bytes, string contentTypeHeader)
    {
        bool isCp1251 = contentTypeHeader.Contains("1251", StringComparison.OrdinalIgnoreCase);
        if (!isCp1251 && bytes.Length > 0)
        {
            var headAscii = Encoding.Latin1.GetString(bytes, 0, Math.Min(bytes.Length, 2048));
            if (headAscii.Contains("windows-1251", StringComparison.OrdinalIgnoreCase) ||
                headAscii.Contains("cp1251", StringComparison.OrdinalIgnoreCase))
            {
                isCp1251 = true;
            }
        }
        return isCp1251 ? _cp1251.GetString(bytes) : Encoding.UTF8.GetString(bytes);
    }

    private async Task<InternalResp> InternalFetchAsync(
        Dictionary<string, string> jar,
        string at,
        string path,
        string method = "GET",
        string? body = null,
        string contentType = "application/x-www-form-urlencoded; charset=UTF-8",
        bool useAuth = true,
        bool allowSecRetry = true,
        string? referer = null,
        int timeoutMs = 12000,
        CancellationToken ct = default)
    {
        using var cts = CancellationTokenSource.CreateLinkedTokenSource(ct);
        cts.CancelAfter(Math.Max(1200, timeoutMs));

        using var req = new HttpRequestMessage(new HttpMethod(method), SgoOrigin + path);
        req.Headers.TryAddWithoutValidation("User-Agent", SgoUa);
        req.Headers.TryAddWithoutValidation("Referer", referer ?? SgoPortalUrl);
        req.Headers.TryAddWithoutValidation("Origin", SgoOrigin);
        req.Headers.TryAddWithoutValidation("X-Requested-With", "XMLHttpRequest");
        req.Headers.TryAddWithoutValidation("Accept", "application/json, text/plain, text/html, */*");

        var ck = BuildCookieHeader(jar);
        if (!string.IsNullOrEmpty(ck)) req.Headers.TryAddWithoutValidation("Cookie", ck);
        if (useAuth && !string.IsNullOrEmpty(at)) req.Headers.TryAddWithoutValidation("at", at);

        if (method.Equals("POST", StringComparison.OrdinalIgnoreCase))
        {
            var mediaType = contentType.Split(';')[0].Trim();
            var isCp1251 = contentType.Contains("1251", StringComparison.OrdinalIgnoreCase);
            req.Content = new StringContent(body ?? "", isCp1251 ? _cp1251 : Encoding.UTF8, mediaType);
        }

        using var resp = await _http.SendAsync(req, HttpCompletionOption.ResponseContentRead, cts.Token);
        var setCookies = resp.Headers.TryGetValues("Set-Cookie", out var scVals) ? scVals.ToList() : new List<string>();
        CaptureCookies(jar, setCookies);
        var loc = resp.Headers.Location?.ToString() ?? "";

        var bytes = await resp.Content.ReadAsByteArrayAsync(cts.Token);
        var respCt = resp.Content.Headers.ContentType?.ToString() ?? "";
        var text = DecodeSgoBytes(bytes, respCt);

        int code = (int)resp.StatusCode;
        bool isSecWarn = (code == 200 && text.Length < 1500 && text.Contains("SecurityWarning.asp", StringComparison.OrdinalIgnoreCase))
            || (code is >= 300 and < 400 && loc.Contains("SecurityWarning.asp", StringComparison.OrdinalIgnoreCase));
        if (allowSecRetry && isSecWarn && !string.IsNullOrEmpty(at))
        {
            try
            {
                await InternalFetchAsync(
                    jar, at, "/asp/SecurityWarning.asp", "POST",
                    FormBodyUtf8(new() { ["at"] = at, ["WarnType"] = "2" }),
                    useAuth: true, allowSecRetry: false, timeoutMs: 4500, ct: ct
                );
            }
            catch when (!ct.IsCancellationRequested) { }
            return await InternalFetchAsync(jar, at, path, method, body, contentType, useAuth, false, referer, timeoutMs, ct);
        }

        return new InternalResp(code, text, loc, setCookies);
    }

    private static JsonDocument? SafeParseJson(string raw)
    {
        if (string.IsNullOrWhiteSpace(raw)) return null;
        var t = raw.Trim();
        if (!t.StartsWith('{') && !t.StartsWith('[')) return null;
        try { return JsonDocument.Parse(t); } catch { return null; }
    }

    private static string CleanIsoDate(string? raw)
    {
        if (string.IsNullOrWhiteSpace(raw)) return "";
        var m = Regex.Match(raw, @"^(\d{4}-\d{2}-\d{2})");
        return m.Success ? m.Groups[1].Value : "";
    }

    private static string GetStr(JsonElement el, string prop, string def = "")
    {
        if (el.ValueKind == JsonValueKind.Object && el.TryGetProperty(prop, out var v))
        {
            if (v.ValueKind == JsonValueKind.String) return v.GetString() ?? def;
            if (v.ValueKind is JsonValueKind.Number or JsonValueKind.True or JsonValueKind.False) return v.ToString();
        }
        return def;
    }

    private static int GetInt(JsonElement el, string prop, int def = 0)
    {
        if (el.ValueKind == JsonValueKind.Object && el.TryGetProperty(prop, out var v))
        {
            if (v.ValueKind == JsonValueKind.Number && v.TryGetInt32(out int i)) return i;
            if (v.ValueKind == JsonValueKind.String && int.TryParse(v.GetString(), out int si)) return si;
        }
        return def;
    }

    private static void ApplyInitStudents(SgoSessionState sess, JsonElement ij)
    {
        int curKey = GetInt(ij, "currentStudentId", 0);
        if (!ij.TryGetProperty("students", out var stEl)) return;
        var list = new List<JsonElement>();
        if (stEl.ValueKind == JsonValueKind.Array)
        {
            foreach (var item in stEl.EnumerateArray()) list.Add(item);
        }
        else if (stEl.ValueKind == JsonValueKind.Object)
        {
            foreach (var p in stEl.EnumerateObject()) list.Add(p.Value);
        }
        if (list.Count == 0) return;

        JsonElement picked = list[0];
        bool found = false;
        foreach (var item in list)
        {
            if (GetInt(item, "studentId", -1) == curKey)
            {
                picked = item;
                found = true;
                break;
            }
        }
        if (!found && curKey >= 0 && curKey < list.Count) picked = list[curKey];
        sess.StudentId = GetInt(picked, "studentId", -1);
        var nk = GetStr(picked, "nickName", GetStr(picked, "name")).Trim();
        if (!string.IsNullOrEmpty(nk)) sess.StudentName = nk;
    }

    public async Task<(int Status, string JsonBody)> HandleFullSyncAsync(string reqBody, CancellationToken ct)
    {
        using var reqDoc = SafeParseJson(reqBody);
        if (reqDoc == null) return (400, JsonSerializer.Serialize(new { ok = false, error = "Invalid JSON" }));
        var req = reqDoc.RootElement;

        string un = GetStr(req, "username").Trim();
        string rawPw = GetStr(req, "password");
        string pwMd5In = GetStr(req, "pwMd5").Trim().ToLowerInvariant();
        string pwMd5 = Regex.IsMatch(pwMd5In, "^[0-9a-f]{32}$") ? pwMd5In : (!string.IsNullOrEmpty(rawPw) ? SgoMd5Hex(rawPw) : "");
        int pwLen = GetInt(req, "pwLen", rawPw.Length);
        if (pwLen <= 0 || pwLen > 64) pwLen = rawPw.Length > 0 ? Math.Min(64, rawPw.Length) : 32;
        int schoolId = GetInt(req, "schoolId", 3);
        if (schoolId <= 0) schoolId = 3;

        if (string.IsNullOrEmpty(un) || string.IsNullOrEmpty(pwMd5))
            return (400, JsonSerializer.Serialize(new { ok = false, error = "Введите логин и пароль" }));

        var jar = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
        var sess = new SgoSessionState
        {
            SchoolName = schoolId == 2 ? "МпК ЮУрГУ" : "Политех.отделение МпК"
        };

        // Жёсткий общий бюджет 16.5с (< 19с клиентского таймаута JS) — гарантирует быстрый чистый ответ без ретрая и коллизий IIS!
        var syncDeadline = DateTime.UtcNow.AddSeconds(16.5);
        int SyncRem(int capMs)
        {
            int left = (int)(syncDeadline - DateTime.UtcNow).TotalMilliseconds;
            return left < 1200 ? 0 : Math.Min(capMs, left);
        }
        int AuthRem(int capMs, int floorMs = 2200)
        {
            int left = (int)(syncDeadline - DateTime.UtcNow).TotalMilliseconds;
            return Math.Max(floorMs, Math.Min(capMs, left));
        }

        try
        {
            // 1. Авторизация напрямую с ПК на poo.susu.ru
            try
            {
                var pr = await InternalFetchAsync(jar, "", "/webapi/prepareloginform", useAuth: false, timeoutMs: AuthRem(2400, 1500), ct: ct);
                using var pjDoc = pr.Code == 200 ? SafeParseJson(pr.Body) : null;
                if (pjDoc != null)
                {
                    var pj = pjDoc.RootElement;
                    if (pj.TryGetProperty("cid", out _)) sess.Cid = GetInt(pj, "cid", sess.Cid);
                    if (pj.TryGetProperty("sid", out _)) sess.Sid = GetInt(pj, "sid", sess.Sid);
                    if (pj.TryGetProperty("pid", out _)) sess.Pid = GetInt(pj, "pid", sess.Pid);
                    if (pj.TryGetProperty("cn", out _)) sess.Cn = GetInt(pj, "cn", sess.Cn);
                    if (pj.TryGetProperty("sft", out _)) sess.Sft = GetInt(pj, "sft", sess.Sft);
                    if (pj.TryGetProperty("schools", out var schs) && schs.ValueKind == JsonValueKind.Array)
                    {
                        foreach (var sc in schs.EnumerateArray())
                        {
                            if (GetInt(sc, "id") == schoolId)
                            {
                                var nm = GetStr(sc, "name").Trim();
                                if (!string.IsNullOrEmpty(nm)) sess.SchoolName = nm;
                            }
                        }
                    }
                }
            }
            catch when (!ct.IsCancellationRequested) { }

            try { await InternalFetchAsync(jar, "", "/webapi/logindata", useAuth: false, timeoutMs: AuthRem(3500, 1800), ct: ct); }
            catch when (!ct.IsCancellationRequested) { }

            var gd = await InternalFetchAsync(jar, "", "/webapi/auth/getdata", "POST", "", useAuth: false, timeoutMs: AuthRem(6500, 3000), ct: ct);
            if (gd.Code != 200 || string.IsNullOrWhiteSpace(gd.Body))
                return (502, JsonSerializer.Serialize(new { ok = false, error = $"Сервер poo.susu.ru вернул HTTP {gd.Code} на этапе авторизации" }));
            using var ajDoc = SafeParseJson(gd.Body);
            if (ajDoc == null) return (502, JsonSerializer.Serialize(new { ok = false, error = "Не удалось получить параметры входа с poo.susu.ru" }));

            string salt = GetStr(ajDoc.RootElement, "salt");
            string lt = GetStr(ajDoc.RootElement, "lt");
            string ver = GetStr(ajDoc.RootElement, "ver");
            if (string.IsNullOrEmpty(salt))
                return (502, JsonSerializer.Serialize(new { ok = false, error = "Не удалось получить параметры входа с poo.susu.ru" }));
            sess.Ver = ver;

            string pw2 = SgoMd5Hex(salt + pwMd5);
            string pw = pw2[..Math.Min(pwLen, pw2.Length)];
            var form = FormBodyUtf8(new()
            {
                ["LoginType"] = "1",
                ["cid"] = sess.Cid.ToString(CultureInfo.InvariantCulture),
                ["sid"] = sess.Sid.ToString(CultureInfo.InvariantCulture),
                ["pid"] = sess.Pid.ToString(CultureInfo.InvariantCulture),
                ["cn"] = sess.Cn.ToString(CultureInfo.InvariantCulture),
                ["sft"] = sess.Sft.ToString(CultureInfo.InvariantCulture),
                ["scid"] = schoolId.ToString(CultureInfo.InvariantCulture),
                ["UN"] = un,
                ["PW"] = pw,
                ["lt"] = lt,
                ["pw2"] = pw2,
                ["ver"] = ver
            });

            var lr = await InternalFetchAsync(jar, "", "/webapi/login", "POST", form, useAuth: false, timeoutMs: AuthRem(9000, 4000), ct: ct);
            if (lr.Code is 400 or 401 or 409)
            {
                using var ej = SafeParseJson(lr.Body);
                var msg = ej != null ? GetStr(ej.RootElement, "message", "Неверный логин или пароль") : "Неверный логин или пароль";
                return (200, JsonSerializer.Serialize(new { ok = false, authError = true, error = msg }));
            }
            if (lr.Code < 200 || lr.Code >= 300 || string.IsNullOrWhiteSpace(lr.Body))
                return (502, JsonSerializer.Serialize(new { ok = false, error = $"Ошибка входа poo.susu.ru (HTTP {lr.Code})" }));

            using var ljDoc = SafeParseJson(lr.Body);
            if (ljDoc == null) return (502, JsonSerializer.Serialize(new { ok = false, error = "Некорректный ответ входа poo.susu.ru" }));
            var lj = ljDoc.RootElement;
            string at = GetStr(lj, "at");
            if (string.IsNullOrEmpty(at))
            {
                var errMsg = GetStr(lj, "errorMessage", GetStr(lj, "message", "Неверный логин или пароль"));
                return (200, JsonSerializer.Serialize(new { ok = false, authError = true, error = errMsg }));
            }
            sess.At = at;
            if (lj.TryGetProperty("accountInfo", out var ai) && ai.TryGetProperty("user", out var u))
            {
                var nm = GetStr(u, "name").Trim();
                if (!string.IsNullOrEmpty(nm)) sess.StudentName = nm;
            }
            if (GetStr(lj, "entryPoint").Contains("SecurityWarning", StringComparison.OrdinalIgnoreCase))
            {
                try
                {
                    await InternalFetchAsync(jar, sess.At, "/asp/SecurityWarning.asp", "POST",
                        FormBodyUtf8(new() { ["at"] = sess.At, ["WarnType"] = "2" }),
                        allowSecRetry: false, timeoutMs: AuthRem(4000, 1800), ct: ct);
                }
                catch when (!ct.IsCancellationRequested) { }
            }

            // 2. Профиль и учебный год (последовательно, без конфликта ASP.NET SessionState)
            var initR = await InternalFetchAsync(jar, sess.At, "/webapi/student/diary/init", timeoutMs: AuthRem(5500, 2500), ct: ct);
            if (initR.Code == 401) return (200, JsonSerializer.Serialize(new { ok = false, authError = true, error = "Сессия отклонена сервером" }));
            using (var ij = initR.Code == 200 ? SafeParseJson(initR.Body) : null)
            {
                if (ij != null) ApplyInitStudents(sess, ij.RootElement);
            }

            var yrR = await InternalFetchAsync(jar, sess.At, "/webapi/years/current", timeoutMs: AuthRem(4500, 2200), ct: ct);
            using (var yj = yrR.Code == 200 ? SafeParseJson(yrR.Body) : null)
            {
                if (yj != null)
                {
                    int yid = GetInt(yj.RootElement, "id", -1);
                    if (yid > 0) sess.YearId = yid;
                }
            }

            if (sess.StudentId <= 0 || sess.YearId <= 0 || SyncRem(3200) > 0)
            {
                try
                {
                    int tCx = (sess.StudentId <= 0 || sess.YearId <= 0) ? AuthRem(3500, 2000) : SyncRem(3200);
                    var cxR = await InternalFetchAsync(jar, sess.At, "/webapi/context", timeoutMs: tCx, ct: ct);
                    using var cj = cxR.Code == 200 ? SafeParseJson(cxR.Body) : null;
                    if (cj != null)
                    {
                        if (sess.YearId <= 0) sess.YearId = GetInt(cj.RootElement, "schoolYearId", GetInt(cj.RootElement, "yearId", -1));
                        if (sess.StudentId <= 0) sess.StudentId = GetInt(cj.RootElement, "userId", -1);
                        var df = GetStr(cj.RootElement, "dateFormat").Trim();
                        if (!string.IsNullOrEmpty(df)) sess.ServerDateFormat = df;
                        var sv = GetStr(cj.RootElement, "version").Trim();
                        if (!string.IsNullOrEmpty(sv)) sess.ServerVersion = sv;
                    }
                }
                catch when (!ct.IsCancellationRequested) { }
            }

            if (sess.StudentId <= 0)
            {
                try
                {
                    var retryInit = await InternalFetchAsync(jar, sess.At, "/webapi/student/diary/init", timeoutMs: AuthRem(4500, 2000), ct: ct);
                    using var rij = retryInit.Code == 200 ? SafeParseJson(retryInit.Body) : null;
                    if (rij != null) ApplyInitStudents(sess, rij.RootElement);
                }
                catch when (!ct.IsCancellationRequested) { }
            }
            if (sess.YearId <= 0)
            {
                try
                {
                    var ylR = await InternalFetchAsync(jar, sess.At, "/webapi/mysettings/yearlist", timeoutMs: AuthRem(4000, 2000), ct: ct);
                    using var ylj = ylR.Code == 200 ? SafeParseJson(ylR.Body) : null;
                    if (ylj != null && ylj.RootElement.ValueKind == JsonValueKind.Array && ylj.RootElement.GetArrayLength() > 0)
                        sess.YearId = GetInt(ylj.RootElement[0], "id", -1);
                }
                catch when (!ct.IsCancellationRequested) { }
            }
            if (sess.StudentId <= 0 || sess.YearId <= 0)
                return (502, JsonSerializer.Serialize(new { ok = false, error = "Сервер poo.susu.ru не вернул профиль студента — повторите вход" }));

            int tCard = SyncRem(2800);
            if (tCard > 0)
            {
                try
                {
                    var scR = await InternalFetchAsync(jar, sess.At, $"/webapi/schools/{schoolId}/card", timeoutMs: tCard, ct: ct);
                    using var scj = scR.Code == 200 ? SafeParseJson(scR.Body) : null;
                    if (scj != null && scj.RootElement.TryGetProperty("commonInfo", out var ci))
                    {
                        var fn = GetStr(ci, "fullSchoolName").Trim();
                        if (!string.IsNullOrEmpty(fn)) sess.SchoolFullName = fn;
                    }
                }
                catch when (!ct.IsCancellationRequested) { }
            }

            int tTypes = SyncRem(2800);
            if (tTypes > 0)
            {
                JsonDocument? trDoc = null;
                try
                {
                    var trR = await InternalFetchAsync(jar, sess.At, "/webapi/grade/assignment/types?all=false", timeoutMs: tTypes, ct: ct);
                    trDoc = trR.Code == 200 ? SafeParseJson(trR.Body) : null;
                    if (trDoc != null && trDoc.RootElement.ValueKind == JsonValueKind.Array)
                        sess.AssignTypes = trDoc.RootElement.Clone();
                }
                catch when (!ct.IsCancellationRequested) { }
                finally { trDoc?.Dispose(); }
            }

            // 3. Дневник (весь семестр → при задержке быстрый 3-недельный запрос с diaryTruncated=true) + долги + лента
            var now = DateTime.Now;
            string termStart = GetStr(req, "termStartIso").Trim();
            if (string.IsNullOrEmpty(termStart))
            {
                termStart = now.Month >= 9
                    ? $"{now.Year}-09-01"
                    : (now.Month == 1 && now.Day <= 15 ? $"{now.Year - 1}-09-01" : $"{now.Year}-01-01");
            }
            int diffMon = ((int)now.DayOfWeek + 6) % 7;
            var mon = now.Date.AddDays(-diffMon);
            string termEnd = GetStr(req, "termEndIso").Trim();
            if (string.IsNullOrEmpty(termEnd)) termEnd = mon.AddDays(13).ToString("yyyy-MM-dd", CultureInfo.InvariantCulture);

            string diaryQs = $"studentId={sess.StudentId}&yearId={sess.YearId}&weekStart={termStart}&weekEnd={termEnd}&withLaAssigns=true&withPastMandatory=true";
            JsonElement? diaryJson = null;
            int tDiary = SyncRem(6500);
            if (tDiary > 0)
            {
                try
                {
                    var dr = await InternalFetchAsync(jar, sess.At, $"/webapi/student/diary?{diaryQs}", timeoutMs: tDiary, ct: ct);
                    using var dj = dr.Code == 200 ? SafeParseJson(dr.Body) : null;
                    if (dj != null) diaryJson = dj.RootElement.Clone();
                }
                catch when (!ct.IsCancellationRequested) { }
            }

            bool diaryTruncated = !HasDiaryLessons(diaryJson);
            int tRetry = SyncRem(4500);
            if (diaryTruncated && tRetry > 0)
            {
                try
                {
                    string rQs = $"studentId={sess.StudentId}&yearId={sess.YearId}&weekStart={mon.AddDays(-14):yyyy-MM-dd}&weekEnd={mon.AddDays(6):yyyy-MM-dd}&withLaAssigns=true&withPastMandatory=true";
                    var rr = await InternalFetchAsync(jar, sess.At, $"/webapi/student/diary?{rQs}", timeoutMs: tRetry, ct: ct);
                    using var rj = rr.Code == 200 ? SafeParseJson(rr.Body) : null;
                    if (rj != null) diaryJson = rj.RootElement.Clone();
                }
                catch when (!ct.IsCancellationRequested) { }
            }

            JsonElement? overduesJson = null, annJson = null, mailJson = null;
            int tOv = SyncRem(4200);
            if (tOv > 0)
            {
                try
                {
                    var or = await InternalFetchAsync(jar, sess.At,
                        $"/webapi/student/diary/pastMandatory?studentId={sess.StudentId}&yearId={sess.YearId}&weekStart={termStart}&weekEnd={termEnd}",
                        timeoutMs: tOv, ct: ct);
                    using var oj = or.Code == 200 ? SafeParseJson(or.Body) : null;
                    if (oj != null) overduesJson = oj.RootElement.Clone();
                }
                catch when (!ct.IsCancellationRequested) { }
            }

            int tAnn = SyncRem(2800);
            if (tAnn >= 1800)
            {
                try
                {
                    var ar = await InternalFetchAsync(jar, sess.At, "/webapi/announcements?take=20", timeoutMs: tAnn, ct: ct);
                    using var aj2 = ar.Code == 200 ? SafeParseJson(ar.Body) : null;
                    if (aj2 != null) annJson = aj2.RootElement.Clone();
                }
                catch when (!ct.IsCancellationRequested) { }
            }

            int tMail = SyncRem(2500);
            if (tMail >= 1600)
            {
                try
                {
                    var mr = await InternalFetchAsync(jar, sess.At, "/webapi/mail/messages?folder=1&page=1&pageSize=12", timeoutMs: tMail, ct: ct);
                    using var mj = mr.Code == 200 ? SafeParseJson(mr.Body) : null;
                    if (mj != null) mailJson = mj.RootElement.Clone();
                }
                catch when (!ct.IsCancellationRequested) { }
            }

            var payload = new
            {
                ok = true,
                cookies = jar,
                at = sess.At,
                ver = sess.Ver,
                studentId = sess.StudentId,
                yearId = sess.YearId,
                pclid = "",
                schoolName = sess.SchoolName,
                schoolFullName = sess.SchoolFullName,
                studentName = sess.StudentName,
                serverDateFormat = sess.ServerDateFormat,
                serverVersion = sess.ServerVersion,
                assignTypes = sess.AssignTypes,
                termStart,
                termEnd,
                diaryTruncated,
                officialTermName = "",
                officialHtml = "",
                classOverallGpa = (double?)null,
                classSubjectGpas = new Dictionary<string, double>(),
                diaryJson,
                overduesJson,
                announcementsJson = annJson,
                mailsJson = mailJson
            };
            return (200, JsonSerializer.Serialize(payload));
        }
        catch (OperationCanceledException) when (!ct.IsCancellationRequested)
        {
            return (504, JsonSerializer.Serialize(new { ok = false, error = "Сервер poo.susu.ru слишком долго отвечает (timeout)" }));
        }
        catch (Exception ex) when (!ct.IsCancellationRequested)
        {
            return (502, JsonSerializer.Serialize(new { ok = false, error = $"Ошибка подключения к poo.susu.ru: {ex.Message}" }));
        }
    }

    private static bool HasDiaryLessons(JsonElement? el)
    {
        if (el is not { ValueKind: JsonValueKind.Object } obj) return false;
        if (!obj.TryGetProperty("weekDays", out var wds) || wds.ValueKind != JsonValueKind.Array) return false;
        foreach (var wd in wds.EnumerateArray())
        {
            if (wd.TryGetProperty("lessons", out var ls) && ls.ValueKind == JsonValueKind.Array && ls.GetArrayLength() > 0)
                return true;
        }
        return false;
    }

    private async Task<string> RunSignalRReportHtmlAsync(
        Dictionary<string, string> jar, SgoSessionState sess, string reportId, string reqBody, CancellationToken ct)
    {
        const string connData = "[{\"name\":\"queuehub\"}]";
        string verQs = !string.IsNullOrEmpty(sess.Ver) ? $"&_={Uri.EscapeDataString(sess.Ver)}" : "";
        var negR = await InternalFetchAsync(jar, sess.At,
            $"/webapi/signalr/negotiate?clientProtocol=1.5&connectionData={Uri.EscapeDataString(connData)}&at={Uri.EscapeDataString(sess.At)}{verQs}",
            timeoutMs: 7000, ct: ct);
        using var negDoc = negR.Code == 200 ? SafeParseJson(negR.Body) : null;
        if (negDoc == null) return "";
        string connToken = GetStr(negDoc.RootElement, "ConnectionToken").Trim();
        string connId = GetStr(negDoc.RootElement, "ConnectionId").Trim();
        if (string.IsNullOrEmpty(connToken)) return "";

        var vp = sess.ServerVersion.Split('.');
        int maj = vp.Length > 0 && int.TryParse(vp[0], out int m1) ? m1 : 5;
        int min = vp.Length > 1 && int.TryParse(vp[1], out int m2) ? m2 : 23;
        bool isV24 = maj > 5 || (maj == 5 && min >= 24);
        string[] qEps = isV24
            ? [$"/webapi/v2/reports/{reportId}/queue", $"/webapi/reports/{reportId}/queue"]
            : [$"/webapi/reports/{reportId}/queue", $"/webapi/v2/reports/{reportId}/queue"];

        long taskId = -1;
        foreach (var ep in qEps)
        {
            var qr = await InternalFetchAsync(jar, sess.At, ep, "POST", reqBody,
                contentType: "application/json; charset=UTF-8", timeoutMs: 8000, ct: ct);
            using var qj = qr.Code == 200 ? SafeParseJson(qr.Body) : null;
            if (qj != null && qj.RootElement.TryGetProperty("taskId", out var tidEl) && tidEl.TryGetInt64(out long tid) && tid > 0)
            {
                taskId = tid;
                break;
            }
        }
        if (taskId <= 0) return "";

        string tidChar = string.IsNullOrEmpty(connId) ? "1" : connId[..1];
        string srQs = $"transport=longPolling&clientProtocol=1.5&connectionData={Uri.EscapeDataString(connData)}&connectionToken={Uri.EscapeDataString(connToken)}&tid={Uri.EscapeDataString(tidChar)}&at={Uri.EscapeDataString(sess.At)}{verQs}";
        var connR = await InternalFetchAsync(jar, sess.At, $"/webapi/signalr/connect?{srQs}", "POST", "", timeoutMs: 8000, ct: ct);
        using var connDoc = connR.Code == 200 ? SafeParseJson(connR.Body) : null;
        if (connDoc == null) return "";
        string msgId = GetStr(connDoc.RootElement, "C");

        var startR = await InternalFetchAsync(jar, sess.At, $"/webapi/signalr/start?{srQs}", timeoutMs: 7000, ct: ct);
        if (startR.Code != 200) return "";

        object[] sendArgs = isV24 ? [taskId, "report-v2"] : [taskId];
        string sendPayload = JsonSerializer.Serialize(new { I = 0, H = "queuehub", M = "StartTask", A = sendArgs });
        try
        {
            await InternalFetchAsync(jar, sess.At, $"/webapi/signalr/send?{srQs}", "POST",
                $"data={Uri.EscapeDataString(sendPayload)}", timeoutMs: 7000, ct: ct);
        }
        catch when (!ct.IsCancellationRequested) { }

        string fileCode = "";
        var deadline = DateTime.UtcNow.AddSeconds(15);
        try
        {
            for (int i = 0; i < 10 && DateTime.UtcNow < deadline; i++)
            {
                int left = (int)(deadline - DateTime.UtcNow).TotalMilliseconds;
                if (left < 1200) break;
                var pollR = await InternalFetchAsync(jar, sess.At, $"/webapi/signalr/poll?{srQs}", "POST",
                    FormBodyUtf8(new() { ["messageId"] = msgId }), timeoutMs: Math.Min(7000, left), ct: ct);
                using var pj = pollR.Code == 200 ? SafeParseJson(pollR.Body) : null;
                if (pj == null) break;
                var newC = GetStr(pj.RootElement, "C");
                if (!string.IsNullOrEmpty(newC)) msgId = newC;
                bool failed = false;
                if (pj.RootElement.TryGetProperty("M", out var mArr) && mArr.ValueKind == JsonValueKind.Array)
                {
                    foreach (var mo in mArr.EnumerateArray())
                    {
                        var mn = GetStr(mo, "M").ToLowerInvariant();
                        if (mn == "complete" && mo.TryGetProperty("A", out var aArr) && aArr.ValueKind == JsonValueKind.Array && aArr.GetArrayLength() > 0)
                        {
                            var a0 = aArr[0];
                            fileCode = GetStr(a0, "Data", GetStr(a0, "data")).Trim();
                            break;
                        }
                        if (mn == "error") { failed = true; break; }
                    }
                }
                if (!string.IsNullOrEmpty(fileCode) || failed) break;
            }
        }
        finally
        {
            try { await InternalFetchAsync(jar, sess.At, $"/webapi/signalr/abort?{srQs}", "POST", "", timeoutMs: 2500, ct: CancellationToken.None); } catch { }
        }

        if (string.IsNullOrEmpty(fileCode)) return "";
        var fr = await InternalFetchAsync(jar, sess.At, $"/webapi/files/{fileCode}", timeoutMs: 8500, ct: ct);
        return fr.Code == 200 ? fr.Body : "";
    }

    public async Task<(int Status, string JsonBody)> HandleOfficialReportAsync(string reqBody, CancellationToken ct)
    {
        using var reqDoc = SafeParseJson(reqBody);
        if (reqDoc == null) return (400, JsonSerializer.Serialize(new { ok = false, error = "Invalid JSON" }));
        var req = reqDoc.RootElement;
        string at = GetStr(req, "at").Trim();
        int studentId = GetInt(req, "studentId", 0);
        int yearId = GetInt(req, "yearId", 0);
        if (string.IsNullOrEmpty(at) || studentId <= 0 || yearId <= 0)
            return (400, JsonSerializer.Serialize(new { ok = false, error = "Missing session" }));

        var jar = CloneCookies(req.TryGetProperty("cookies", out var cEl) ? cEl : null);
        var sess = new SgoSessionState
        {
            At = at,
            Ver = GetStr(req, "ver").Trim(),
            StudentId = studentId,
            YearId = yearId,
            SchoolName = GetStr(req, "schoolName").Trim(),
            SchoolFullName = GetStr(req, "schoolFullName", GetStr(req, "schoolName")).Trim(),
            ServerDateFormat = GetStr(req, "serverDateFormat", "d.M.yy").Trim(),
            ServerVersion = GetStr(req, "serverVersion", "5.23").Trim()
        };

        string officialHtml = "", termStart = "", termEnd = "", officialTermName = "", officialPclid = GetStr(req, "pclid").Trim();
        try
        {
            JsonDocument? metaDoc = null;
            string metaPrefix = "/webapi/reports/studenttotal";
            foreach (var ep in new[] { "/webapi/reports/studenttotal", "/webapi/v2/reports/studenttotal" })
            {
                var r = await InternalFetchAsync(jar, at, ep, timeoutMs: 6500, ct: ct);
                var j = r.Code == 200 ? SafeParseJson(r.Body) : null;
                if (j != null && j.RootElement.TryGetProperty("filterSources", out var fs) && fs.ValueKind == JsonValueKind.Array)
                {
                    metaDoc = j;
                    metaPrefix = ep;
                    break;
                }
                j?.Dispose();
            }

            if (metaDoc != null)
            {
                using (metaDoc)
                {
                    var fsList = metaDoc.RootElement.GetProperty("filterSources").EnumerateArray().ToList();
                    JsonElement? FindF(params string[] ids)
                    {
                        foreach (var f in fsList)
                        {
                            var fid = GetStr(f, "filterId");
                            if (ids.Any(id => fid.Equals(id, StringComparison.OrdinalIgnoreCase))) return f;
                        }
                        return null;
                    }
                    string PickV(JsonElement? f)
                    {
                        if (f is not { ValueKind: JsonValueKind.Object } obj) return "";
                        var dv = GetStr(obj, "defaultValue").Trim();
                        if (!string.IsNullOrEmpty(dv) && !dv.Equals("null", StringComparison.OrdinalIgnoreCase)) return dv;
                        if (obj.TryGetProperty("items", out var items) && items.ValueKind == JsonValueKind.Array && items.GetArrayLength() > 0)
                            return GetStr(items[0], "value").Trim();
                        return "";
                    }
                    (string s, string e)? ExtrPeriod(JsonElement? pf)
                    {
                        if (pf is not { ValueKind: JsonValueKind.Object } obj) return null;
                        JsonElement ro;
                        if (!obj.TryGetProperty("defaultRange", out ro) || ro.ValueKind != JsonValueKind.Object)
                            if (!obj.TryGetProperty("range", out ro) || ro.ValueKind != JsonValueKind.Object)
                                return null;
                        var s = CleanIsoDate(GetStr(ro, "start"));
                        var e = CleanIsoDate(GetStr(ro, "end"));
                        return (!string.IsNullOrEmpty(s) && !string.IsNullOrEmpty(e)) ? (s, e) : null;
                    }

                    string sidVal = PickV(FindF("SID"));
                    if (string.IsNullOrEmpty(sidVal)) sidVal = studentId.ToString(CultureInfo.InvariantCulture);
                    string pclidVal = PickV(FindF("PCLID", "PCLID_IUP")).Split('_')[0].Trim();
                    if (string.IsNullOrEmpty(pclidVal)) pclidVal = officialPclid;
                    officialPclid = pclidVal;

                    var termF = FindF("TERMID");
                    string termVal = PickV(termF);
                    if (termF is { ValueKind: JsonValueKind.Object } tfObj && tfObj.TryGetProperty("items", out var tItems) && tItems.ValueKind == JsonValueKind.Array)
                    {
                        foreach (var it in tItems.EnumerateArray())
                        {
                            if (GetStr(it, "value").Trim() == termVal)
                            {
                                officialTermName = GetStr(it, "title").Trim();
                                break;
                            }
                        }
                    }

                    var pair = ExtrPeriod(FindF("period"));
                    if (pair == null && !string.IsNullOrEmpty(termVal))
                    {
                        var ib = JsonSerializer.Serialize(new { @params = (object?)null, selectedData = new[] { new { filterId = "TERMID", filterValue = termVal } } });
                        string[] initEps = metaPrefix.Contains("/v2/")
                            ? ["/webapi/v2/reports/studenttotal/initfilters", "/webapi/reports/studenttotal/initfilters"]
                            : ["/webapi/reports/studenttotal/initfilters", "/webapi/v2/reports/studenttotal/initfilters"];
                        foreach (var iep in initEps)
                        {
                            var ir = await InternalFetchAsync(jar, at, iep, "POST", ib,
                                contentType: "application/json; charset=UTF-8", timeoutMs: 6500, ct: ct);
                            using var ij2 = ir.Code == 200 ? SafeParseJson(ir.Body) : null;
                            if (ij2 != null && ij2.RootElement.ValueKind == JsonValueKind.Array)
                            {
                                foreach (var f in ij2.RootElement.EnumerateArray())
                                {
                                    if (GetStr(f, "filterId").Equals("period", StringComparison.OrdinalIgnoreCase))
                                    {
                                        pair = ExtrPeriod(f);
                                        break;
                                    }
                                }
                            }
                            if (pair != null) break;
                        }
                    }

                    if (pair != null)
                    {
                        termStart = pair.Value.s;
                        termEnd = pair.Value.e;
                    }
                    if (!string.IsNullOrEmpty(pclidVal) && !string.IsNullOrEmpty(termStart) && !string.IsNullOrEmpty(termEnd))
                    {
                        var sel = new List<object>
                        {
                            new { filterId = "SID", filterValue = sidVal },
                            new { filterId = "PCLID", filterValue = pclidVal }
                        };
                        if (!string.IsNullOrEmpty(termVal)) sel.Add(new { filterId = "TERMID", filterValue = termVal });
                        sel.Add(new { filterId = "period", filterValue = $"{termStart}T00:00 - {termEnd}T00:00" });

                        var reportBody = JsonSerializer.Serialize(new
                        {
                            @params = new object[]
                            {
                                new { name = "DATEFORMAT", value = sess.ServerDateFormat },
                                new { name = "SCHOOLYEARID", value = yearId.ToString(CultureInfo.InvariantCulture) },
                                new { name = "SERVERTIMEZONE", value = 5 },
                                new { name = "FULLSCHOOLNAME", value = string.IsNullOrEmpty(sess.SchoolFullName) ? sess.SchoolName : sess.SchoolFullName }
                            },
                            selectedData = sel
                        });

                        officialHtml = await RunSignalRReportHtmlAsync(jar, sess, "studenttotal", reportBody, ct);
                    }
                }
            }
        }
        catch when (!ct.IsCancellationRequested) { }

        return (200, JsonSerializer.Serialize(new
        {
            ok = true,
            officialHtml,
            officialTermName,
            termStart,
            termEnd,
            pclid = officialPclid,
            cookies = jar
        }));
    }

    public async Task<(int Status, string JsonBody)> HandleWeightsBatchAsync(string reqBody, CancellationToken ct)
    {
        using var reqDoc = SafeParseJson(reqBody);
        if (reqDoc == null) return (400, JsonSerializer.Serialize(new { ok = false, error = "Invalid JSON" }));
        var req = reqDoc.RootElement;
        string at = GetStr(req, "at").Trim();
        int studentId = GetInt(req, "studentId", 0);
        var ids = new List<long>();
        if (req.TryGetProperty("assignIds", out var arr) && arr.ValueKind == JsonValueKind.Array)
        {
            foreach (var x in arr.EnumerateArray())
            {
                if (x.TryGetInt64(out long id) && id > 0) ids.Add(id);
                if (ids.Count >= 32) break;
            }
        }
        if (string.IsNullOrEmpty(at) || studentId <= 0 || ids.Count == 0)
            return (200, JsonSerializer.Serialize(new { ok = true, weights = new Dictionary<string, int>() }));

        var jar = CloneCookies(req.TryGetProperty("cookies", out var cEl) ? cEl : null);
        var weights = new Dictionary<string, int>();
        // Жёсткий бюджет 8с (< 9-11с клиентского таймаута JS) + кламп таймаута каждого запроса к остатку!
        var deadline = DateTime.UtcNow.AddSeconds(8);
        int cursor = -1;

        async Task Worker()
        {
            while (!ct.IsCancellationRequested)
            {
                int leftMs = (int)(deadline - DateTime.UtcNow).TotalMilliseconds;
                if (leftMs < 900) break;
                int i = Interlocked.Increment(ref cursor);
                if (i >= ids.Count) break;
                long aid = ids[i];
                try
                {
                    var r = await InternalFetchAsync(jar, at, $"/webapi/student/diary/assigns/{aid}?studentId={studentId}",
                        timeoutMs: Math.Min(4500, leftMs), ct: ct);
                    using var j = r.Code == 200 ? SafeParseJson(r.Body) : null;
                    if (j != null && j.RootElement.TryGetProperty("weight", out var wEl) && wEl.TryGetDouble(out double w) && double.IsFinite(w) && w >= 0)
                    {
                        lock (weights) weights[aid.ToString(CultureInfo.InvariantCulture)] = Math.Clamp((int)Math.Round(w), 0, 1000);
                    }
                }
                catch when (!ct.IsCancellationRequested) { }
            }
        }

        await Task.WhenAll(Worker(), Worker());
        return (200, JsonSerializer.Serialize(new { ok = true, weights }));
    }

    public async Task<(int Status, string JsonBody)> HandleClassAverageAsync(string reqBody, CancellationToken ct)
    {
        using var reqDoc = SafeParseJson(reqBody);
        if (reqDoc == null) return (400, JsonSerializer.Serialize(new { ok = false, error = "Invalid JSON" }));
        var req = reqDoc.RootElement;
        string at = GetStr(req, "at").Trim();
        int studentId = GetInt(req, "studentId", 0);
        int yearId = GetInt(req, "yearId", 0);
        if (string.IsNullOrEmpty(at) || studentId <= 0 || yearId <= 0)
            return (400, JsonSerializer.Serialize(new { ok = false, error = "Missing session" }));

        var jar = CloneCookies(req.TryGetProperty("cookies", out var cEl) ? cEl : null);
        var sess = new SgoSessionState
        {
            At = at,
            Ver = GetStr(req, "ver").Trim(),
            StudentId = studentId,
            YearId = yearId,
            SchoolName = GetStr(req, "schoolName").Trim(),
            SchoolFullName = GetStr(req, "schoolFullName", GetStr(req, "schoolName")).Trim(),
            ServerDateFormat = GetStr(req, "serverDateFormat", "d.M.yy").Trim(),
            ServerVersion = GetStr(req, "serverVersion", "5.23").Trim()
        };
        string pclid = GetStr(req, "pclid").Trim();
        var now = DateTime.Now;
        string termStart = GetStr(req, "termStart").Trim();
        if (string.IsNullOrEmpty(termStart))
        {
            termStart = now.Month >= 9
                ? $"{now.Year}-09-01"
                : (now.Month == 1 && now.Day <= 15 ? $"{now.Year - 1}-09-01" : $"{now.Year}-01-01");
        }
        string termEnd = GetStr(req, "termEnd").Trim();
        if (string.IsNullOrEmpty(termEnd)) termEnd = now.ToString("yyyy-MM-dd", CultureInfo.InvariantCulture);

        var deadline = DateTime.UtcNow.AddSeconds(13.5);
        int RemMs(int cap) => Math.Min(cap, Math.Max(0, (int)(deadline - DateTime.UtcNow).TotalMilliseconds));

        static string FmtRu(string iso)
        {
            var m = Regex.Match(iso ?? "", @"^(\d{4})-(\d{2})-(\d{2})");
            return m.Success ? $"{int.Parse(m.Groups[3].Value, CultureInfo.InvariantCulture)}.{int.Parse(m.Groups[2].Value, CultureInfo.InvariantCulture)}.{m.Groups[1].Value}" : "";
        }

        double? overallGpa = null;
        var bySubj = new Dictionary<string, double>();

        // 1. Быстрый классический ASP-канал (CP-1251 + поддержка unquoted атрибутов и altMarkChoice)
        try
        {
            var adt = FmtRu(termStart);
            var ddt = FmtRu(termEnd);
            var initObj = new Dictionary<string, string>
            {
                ["AT"] = at,
                ["RPNAME"] = "Средний балл",
                ["RPTID"] = "StudentAverageMark",
                ["LoginType"] = "0",
                ["SID"] = studentId.ToString(CultureInfo.InvariantCulture)
            };
            if (!string.IsNullOrEmpty(sess.Ver)) initObj["VER"] = sess.Ver;
            if (!string.IsNullOrEmpty(pclid)) initObj["PCLID"] = pclid;
            if (!string.IsNullOrEmpty(adt)) initObj["ADT"] = adt;
            if (!string.IsNullOrEmpty(ddt)) initObj["DDT"] = ddt;

            int tSetup = RemMs(5000);
            if (tSetup >= 1500)
            {
                var setupR = await InternalFetchAsync(jar, at, "/asp/Reports/ReportStudentAverageMark.asp", "POST",
                    FormBodyCp1251(initObj), "application/x-www-form-urlencoded; charset=windows-1251",
                    referer: $"{SgoOrigin}/asp/Reports/Reports.asp", timeoutMs: tSetup, ct: ct);

                if (setupR.Code == 200 && !string.IsNullOrEmpty(setupR.Body) && RemMs(5500) >= 1500)
                {
                    var (fields, altMarkChoice) = ExtractAspFields(setupR.Body);
                    fields["AT"] = at;
                    fields["RPTID"] = "StudentAverageMark";
                    fields["SID"] = studentId.ToString(CultureInfo.InvariantCulture);
                    if (!fields.ContainsKey("VER") && !string.IsNullOrEmpty(sess.Ver)) fields["VER"] = sess.Ver;
                    if (!fields.ContainsKey("LoginType")) fields["LoginType"] = "0";
                    if (!fields.ContainsKey("PCLID") && !string.IsNullOrEmpty(pclid)) fields["PCLID"] = pclid;
                    if (!fields.ContainsKey("ADT") && !string.IsNullOrEmpty(adt)) fields["ADT"] = adt;
                    if (!fields.ContainsKey("DDT") && !string.IsNullOrEmpty(ddt)) fields["DDT"] = ddt;

                    var repR = await InternalFetchAsync(jar, at, "/asp/Reports/StudentAverageMark.asp", "POST",
                        FormBodyCp1251(fields), "application/x-www-form-urlencoded; charset=windows-1251",
                        referer: $"{SgoOrigin}/asp/Reports/ReportStudentAverageMark.asp", timeoutMs: RemMs(5500), ct: ct);

                    if (repR.Code == 200 && !string.IsNullOrEmpty(repR.Body))
                    {
                        (overallGpa, bySubj) = ParseClassAverageHtml(repR.Body);
                    }
                    if (overallGpa == null && bySubj.Count == 0 && altMarkChoice != null && RemMs(4500) >= 1500)
                    {
                        fields[altMarkChoice.Value.Name] = altMarkChoice.Value.Value;
                        var repR2 = await InternalFetchAsync(jar, at, "/asp/Reports/StudentAverageMark.asp", "POST",
                            FormBodyCp1251(fields), "application/x-www-form-urlencoded; charset=windows-1251",
                            referer: $"{SgoOrigin}/asp/Reports/ReportStudentAverageMark.asp", timeoutMs: RemMs(4500), ct: ct);
                        if (repR2.Code == 200 && !string.IsNullOrEmpty(repR2.Body))
                        {
                            (overallGpa, bySubj) = ParseClassAverageHtml(repR2.Body);
                        }
                    }
                }
            }
        }
        catch when (!ct.IsCancellationRequested) { }

        // 2. Резерв: WebAPI + SignalR 1.5 канал (если классический ASP не вернул таблицу и остался запас бюджета)
        if (overallGpa == null && bySubj.Count == 0 && RemMs(4000) >= 2500)
        {
            try
            {
                string reportId = "";
                JsonDocument? metaDoc = null;
                foreach (var cand in new[] { "studentaveragemark", "StudentAverageMark" })
                {
                    foreach (var pfx in new[] { "/webapi/reports/", "/webapi/v2/reports/" })
                    {
                        int t = RemMs(3200);
                        if (t < 1200) break;
                        var r = await InternalFetchAsync(jar, at, pfx + cand, timeoutMs: t, ct: ct);
                        var j = r.Code == 200 ? SafeParseJson(r.Body) : null;
                        if (j != null && j.RootElement.TryGetProperty("filterSources", out var fs) && fs.ValueKind == JsonValueKind.Array)
                        {
                            reportId = cand;
                            metaDoc = j;
                            break;
                        }
                        j?.Dispose();
                    }
                    if (metaDoc != null || RemMs(3000) < 1500) break;
                }

                if (metaDoc != null)
                {
                    using (metaDoc)
                    {
                        var selectedData = new List<object>();
                        bool hasPeriod = false;
                        foreach (var f in metaDoc.RootElement.GetProperty("filterSources").EnumerateArray())
                        {
                            var fid = GetStr(f, "filterId").Trim();
                            if (string.IsNullOrEmpty(fid)) continue;
                            bool hasRange = (f.TryGetProperty("defaultRange", out var ro) && ro.ValueKind == JsonValueKind.Object) ||
                                            (f.TryGetProperty("range", out ro) && ro.ValueKind == JsonValueKind.Object);
                            if (hasRange || fid.Equals("period", StringComparison.OrdinalIgnoreCase))
                            {
                                string sIso = hasRange ? CleanIsoDate(GetStr(ro, "start")) : "";
                                string eIso = hasRange ? CleanIsoDate(GetStr(ro, "end")) : "";
                                if (string.IsNullOrEmpty(sIso)) sIso = termStart;
                                if (string.IsNullOrEmpty(eIso)) eIso = termEnd;
                                if (!string.IsNullOrEmpty(sIso) && !string.IsNullOrEmpty(eIso))
                                {
                                    selectedData.Add(new { filterId = fid, filterValue = $"{sIso}T00:00 - {eIso}T00:00" });
                                    hasPeriod = true;
                                }
                                continue;
                            }
                            string val = GetStr(f, "defaultValue").Trim();
                            if (val.Equals("null", StringComparison.OrdinalIgnoreCase)) val = "";
                            string txt = "";
                            if (f.TryGetProperty("items", out var items) && items.ValueKind == JsonValueKind.Array && items.GetArrayLength() > 0)
                            {
                                var itemList = items.EnumerateArray().ToList();
                                JsonElement? pref = Regex.IsMatch(fid, "mark|type", RegexOptions.IgnoreCase)
                                    ? itemList.Select(it => (JsonElement?)it).FirstOrDefault(it => Regex.IsMatch(GetStr(it!.Value, "title"), "средневзвеш|текущ", RegexOptions.IgnoreCase))
                                    : null;
                                if (pref != null)
                                {
                                    val = GetStr(pref.Value, "value", val).Trim();
                                    txt = GetStr(pref.Value, "title").Trim();
                                }
                                else
                                {
                                    if (string.IsNullOrEmpty(val)) val = GetStr(itemList[0], "value").Trim();
                                    var hit = itemList.Select(it => (JsonElement?)it).FirstOrDefault(it => GetStr(it!.Value, "value").Trim() == val);
                                    if (hit != null) txt = GetStr(hit.Value, "title").Trim();
                                }
                            }
                            if (fid.Equals("sid", StringComparison.OrdinalIgnoreCase) && string.IsNullOrEmpty(val))
                                val = studentId.ToString(CultureInfo.InvariantCulture);
                            if ((fid.Equals("pclid", StringComparison.OrdinalIgnoreCase) || fid.Equals("pclid_iup", StringComparison.OrdinalIgnoreCase)) &&
                                string.IsNullOrEmpty(val) && !string.IsNullOrEmpty(pclid))
                            {
                                val = fid.Equals("pclid_iup", StringComparison.OrdinalIgnoreCase) ? $"{pclid}_0" : pclid;
                            }
                            if (!string.IsNullOrEmpty(val))
                            {
                                if (!string.IsNullOrEmpty(txt)) selectedData.Add(new { filterId = fid, filterValue = val, filterText = txt });
                                else selectedData.Add(new { filterId = fid, filterValue = val });
                            }
                        }
                        if (!hasPeriod && !string.IsNullOrEmpty(termStart) && !string.IsNullOrEmpty(termEnd))
                        {
                            selectedData.Add(new { filterId = "period", filterValue = $"{termStart}T00:00 - {termEnd}T00:00" });
                        }
                        var srBody = JsonSerializer.Serialize(new
                        {
                            @params = new object[]
                            {
                                new { name = "DATEFORMAT", value = sess.ServerDateFormat },
                                new { name = "SCHOOLYEARID", value = yearId.ToString(CultureInfo.InvariantCulture) },
                                new { name = "SERVERTIMEZONE", value = 5 },
                                new { name = "FULLSCHOOLNAME", value = string.IsNullOrEmpty(sess.SchoolFullName) ? sess.SchoolName : sess.SchoolFullName }
                            },
                            selectedData
                        });
                        var html = await RunSignalRReportHtmlAsync(jar, sess, reportId, srBody, ct);
                        if (!string.IsNullOrEmpty(html))
                        {
                            (overallGpa, bySubj) = ParseClassAverageHtml(html);
                        }
                    }
                }
            }
            catch when (!ct.IsCancellationRequested) { }
        }

        bool okClass = overallGpa != null || bySubj.Count > 0;
        return (200, JsonSerializer.Serialize(new
        {
            ok = true,
            isOfficialClass = okClass,
            classOverallGpa = overallGpa,
            classSubjectGpas = bySubj,
            cookies = jar
        }));
    }

    private static string CleanHtmlCell(string raw)
    {
        var txt = WebUtility.HtmlDecode(Regex.Replace(raw, @"<[^>]+>", " "));
        return Regex.Replace(txt.Replace('\u00A0', ' '), @"\s+", " ").Trim();
    }

    private static Dictionary<string, string> ParseHtmlAttrs(string raw)
    {
        var map = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
        foreach (Match m in Regex.Matches(raw, @"([a-zA-Z0-9_-]+)\s*=\s*(?:""([^""]*)""|'([^']*)'|([^\s>/]+))", RegexOptions.IgnoreCase))
        {
            var val = m.Groups[2].Success ? m.Groups[2].Value : (m.Groups[3].Success ? m.Groups[3].Value : m.Groups[4].Value);
            map[m.Groups[1].Value.ToLowerInvariant()] = WebUtility.HtmlDecode(val);
        }
        return map;
    }

    private static (Dictionary<string, string> Fields, (string Name, string Value)? AltMarkChoice) ExtractAspFields(string html)
    {
        var fields = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
        (string Name, string Value)? altMarkChoice = null;

        foreach (Match m in Regex.Matches(html, @"<input\b([^>]*)>", RegexOptions.IgnoreCase))
        {
            var raw = m.Groups[1].Value;
            var a = ParseHtmlAttrs(raw);
            if (!a.TryGetValue("name", out var name) || string.IsNullOrWhiteSpace(name)) continue;
            var type = a.TryGetValue("type", out var tp) ? tp.ToLowerInvariant() : "text";
            if (type is "submit" or "button" or "reset" or "image") continue;
            if (type is "checkbox" or "radio" && !Regex.IsMatch(raw, @"\bchecked\b", RegexOptions.IgnoreCase)) continue;
            fields[name.Trim()] = a.TryGetValue("value", out var v) ? v : (type == "checkbox" ? "on" : "");
        }
        foreach (Match m in Regex.Matches(html, @"<select\b([^>]*)>([\s\S]*?)</select>", RegexOptions.IgnoreCase))
        {
            var sa = ParseHtmlAttrs(m.Groups[1].Value);
            if (!sa.TryGetValue("name", out var name) || string.IsNullOrWhiteSpace(name)) continue;
            name = name.Trim();
            string? firstVal = null, selVal = null, curVal = null;
            foreach (Match o in Regex.Matches(m.Groups[2].Value, @"<option\b([^>]*)>([\s\S]*?)</option>", RegexOptions.IgnoreCase))
            {
                var oa = ParseHtmlAttrs(o.Groups[1].Value);
                var oTxt = CleanHtmlCell(o.Groups[2].Value);
                var oVal = oa.TryGetValue("value", out var ov) ? ov : oTxt;
                if (firstVal == null) firstVal = oVal;
                if (Regex.IsMatch(o.Groups[1].Value, @"\bselected\b", RegexOptions.IgnoreCase)) selVal = oVal;
                var lowTxt = oTxt.ToLowerInvariant();
                if (curVal == null && (lowTxt.Contains("средневзвеш") || lowTxt.Contains("текущ"))) curVal = oVal;
            }
            var defVal = selVal ?? firstVal;
            if (curVal != null && defVal != null && curVal != defVal)
            {
                fields[name] = curVal;
                altMarkChoice = (name, defVal);
            }
            else if (defVal != null)
            {
                fields[name] = defVal;
            }
        }
        return (fields, altMarkChoice);
    }

    private static List<(string Attrs, List<string> Cells)> ExpandHtmlTableGrid(string tableBody)
    {
        var rawRows = Regex.Matches(tableBody, @"<tr([^>]*)>([\s\S]*?)</tr>", RegexOptions.IgnoreCase)
            .Select(m => (Attrs: m.Groups[1].Value.ToLowerInvariant(), Body: m.Groups[2].Value))
            .ToList();
        var grid = new List<List<string?>>();
        for (int ri = 0; ri < rawRows.Count; ri++)
        {
            while (grid.Count <= ri) grid.Add(new List<string?>());
            int col = 0;
            foreach (Match cm in Regex.Matches(rawRows[ri].Body, @"<t[hd]([^>]*)>([\s\S]*?)</t[hd]>", RegexOptions.IgnoreCase))
            {
                var cAttrs = cm.Groups[1].Value;
                var txt = CleanHtmlCell(cm.Groups[2].Value);
                int cs = int.TryParse(Regex.Match(cAttrs, @"\bcolspan\s*=\s*['""]?(\d+)", RegexOptions.IgnoreCase).Groups[1].Value, out int csi)
                    ? Math.Clamp(csi, 1, 32) : 1;
                int rs = int.TryParse(Regex.Match(cAttrs, @"\browspan\s*=\s*['""]?(\d+)", RegexOptions.IgnoreCase).Groups[1].Value, out int rsi)
                    ? Math.Clamp(rsi, 1, 16) : 1;
                while (col < grid[ri].Count && grid[ri][col] != null) col++;
                for (int dr = 0; dr < rs; dr++)
                {
                    int tr = ri + dr;
                    while (grid.Count <= tr) grid.Add(new List<string?>());
                    while (grid[tr].Count < col + cs) grid[tr].Add(null);
                    for (int dc = 0; dc < cs; dc++) grid[tr][col + dc] = txt;
                }
                col += cs;
            }
        }
        var result = new List<(string Attrs, List<string> Cells)>();
        for (int i = 0; i < rawRows.Count; i++)
        {
            var rowCells = (i < grid.Count ? grid[i] : new List<string?>()).Select(x => x ?? "").ToList();
            if (rowCells.Count >= 2) result.Add((rawRows[i].Attrs, rowCells));
        }
        return result;
    }

    private static string? ExtractBalancedBrackets(string src, int openIdx)
    {
        if (openIdx < 0 || openIdx >= src.Length || src[openIdx] != '[') return null;
        int depth = 0;
        char quote = '\0';
        bool esc = false;
        for (int i = openIdx; i < src.Length; i++)
        {
            char ch = src[i];
            if (esc) { esc = false; continue; }
            if (quote != '\0')
            {
                if (ch == '\\') esc = true;
                else if (ch == quote) quote = '\0';
                continue;
            }
            if (ch == '\'' || ch == '"') quote = ch;
            else if (ch == '[') depth++;
            else if (ch == ']')
            {
                depth--;
                if (depth == 0) return src[(openIdx + 1)..i];
            }
        }
        return null;
    }

    private static (double? overall, Dictionary<string, double> bySubj) ParseClassAverageHtml(string html)
    {
        if (string.IsNullOrWhiteSpace(html)) return (null, new Dictionary<string, double>());

        static double? ParseGradeNum(string raw)
        {
            var s = (raw ?? "").Trim();
            var cleaned = s.Replace(',', '.');
            var m = Regex.Match(cleaned, @"^\s*(\d+(?:\.\d{1,2})?)\s*$");
            if (!m.Success) m = Regex.Match(s, @"(\d+[.,]\d{1,2})");
            if (!m.Success) return null;
            if (!double.TryParse(m.Groups[1].Value.Replace(',', '.'), NumberStyles.Float, CultureInfo.InvariantCulture, out double v)) return null;
            return v is >= 1.0 and <= 5.0 ? Math.Round(v * 100.0) / 100.0 : null;
        }
        static bool IsTotalLbl(string s)
        {
            var t = (s ?? "").Trim().ToLowerInvariant();
            return t.StartsWith("итого") || t.StartsWith("всего") || t.StartsWith("средний балл") || t.StartsWith("ср. балл");
        }
        static bool IsClassLbl(string s)
        {
            var low = (s ?? "").ToLowerInvariant();
            return (low.Contains("класс") || low.Contains("групп") || low.Contains("средний балл по")) &&
                   !low.Contains("ученик") && !low.Contains("обучающ") && !low.Contains("студент");
        }
        static bool IsStudentLbl(string s)
        {
            var low = (s ?? "").ToLowerInvariant();
            return low.Contains("ученик") || low.Contains("обучающ") || low.Contains("студент");
        }
        static string NormSubjKey(string s)
        {
            var k = Regex.Replace((s ?? "").ToLowerInvariant().Replace('ё', 'е'), @"[^a-zа-я0-9 ]+", " ");
            return Regex.Replace(k, @"\s+", " ").Trim();
        }

        Dictionary<string, double>? bestMap = null;
        double? bestOverall = null;
        int bestRank = -1;

        void Consider(Dictionary<string, double> m, double? ov, int bonus)
        {
            if (m.Count == 0 && ov == null) return;
            int rank = m.Count * 10 + (ov != null ? 3 : 0) + bonus;
            if (rank > bestRank) { bestRank = rank; bestMap = m; bestOverall = ov; }
        }

        foreach (Match tm in Regex.Matches(html, @"<table([^>]*)>([\s\S]*?)</table>", RegexOptions.IgnoreCase))
        {
            var tAttrs = tm.Groups[1].Value.ToLowerInvariant();
            var rows = ExpandHtmlTableGrid(tm.Groups[2].Value);
            if (rows.Count < 2) continue;
            int bonus = (tAttrs.Contains("chart-table") ? 20 : 0) + (tAttrs.Contains("table-print") ? 10 : 0);

            // Формат A: горизонтальная chart-table
            bool isChart = tAttrs.Contains("chart-table") || rows.Any(r => r.Attrs.Contains("chart-labels-row") || r.Attrs.Contains("chart-data-row"));
            if (isChart)
            {
                var labelRow = (rows.FirstOrDefault(r => r.Attrs.Contains("chart-labels-row")).Cells) ?? rows[0].Cells;
                var dataRows = rows.Where(r => r.Attrs.Contains("chart-data-row")).Select(r => r.Cells).ToList();
                var dRows = dataRows.Count > 0 ? dataRows : rows.Skip(1).Select(r => r.Cells).ToList();
                var classRow = dRows.FirstOrDefault(r => r.Count > 0 && IsClassLbl(r[0])) ?? (dRows.Count >= 2 ? dRows[1] : null);
                if (classRow != null && labelRow.Count >= 2)
                {
                    var m = new Dictionary<string, double>();
                    double? ov = null;
                    int n = Math.Min(labelRow.Count, classRow.Count);
                    for (int ci = 1; ci < n; ci++)
                    {
                        var hdr = labelRow[ci];
                        var score = ParseGradeNum(classRow[ci]);
                        if (string.IsNullOrEmpty(hdr) || score == null) continue;
                        if (IsTotalLbl(hdr)) ov = score;
                        else { var k = NormSubjKey(hdr); if (!string.IsNullOrEmpty(k)) m[k] = score.Value; }
                    }
                    Consider(m, ov, bonus + 15);
                }
            }

            // Формат B: вертикальная таблица с развёрнутыми rowspan/colspan
            int hdrIdx = -1, subjCol = 0, clsCol = -1;
            for (int ri = 0; ri < Math.Min(4, rows.Count); ri++)
            {
                var cells = rows[ri].Cells;
                int sIdx = cells.FindIndex(c => c.ToLowerInvariant().Contains("предмет"));
                int cIdx = cells.FindIndex(IsClassLbl);
                if (cIdx >= 0)
                {
                    hdrIdx = ri; subjCol = sIdx >= 0 ? sIdx : 0; clsCol = cIdx;
                    if (clsCol != subjCol) break;
                }
            }
            if (hdrIdx >= 0 && clsCol >= 0 && clsCol != subjCol)
            {
                var m = new Dictionary<string, double>();
                double? ov = null;
                for (int ri = hdrIdx + 1; ri < rows.Count; ri++)
                {
                    var cells = rows[ri].Cells;
                    if (subjCol >= cells.Count || clsCol >= cells.Count) continue;
                    var name = cells[subjCol];
                    var score = ParseGradeNum(cells[clsCol]);
                    if (string.IsNullOrEmpty(name) || score == null) continue;
                    if (IsTotalLbl(name)) ov = score;
                    else if (!name.Equals("предмет", StringComparison.OrdinalIgnoreCase))
                    {
                        var k = NormSubjKey(name);
                        if (!string.IsNullOrEmpty(k)) m[k] = score.Value;
                    }
                }
                Consider(m, ov, bonus + 5);
            }

            // Запасная горизонтальная таблица без chart-* классов
            if (rows.Count is >= 3 and <= 6 && rows[0].Cells.Count >= 3 &&
                IsStudentLbl(rows[1].Cells[0]) && IsClassLbl(rows[2].Cells[0]))
            {
                var hdrs = rows[0].Cells;
                var r2 = rows[2].Cells;
                var m = new Dictionary<string, double>();
                double? ov = null;
                int n = Math.Min(hdrs.Count, r2.Count);
                for (int ci = 1; ci < n; ci++)
                {
                    var hdr = hdrs[ci];
                    var score = ParseGradeNum(r2[ci]);
                    if (string.IsNullOrEmpty(hdr) || score == null) continue;
                    if (IsTotalLbl(hdr)) ov = score;
                    else { var k = NormSubjKey(hdr); if (!string.IsNullOrEmpty(k)) m[k] = score.Value; }
                }
                Consider(m, ov, bonus);
            }
        }

        // Формат C: Highcharts JS categories + series
        if (bestMap == null && bestOverall == null)
        {
            var catM = Regex.Match(html, @"\bcategories\s*:\s*\[", RegexOptions.IgnoreCase);
            if (catM.Success)
            {
                var catInner = ExtractBalancedBrackets(html, catM.Index + catM.Length - 1);
                if (!string.IsNullOrEmpty(catInner))
                {
                    var cats = new List<string>();
                    foreach (Match qm in Regex.Matches(catInner, @"(?:'((?:\\.|[^'\\])*)'|""((?:\\.|[^""\\])*)"")"))
                    {
                        var raw = (qm.Groups[1].Success ? qm.Groups[1].Value : qm.Groups[2].Value)
                            .Replace("\\'", "'").Replace("\\\"", "\"");
                        cats.Add(WebUtility.HtmlDecode(raw).Trim());
                    }
                    var serM = Regex.Match(html, @"\bseries\s*:\s*\[", RegexOptions.IgnoreCase);
                    var serInner = serM.Success ? (ExtractBalancedBrackets(html, serM.Index + serM.Length - 1) ?? html) : html;
                    var series = new List<(string Name, string Data)>();
                    var dataRe = new Regex(@"\bdata\s*:\s*\[", RegexOptions.IgnoreCase);
                    foreach (Match nm in Regex.Matches(serInner, @"\bname\s*:\s*(?:'([^']*)'|""([^""]*)"")", RegexOptions.IgnoreCase))
                    {
                        var sName = nm.Groups[1].Success ? nm.Groups[1].Value : nm.Groups[2].Value;
                        var dm = dataRe.Match(serInner, nm.Index + nm.Length);
                        if (!dm.Success || (dm.Index - (nm.Index + nm.Length)) > 600) continue;
                        var dInner = ExtractBalancedBrackets(serInner, dm.Index + dm.Length - 1);
                        if (dInner != null) series.Add((sName, dInner));
                    }
                    var clsSer = series.Select(s => ((string Name, string Data)?)s).FirstOrDefault(s => IsClassLbl(s!.Value.Name))
                        ?? (series.Count >= 2 && IsStudentLbl(series[0].Name) ? series[1] : ((string Name, string Data)?)null);
                    if (clsSer != null && cats.Count > 0)
                    {
                        var m = new Dictionary<string, double>();
                        double? ov = null;
                        var nums = clsSer.Value.Data.Split(',').Select(ParseGradeNum).ToList();
                        int n = Math.Min(cats.Count, nums.Count);
                        for (int i = 0; i < n; i++)
                        {
                            if (nums[i] == null || string.IsNullOrEmpty(cats[i])) continue;
                            if (IsTotalLbl(cats[i])) ov = nums[i];
                            else { var k = NormSubjKey(cats[i]); if (!string.IsNullOrEmpty(k)) m[k] = nums[i]!.Value; }
                        }
                        Consider(m, ov, 0);
                    }
                }
            }
        }

        var bySubj = bestMap ?? new Dictionary<string, double>();
        if (bySubj.Count == 0 && bestOverall == null) return (null, bySubj);
        var overall = bestOverall ?? Math.Round(bySubj.Values.Average() * 100.0) / 100.0;
        return (overall, bySubj);
    }

    public async Task HandleGenericProxyAsync(
        string sgoPathAndQuery,
        string method,
        string? cookieHeader,
        string? atHeader,
        string? contentType,
        byte[]? bodyBytes,
        HttpListenerResponse res,
        CancellationToken ct)
    {
        using var cts = CancellationTokenSource.CreateLinkedTokenSource(ct);
        cts.CancelAfter(TimeSpan.FromSeconds(18));

        using var req = new HttpRequestMessage(new HttpMethod(method), SgoOrigin + sgoPathAndQuery);
        req.Headers.TryAddWithoutValidation("User-Agent", SgoUa);
        req.Headers.TryAddWithoutValidation("Referer", SgoPortalUrl);
        req.Headers.TryAddWithoutValidation("Origin", SgoOrigin);
        req.Headers.TryAddWithoutValidation("X-Requested-With", "XMLHttpRequest");
        req.Headers.TryAddWithoutValidation("Accept", "application/json, text/plain, text/html, */*");
        if (!string.IsNullOrEmpty(cookieHeader)) req.Headers.TryAddWithoutValidation("Cookie", cookieHeader);
        if (!string.IsNullOrEmpty(atHeader)) req.Headers.TryAddWithoutValidation("at", atHeader);
        if (method.Equals("POST", StringComparison.OrdinalIgnoreCase))
        {
            var c = new ByteArrayContent(bodyBytes ?? Array.Empty<byte>());
            c.Headers.TryAddWithoutValidation("Content-Type", string.IsNullOrWhiteSpace(contentType)
                ? "application/x-www-form-urlencoded; charset=UTF-8" : contentType);
            req.Content = c;
        }

        using var up = await _http.SendAsync(req, HttpCompletionOption.ResponseContentRead, cts.Token);
        var scList = up.Headers.TryGetValues("Set-Cookie", out var sc) ? sc.ToList() : new List<string>();
        if (scList.Count > 0)
            res.Headers["X-Sgo-Set-Cookie"] = JsonSerializer.Serialize(scList);
        if (up.Headers.Location != null)
            res.Headers["X-Sgo-Location"] = up.Headers.Location.ToString();

        var outBytes = await up.Content.ReadAsByteArrayAsync(cts.Token);
        int status = (int)up.StatusCode;
        res.StatusCode = status;
        if (status is 204 or 304)
        {
            res.ContentLength64 = 0;
            return;
        }
        res.ContentType = up.Content.Headers.ContentType?.ToString() ?? "application/json; charset=utf-8";
        res.ContentLength64 = outBytes.Length;
        if (outBytes.Length > 0)
        {
            await res.OutputStream.WriteAsync(outBytes, ct);
        }
    }

    public void Dispose() => _http.Dispose();
}
