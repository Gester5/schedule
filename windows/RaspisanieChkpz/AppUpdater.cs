using System.Text.Json;

namespace RaspisanieChkpz;

public sealed record AppUpdateInfo(int VersionCode, string VersionName, string DownloadUrl, string Notes);
public sealed record AppUpdateCheckResult(bool NetworkError, AppUpdateInfo? Update);

public static class AppUpdater
{
    private const string VersionJsonUrl = "https://github.com/Gester5/schedule/releases/latest/download/version.json";
    private const string FallbackReleasePage = "https://github.com/Gester5/schedule/releases/latest";

    private static readonly HttpClient Http = new()
    {
        Timeout = TimeSpan.FromSeconds(12)
    };

    static AppUpdater()
    {
        Http.DefaultRequestHeaders.UserAgent.ParseAdd($"chkpz-schedule-windows/{AppSettings.AppVersion}");
    }

    public static async Task<AppUpdateCheckResult> CheckAsync(CancellationToken ct = default)
    {
        try
        {
            using var resp = await Http.GetAsync($"{VersionJsonUrl}?t={DateTimeOffset.UtcNow.ToUnixTimeSeconds()}", ct);
            if (!resp.IsSuccessStatusCode) return new AppUpdateCheckResult(NetworkError: true, Update: null);
            var raw = await resp.Content.ReadAsStringAsync(ct);
            using var doc = JsonDocument.Parse(raw);
            var root = doc.RootElement;
            if (root.ValueKind != JsonValueKind.Object) return new AppUpdateCheckResult(NetworkError: true, Update: null);

            int code = root.TryGetProperty("versionCode", out var vc) && vc.TryGetInt32(out int vci) ? vci : 0;
            string name = root.TryGetProperty("versionName", out var vn) && vn.ValueKind == JsonValueKind.String
                ? (vn.GetString() ?? "").Trim()
                : "";
            string winUrl = root.TryGetProperty("winUrl", out var wu) && wu.ValueKind == JsonValueKind.String && !string.IsNullOrWhiteSpace(wu.GetString())
                ? wu.GetString()!.Trim()
                : FallbackReleasePage;
            string notes = root.TryGetProperty("notes", out var nt) && nt.ValueKind == JsonValueKind.String
                ? (nt.GetString() ?? "").Trim()
                : "";
            if (code > AppSettings.AppVersionCode && !string.IsNullOrWhiteSpace(name))
            {
                return new AppUpdateCheckResult(NetworkError: false, Update: new AppUpdateInfo(code, name, winUrl, notes));
            }
            return new AppUpdateCheckResult(NetworkError: false, Update: null);
        }
        catch (OperationCanceledException) when (ct.IsCancellationRequested)
        {
            return new AppUpdateCheckResult(NetworkError: false, Update: null);
        }
        catch
        {
            return new AppUpdateCheckResult(NetworkError: true, Update: null);
        }
    }
}
