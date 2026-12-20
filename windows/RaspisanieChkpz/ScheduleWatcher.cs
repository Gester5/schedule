using System.Globalization;
using System.Reflection;
using System.Text;
using System.Text.Json;
using System.Text.RegularExpressions;

namespace RaspisanieChkpz;

public sealed class ScheduleWatcher : IDisposable
{
    private static readonly string[] Mirrors =
    [
        "https://chkpz-schedule.netlify.app/schedule.json",
        "https://gester5.github.io/schedule/schedule.json",
        "https://raw.githubusercontent.com/Gester5/schedule/main/schedule.json"
    ];

    private readonly HttpClient _http;
    private readonly AppSettings _settings;
    private readonly object _lock = new();
    private readonly SemaphoreSlim _pollGate = new(1, 1);
    private string _cachedRaw = "";
    private string _cachedUpdated = "";
    private DateTime _lastPollUtc = DateTime.MinValue;
    private System.Threading.Timer? _syncTimer;
    private System.Threading.Timer? _remindTimer;
    private readonly HashSet<string> _notifiedLessons = new();
    private int _disposed;

    public event Action<string>? ScheduleChanged;
    public event Action<string, string>? UpcomingLesson;
    public event Action<string>? TooltipUpdated;

    public ScheduleWatcher(AppSettings settings)
    {
        _settings = settings;
        _http = new HttpClient(new SocketsHttpHandler
        {
            UseCookies = false,
            AutomaticDecompression = System.Net.DecompressionMethods.GZip | System.Net.DecompressionMethods.Deflate,
            ConnectTimeout = TimeSpan.FromSeconds(4)
        })
        { Timeout = Timeout.InfiniteTimeSpan };
        _http.DefaultRequestHeaders.UserAgent.ParseAdd($"chkpz-schedule-windows/{AppSettings.AppVersion}");
        LoadInitialCache();
    }

    private void LoadInitialCache()
    {
        string bestRaw = "";
        string bestUpd = "";

        // 1. Встроенный schedule.json (всегда доступен офлайн)
        try
        {
            using var s = Assembly.GetExecutingAssembly().GetManifestResourceStream("RaspisanieChkpz.Web.schedule.json");
            if (s != null)
            {
                using var r = new StreamReader(s, Encoding.UTF8);
                var raw = r.ReadToEnd();
                var upd = ExtractUpdated(raw);
                if (!string.IsNullOrWhiteSpace(raw))
                {
                    bestRaw = raw;
                    bestUpd = upd;
                }
            }
        }
        catch { }

        // 2. Сохранённый кэш пользователя (если свежее встроенного)
        try
        {
            if (File.Exists(AppSettings.CachedSchedulePath))
            {
                var raw = File.ReadAllText(AppSettings.CachedSchedulePath, Encoding.UTF8);
                var upd = ExtractUpdated(raw);
                if (!string.IsNullOrWhiteSpace(raw) && string.CompareOrdinal(upd, bestUpd) >= 0)
                {
                    bestRaw = raw;
                    bestUpd = upd;
                }
            }
        }
        catch { }

        lock (_lock)
        {
            _cachedRaw = bestRaw;
            _cachedUpdated = bestUpd;
        }
    }

    public void Start()
    {
        _syncTimer = new System.Threading.Timer(_ => _ = PollScheduleAsync(notifyOnDiff: true), null, TimeSpan.FromSeconds(4), TimeSpan.FromMinutes(20));
        _remindTimer = new System.Threading.Timer(_ => TickLessonsAndTooltip(), null, TimeSpan.FromSeconds(6), TimeSpan.FromMinutes(1));
    }

    public string GetCachedScheduleJson()
    {
        lock (_lock) return _cachedRaw;
    }

    public async Task<string> GetFreshScheduleJsonAsync(bool cachedOnly = false, CancellationToken ct = default)
    {
        var cached = GetCachedScheduleJson();
        if (cachedOnly && !string.IsNullOrWhiteSpace(cached)) return cached;
        if (!string.IsNullOrWhiteSpace(cached) && (DateTime.UtcNow - _lastPollUtc).TotalSeconds < 20)
            return cached;

        // Жёсткий верхний предел 3.8с (< 7с таймаута JS): если сеть висит/офлайн — мгновенно отдаём кэш!
        try
        {
            var pollTask = PollScheduleAsync(notifyOnDiff: false, ct);
            await Task.WhenAny(pollTask, Task.Delay(3800, ct));
        }
        catch { }
        return GetCachedScheduleJson();
    }

