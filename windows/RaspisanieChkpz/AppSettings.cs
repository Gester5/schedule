using System.Reflection;
using System.Text.Json;
using Microsoft.Win32;

namespace RaspisanieChkpz;

public sealed class AppSettings
{
    private const string FallbackVersion = "3.3.2";
    private const int FallbackVersionCode = 65;

    public static string AppVersion { get; } = ResolveVersion().ver;
    public static int AppVersionCode { get; } = ResolveVersion().code;

    private const string RunRegPath = @"Software\Microsoft\Windows\CurrentVersion\Run";
    private const string RunRegName = "RaspisanieCHKPZ";
    private static readonly object SaveLock = new();

    public string Group { get; set; } = "182";
    public bool LightTheme { get; set; } = false;
    public string ThemeHex { get; set; } = "#000000";
    public bool MinimizeToTray { get; set; } = true;
    public bool NotifyScheduleChanges { get; set; } = true;
    public bool NotifyBeforeLesson { get; set; } = true;
    public bool TrayHintShown { get; set; } = false;
    public int? WindowX { get; set; }
    public int? WindowY { get; set; }
    public int WindowW { get; set; } = 1080;
    public int WindowH { get; set; } = 780;
    public bool WindowMaximized { get; set; } = false;

    private static (string ver, int code) ResolveVersion()
    {
        try
        {
            var v = Assembly.GetExecutingAssembly().GetName().Version;
            if (v != null && v.Major >= 1)
            {
                var ver = $"{v.Major}.{Math.Max(0, v.Minor)}.{Math.Max(0, v.Build)}";
                int code = v.Revision > 0 ? v.Revision : FallbackVersionCode;
                return (ver, code);
            }
        }
        catch { }
        return (FallbackVersion, FallbackVersionCode);
    }

    public static string DataDir
    {
        get
        {
            var dir = Path.Combine(
                Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
                "RaspisanieCHKPZ"
            );
            Directory.CreateDirectory(dir);
            return dir;
        }
    }

    public static string SettingsPath => Path.Combine(DataDir, "settings.json");
    public static string CachedSchedulePath => Path.Combine(DataDir, "schedule.json");
    public static string WebView2DataDir => Path.Combine(DataDir, "WebView2");

    private static readonly JsonSerializerOptions JsonOpts = new()
    {
        WriteIndented = true,
        PropertyNameCaseInsensitive = true
    };

    public static AppSettings Load()
    {
        try
        {
            if (File.Exists(SettingsPath))
            {
                var raw = File.ReadAllText(SettingsPath);
                var parsed = JsonSerializer.Deserialize<AppSettings>(raw, JsonOpts);
                if (parsed != null)
                {
                    if (string.IsNullOrWhiteSpace(parsed.Group)) parsed.Group = "182";
                    if (parsed.WindowW < 400) parsed.WindowW = 1080;
                    if (parsed.WindowH < 540) parsed.WindowH = 780;
                    return parsed;
                }
            }
        }
        catch { }
        return new AppSettings();
    }

    public void Save()
    {
        lock (SaveLock)
        {
            try
            {
                var json = JsonSerializer.Serialize(this, JsonOpts);
                var tmp = $"{SettingsPath}.{Guid.NewGuid():N}.tmp";
                File.WriteAllText(tmp, json);
                File.Move(tmp, SettingsPath, overwrite: true);
            }
            catch { }
        }
    }

    public static bool IsAutoStartEnabled()
    {
        try
        {
            using var key = Registry.CurrentUser.OpenSubKey(RunRegPath, writable: false);
            var val = key?.GetValue(RunRegName) as string;
            if (string.IsNullOrWhiteSpace(val)) return false;
            var exe = ExtractExePathFromCommand(val);
            return string.IsNullOrEmpty(exe) || File.Exists(exe);
        }
        catch
        {
            return false;
        }
    }

    public static void RefreshAutoStartPathIfEnabled()
    {
        try
        {
            using var key = Registry.CurrentUser.OpenSubKey(RunRegPath, writable: false);
            var val = key?.GetValue(RunRegName) as string;
            if (string.IsNullOrWhiteSpace(val)) return;
            var curExe = Environment.ProcessPath;
            if (string.IsNullOrWhiteSpace(curExe)) return;
            var regExe = ExtractExePathFromCommand(val);
            if (!string.Equals(regExe, curExe, StringComparison.OrdinalIgnoreCase))
            {
                SetAutoStart(true);
            }
        }
        catch { }
    }

    private static string ExtractExePathFromCommand(string cmd)
    {
        var t = cmd.Trim();
        if (t.StartsWith('"'))
        {
            int end = t.IndexOf('"', 1);
            return end > 1 ? t[1..end] : "";
        }
        int sp = t.IndexOf(' ');
        return sp > 0 ? t[..sp] : t;
    }

    public static bool SetAutoStart(bool enable)
    {
        try
        {
            using var key = Registry.CurrentUser.OpenSubKey(RunRegPath, writable: true)
                ?? Registry.CurrentUser.CreateSubKey(RunRegPath);
            if (key == null) return false;
            if (enable)
            {
                var exePath = Environment.ProcessPath;
                if (string.IsNullOrWhiteSpace(exePath)) return false;
                key.SetValue(RunRegName, $"\"{exePath}\" --tray");
            }
            else
            {
                key.DeleteValue(RunRegName, throwOnMissingValue: false);
            }
            return true;
        }
        catch
        {
            return false;
        }
    }
}