    public async Task<bool> PollScheduleAsync(bool notifyOnDiff, CancellationToken ct = default)
    {
        if (Volatile.Read(ref _disposed) != 0) return false;
        bool entered = false;
        try
        {
            using var gateCts = CancellationTokenSource.CreateLinkedTokenSource(ct);
            gateCts.CancelAfter(TimeSpan.FromSeconds(3.5));
            await _pollGate.WaitAsync(gateCts.Token);
            entered = true;
            if (Volatile.Read(ref _disposed) != 0) return false;

            long ts = DateTimeOffset.UtcNow.ToUnixTimeSeconds() / 15;
            var raceCts = CancellationTokenSource.CreateLinkedTokenSource(ct);
            raceCts.CancelAfter(TimeSpan.FromSeconds(3.2));

            var results = new List<(string raw, string upd)>();
            var firstHitTcs = new TaskCompletionSource(TaskCreationOptions.RunContinuationsAsynchronously);

            var tasks = Mirrors.Select(async baseUrl =>
            {
                try
                {
                    using var perCts = CancellationTokenSource.CreateLinkedTokenSource(raceCts.Token);
                    perCts.CancelAfter(TimeSpan.FromSeconds(3.0));
                    using var req = new HttpRequestMessage(HttpMethod.Get, $"{baseUrl}?t={ts}");
                    req.Headers.CacheControl = new System.Net.Http.Headers.CacheControlHeaderValue { NoCache = true };
                    using var resp = await _http.SendAsync(req, HttpCompletionOption.ResponseContentRead, perCts.Token);
                    if (!resp.IsSuccessStatusCode) return;
                    var raw = await resp.Content.ReadAsStringAsync(perCts.Token);
                    if (!LooksLikeScheduleJson(raw)) return;
                    var upd = ExtractUpdated(raw);
                    lock (results) results.Add((raw, upd));
                    firstHitTcs.TrySetResult();
                }
                catch { }
            }).ToArray();

            var allTask = Task.WhenAll(tasks);
            _ = allTask.ContinueWith(_ => { try { raceCts.Dispose(); } catch { } }, TaskScheduler.Default);

            // Ждём 1-е успешное зеркало + макс. 700мс на более свежее (или макс. 3.2с всего) — НИКОГДА не блокируемся на зависших сокетах!
            var winner = await Task.WhenAny(allTask, firstHitTcs.Task, Task.Delay(3200, ct));
            if (winner == firstHitTcs.Task && !allTask.IsCompleted)
            {
                await Task.WhenAny(allTask, Task.Delay(700, ct));
            }
            try { raceCts.Cancel(); } catch { }

            string? bestRaw = null;
            string bestUpd = "";
            lock (results)
            {
                foreach (var item in results)
                {
                    if (bestRaw == null || string.CompareOrdinal(item.upd, bestUpd) > 0)
                    {
                        bestRaw = item.raw;
                        bestUpd = item.upd;
                    }
                }
            }

            if (bestRaw == null) return false;

            _lastPollUtc = DateTime.UtcNow;
            string prevRaw;
            string prevUpd;
            bool changedOnDisk;
            lock (_lock)
            {
                prevRaw = _cachedRaw;
                prevUpd = _cachedUpdated;
                if (!string.IsNullOrEmpty(prevUpd) && !string.IsNullOrEmpty(bestUpd) && string.CompareOrdinal(bestUpd, prevUpd) < 0)
                {
                    return true;
                }
                changedOnDisk = !string.Equals(bestRaw, prevRaw, StringComparison.Ordinal);
                _cachedRaw = bestRaw;
                _cachedUpdated = bestUpd;
            }

            if (changedOnDisk)
            {
                try
                {
                    var tmp = $"{AppSettings.CachedSchedulePath}.{Guid.NewGuid():N}.tmp";
                    File.WriteAllText(tmp, bestRaw, Encoding.UTF8);
                    File.Move(tmp, AppSettings.CachedSchedulePath, overwrite: true);
                }
                catch { }
            }

            if (notifyOnDiff && _settings.NotifyScheduleChanges && !string.IsNullOrWhiteSpace(prevRaw) && changedOnDisk)
            {
                var diffMsg = DetectGroupDiff(prevRaw, bestRaw, _settings.Group);
                if (!string.IsNullOrWhiteSpace(diffMsg))
                {
                    ScheduleChanged?.Invoke(diffMsg);
                }
            }

            TickLessonsAndTooltip();
            return true;
        }
        catch (OperationCanceledException)
        {
            return false;
        }
        catch
        {
            return false;
        }
        finally
        {
            if (entered)
            {
                try { _pollGate.Release(); } catch { }
            }
        }
    }

    public string BuildTrayTooltip()
    {
        var grp = string.IsNullOrWhiteSpace(_settings.Group) ? "182" : _settings.Group.Trim();
        var raw = GetCachedScheduleJson();
        if (string.IsNullOrWhiteSpace(raw)) return TruncateTray($"Расписание ЧКПЗ · гр. {grp}");

        try
        {
            var now = DateTime.Now;
            var todayIso = now.ToString("yyyy-MM-dd", CultureInfo.InvariantCulture);
            var nowMin = now.Hour * 60 + now.Minute;
            var lessons = ExtractDayLessons(raw, grp, todayIso);
            if (lessons.Count == 0)
            {
                return TruncateTray($"Расписание ЧКПЗ · гр. {grp}\nСегодня пар нет");
            }
            foreach (var l in lessons)
            {
                if (l.StartMin >= 0 && l.EndMin > l.StartMin && nowMin >= l.StartMin && nowMin < l.EndMin)
                {
                    int left = l.EndMin - nowMin;
                    var room = string.IsNullOrEmpty(l.Room) ? "" : $" ({l.Room})";
                    return TruncateTray($"гр. {grp} · Сейчас: {l.N}. {l.Subject}{room} · ещё {left} мин");
                }
            }
            var next = lessons.FirstOrDefault(l => l.StartMin > nowMin);
            if (next != null)
            {
                int inMin = next.StartMin - nowMin;
                var room = string.IsNullOrEmpty(next.Room) ? "" : $" ({next.Room})";
                return TruncateTray($"гр. {grp} · След.: {next.N}. {next.Subject}{room} через {inMin} мин");
            }
            return TruncateTray($"Расписание ЧКПЗ · гр. {grp}\nПары на сегодня закончились");
        }
        catch
        {
            return TruncateTray($"Расписание ЧКПЗ · гр. {grp}");
        }
    }

    public void TickLessonsAndTooltip()
    {
        if (Volatile.Read(ref _disposed) != 0) return;
        TooltipUpdated?.Invoke(BuildTrayTooltip());

        if (!_settings.NotifyBeforeLesson) return;
        var raw = GetCachedScheduleJson();
        if (string.IsNullOrWhiteSpace(raw)) return;

        try
        {
            var grp = string.IsNullOrWhiteSpace(_settings.Group) ? "182" : _settings.Group.Trim();
            var now = DateTime.Now;
            var todayIso = now.ToString("yyyy-MM-dd", CultureInfo.InvariantCulture);
            var nowMin = now.Hour * 60 + now.Minute;
            var lessons = ExtractDayLessons(raw, grp, todayIso);

            foreach (var l in lessons)
            {
                int diff = l.StartMin - nowMin;
                if (diff is >= 8 and <= 11)
                {
                    var key = $"{todayIso}|{grp}|{l.N}|{l.Subject}";
                    lock (_lock)
                    {
                        if (_notifiedLessons.Count > 100) _notifiedLessons.Clear();
                        if (!_notifiedLessons.Add(key)) continue;
                    }
                    var roomStr = string.IsNullOrEmpty(l.Room) ? "" : $" · каб. {l.Room}";
                    var teacherStr = string.IsNullOrEmpty(l.Teacher) ? "" : $"\n{l.Teacher}";
                    UpcomingLesson?.Invoke(
                        $"Скоро {l.N}-я пара (через {diff} мин)",
                        $"{l.Subject}{roomStr}{teacherStr}"
                    );
                    break;
                }
            }
        }
        catch { }
    }

    private sealed record LessonSlot(int N, string Subject, string Room, string Teacher, int StartMin, int EndMin);

    private static (int startMin, int endMin)? TryParseLessonTimes(JsonElement lessonEl)
    {
        if (!lessonEl.TryGetProperty("times", out var tEl) || tEl.ValueKind != JsonValueKind.Array) return null;
        int firstStart = -1, lastEnd = -1;
        foreach (var item in tEl.EnumerateArray())
        {
            if (item.ValueKind != JsonValueKind.String) continue;
            var s = item.GetString() ?? "";
            var m = Regex.Match(s, @"(\d{1,2}):(\d{2})\s*[-–—]\s*(\d{1,2}):(\d{2})");
            if (!m.Success) continue;
            int sh = int.Parse(m.Groups[1].Value, CultureInfo.InvariantCulture);
            int sm = int.Parse(m.Groups[2].Value, CultureInfo.InvariantCulture);
            int eh = int.Parse(m.Groups[3].Value, CultureInfo.InvariantCulture);
            int em = int.Parse(m.Groups[4].Value, CultureInfo.InvariantCulture);
            int sMin = sh * 60 + sm;
            int eMin = eh * 60 + em;
            if (firstStart < 0 || sMin < firstStart) firstStart = sMin;
            if (eMin > lastEnd) lastEnd = eMin;
        }
        return (firstStart >= 0 && lastEnd > firstStart) ? (firstStart, lastEnd) : null;
    }

    private static List<LessonSlot> ExtractDayLessons(string rawJson, string group, string dateIso)
    {
        var list = new List<LessonSlot>();
        using var doc = JsonDocument.Parse(rawJson);
        var root = doc.RootElement;
        JsonElement daysEl;
        if (root.TryGetProperty("groups", out var grps) && grps.ValueKind == JsonValueKind.Object && grps.TryGetProperty(group, out var gDays))
        {
            daysEl = gDays;
        }
        else if (root.TryGetProperty("days", out var dEl))
        {
            daysEl = dEl;
        }
        else return list;

        if (daysEl.ValueKind != JsonValueKind.Array) return list;
        bool parsedDt = DateTime.TryParseExact(dateIso, "yyyy-MM-dd", CultureInfo.InvariantCulture, DateTimeStyles.None, out var dt);
        bool isTue = parsedDt && dt.DayOfWeek == DayOfWeek.Tuesday;
        bool isSat = parsedDt && dt.DayOfWeek == DayOfWeek.Saturday;

        foreach (var d in daysEl.EnumerateArray())
        {
            if (d.TryGetProperty("date", out var dateProp) && dateProp.ValueKind == JsonValueKind.String && dateProp.GetString() == dateIso)
            {
                if (d.TryGetProperty("lessons", out var lArr) && lArr.ValueKind == JsonValueKind.Array)
                {
                    foreach (var l in lArr.EnumerateArray())
                    {
                        int n = l.TryGetProperty("n", out var np) && np.TryGetInt32(out int ni) ? ni : 0;
                        string subj = l.TryGetProperty("subject", out var sp) && sp.ValueKind == JsonValueKind.String ? (sp.GetString() ?? "").Trim() : "";
                        if (string.IsNullOrEmpty(subj)) continue;
                        string room = l.TryGetProperty("room", out var rp) && rp.ValueKind == JsonValueKind.String ? (rp.GetString() ?? "").Trim() : "";
                        string teacher = l.TryGetProperty("teacher", out var tp) && tp.ValueKind == JsonValueKind.String ? (tp.GetString() ?? "").Trim() : "";
                        var parsedTimes = TryParseLessonTimes(l);
                        var (st, en) = parsedTimes ?? ResolveBellMinutes(n, isTue, isSat);
                        list.Add(new LessonSlot(n, subj, room, teacher, st, en));
                    }
                }
                break;
            }
        }
        list.Sort((a, b) => a.N.CompareTo(b.N));
        return list;
    }

    private static (int startMin, int endMin) ResolveBellMinutes(int n, bool isTue, bool isSat)
    {
        if (isTue)
        {
            return n switch
            {
                0 => (8 * 60 + 30, 10 * 60 + 5),
                1 => (10 * 60 + 15, 11 * 60 + 15),
                2 => (11 * 60 + 25, 12 * 60 + 25),
                3 => (13 * 60 + 5, 14 * 60 + 5),
                4 => (14 * 60 + 15, 15 * 60 + 15),
                5 => (15 * 60 + 25, 16 * 60 + 25),
                6 => (16 * 60 + 35, 17 * 60 + 35),
                _ => (-1, -1)
            };
        }
        if (isSat)
        {
            // Субботние звонки ЧКПЗ (2×30 мин + 5 мин перерыв) — 1-в-1 с docs/index.html BELLS[2]
            return n switch
            {
                1 => (8 * 60 + 30, 9 * 60 + 35),
                2 => (9 * 60 + 40, 10 * 60 + 45),
                3 => (11 * 60 + 25, 12 * 60 + 30),
                4 => (12 * 60 + 35, 13 * 60 + 40),
                5 => (13 * 60 + 45, 14 * 60 + 50),
                6 => (14 * 60 + 55, 16 * 60 + 0),
                _ => (-1, -1)
            };
        }
        return n switch
        {
            1 => (8 * 60 + 30, 10 * 60 + 5),
            2 => (10 * 60 + 25, 12 * 60 + 0),
            3 => (12 * 60 + 30, 14 * 60 + 5),
            4 => (14 * 60 + 15, 15 * 60 + 50),
            5 => (16 * 60 + 0, 17 * 60 + 35),
            6 => (17 * 60 + 40, 19 * 60 + 15),
            _ => (-1, -1)
        };
    }

    private static string? DetectGroupDiff(string oldRaw, string newRaw, string group)
    {
        try
        {
            var todayIso = DateTime.Now.ToString("yyyy-MM-dd", CultureInfo.InvariantCulture);
            var oldDays = ExtractGroupMap(oldRaw, group, todayIso);
            var newDays = ExtractGroupMap(newRaw, group, todayIso);
            var changes = new List<string>();
            foreach (var (dateIso, newSig) in newDays)
            {
                if (!oldDays.TryGetValue(dateIso, out var oldSig)) continue;
                if (oldSig != newSig)
                {
                    var lbl = DateTime.TryParseExact(dateIso, "yyyy-MM-dd", CultureInfo.InvariantCulture, DateTimeStyles.None, out var d)
                        ? d.ToString("dd.MM", CultureInfo.InvariantCulture) : dateIso;
                    changes.Add(lbl);
                }
            }
            if (changes.Count == 0) return null;
            return $"Обновилось расписание гр. {group} на {string.Join(", ", changes)}";
        }
        catch
        {
            return null;
        }
    }

    private static Dictionary<string, string> ExtractGroupMap(string raw, string group, string minIso)
    {
        var map = new Dictionary<string, string>();
        using var doc = JsonDocument.Parse(raw);
        var root = doc.RootElement;
        JsonElement daysEl;
        if (root.TryGetProperty("groups", out var grps) && grps.ValueKind == JsonValueKind.Object && grps.TryGetProperty(group, out var gDays))
            daysEl = gDays;
        else if (root.TryGetProperty("days", out var dEl))
            daysEl = dEl;
        else return map;

        if (daysEl.ValueKind != JsonValueKind.Array) return map;
        foreach (var d in daysEl.EnumerateArray())
        {
            var date = d.TryGetProperty("date", out var dp) && dp.ValueKind == JsonValueKind.String ? (dp.GetString() ?? "") : "";
            if (string.CompareOrdinal(date, minIso) < 0) continue;
            var sb = new StringBuilder();
            if (d.TryGetProperty("lessons", out var lArr) && lArr.ValueKind == JsonValueKind.Array)
            {
                foreach (var l in lArr.EnumerateArray())
                {
                    int n = l.TryGetProperty("n", out var np) && np.TryGetInt32(out int ni) ? ni : 0;
                    var s = l.TryGetProperty("subject", out var sp) && sp.ValueKind == JsonValueKind.String ? sp.GetString() : "";
                    var r = l.TryGetProperty("room", out var rp) && rp.ValueKind == JsonValueKind.String ? rp.GetString() : "";
                    sb.Append(n).Append('|').Append(s).Append('|').Append(r).Append(';');
                }
            }
            map[date] = sb.ToString();
        }
        return map;
    }

    private static bool LooksLikeScheduleJson(string raw)
    {
        if (string.IsNullOrWhiteSpace(raw) || raw.Length < 40) return false;
        try
        {
            using var doc = JsonDocument.Parse(raw);
            return doc.RootElement.ValueKind == JsonValueKind.Object &&
                (doc.RootElement.TryGetProperty("groups", out _) || doc.RootElement.TryGetProperty("days", out _));
        }
        catch { return false; }
    }

    private static string ExtractUpdated(string raw)
    {
        try
        {
            using var doc = JsonDocument.Parse(raw);
            if (doc.RootElement.TryGetProperty("updated", out var u) && u.ValueKind == JsonValueKind.String)
                return u.GetString() ?? "";
        }
        catch { }
        return "";
    }

    public static string TruncateTray(string s)
    {
        return s.Length <= 120 ? s : s[..117] + "…";
    }

    public void Dispose()
    {
        if (Interlocked.Exchange(ref _disposed, 1) != 0) return;
        try { _syncTimer?.Dispose(); } catch { }
        try { _remindTimer?.Dispose(); } catch { }
        try { _pollGate.Dispose(); } catch { }
        try { _http.Dispose(); } catch { }
    }
}
