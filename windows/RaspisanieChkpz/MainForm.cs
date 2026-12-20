using System.Diagnostics;
using System.Reflection;
using System.Text.Json;
using Microsoft.Web.WebView2.Core;
using Microsoft.Web.WebView2.WinForms;
using Microsoft.Win32;

namespace RaspisanieChkpz;

public sealed class MainForm : Form
{
    private readonly AppSettings _settings;
    private readonly ScheduleWatcher _watcher;
    private readonly LocalBridgeServer _bridge;
    private readonly WebView2 _webView;
    private readonly NotifyIcon _trayIcon;
    private readonly ContextMenuStrip _trayMenu;
    private readonly ToolStripMenuItem _miNextLesson;
    private readonly ToolStripMenuItem _miAutoStart;
    private readonly ToolStripMenuItem _miMinToTray;
    private readonly Icon _appIcon;
    private readonly CancellationTokenSource _lifetimeCts = new();
    private Uri _bridgeOriginUri = new("http://127.0.0.1/");
    private bool _reallyExiting;
    private bool _startHidden;
    private FormWindowState _lastNonMinimizedState;
    private int _cleanedUp;

    public MainForm(AppSettings settings, bool startHidden)
    {
        _settings = settings;
        _startHidden = startHidden;
        _lastNonMinimizedState = settings.WindowMaximized ? FormWindowState.Maximized : FormWindowState.Normal;

        Text = "Расписание ЧКПЗ · ЮУрГУ";
        MinimumSize = new Size(400, 540);
        BackColor = _settings.LightTheme ? Color.FromArgb(245, 245, 244) : Color.Black;

        _appIcon = LoadEmbeddedIcon();
        Icon = _appIcon;
        RestoreWindowBounds();

        // Устраняем визуальную вспышку окна при автозапуске с --tray
        if (_startHidden)
        {
            Opacity = 0;
            ShowInTaskbar = false;
        }

        _watcher = new ScheduleWatcher(_settings);
        _bridge = new LocalBridgeServer(_watcher);
        _bridge.Start();
        _bridgeOriginUri = new Uri(_bridge.BaseUrl);

        _webView = new WebView2
        {
            Dock = DockStyle.Fill,
            DefaultBackgroundColor = _settings.LightTheme ? Color.FromArgb(245, 245, 244) : Color.Black
        };
        Controls.Add(_webView);

        // Иконка и контекстное меню системного трея Windows
        _miNextLesson = new ToolStripMenuItem("Расписание ЧКПЗ") { Enabled = false };
        _miAutoStart = new ToolStripMenuItem("Запускать вместе с Windows")
        {
            CheckOnClick = true,
            Checked = AppSettings.IsAutoStartEnabled()
        };
        _miAutoStart.Click += (_, _) =>
        {
            if (!AppSettings.SetAutoStart(_miAutoStart.Checked))
            {
                _miAutoStart.Checked = AppSettings.IsAutoStartEnabled();
            }
        };

        _miMinToTray = new ToolStripMenuItem("Сворачивать в трей при закрытии")
        {
            CheckOnClick = true,
            Checked = _settings.MinimizeToTray
        };
        _miMinToTray.Click += (_, _) =>
        {
            _settings.MinimizeToTray = _miMinToTray.Checked;
            _settings.Save();
        };

        _trayMenu = new ContextMenuStrip();
        _trayMenu.Items.Add(_miNextLesson);
        _trayMenu.Items.Add(new ToolStripSeparator());
        _trayMenu.Items.Add("Открыть окно", null, (_, _) => ShowAndActivate());
        _trayMenu.Items.Add("Обновить расписание", null, async (_, _) => await RefreshScheduleFromTrayAsync());
        _trayMenu.Items.Add(new ToolStripSeparator());
        _trayMenu.Items.Add(_miAutoStart);
        _trayMenu.Items.Add(_miMinToTray);
        _trayMenu.Items.Add("Проверить обновления", null, async (_, _) => await CheckUpdatesAsync(userInitiated: true));
        _trayMenu.Items.Add(new ToolStripSeparator());
        _trayMenu.Items.Add("Выход", null, (_, _) => ExitApplication());

        _trayIcon = new NotifyIcon
        {
            Icon = _appIcon,
            Text = ScheduleWatcher.TruncateTray($"Расписание ЧКПЗ · гр. {_settings.Group}"),
            ContextMenuStrip = _trayMenu,
            Visible = true
        };
        _trayIcon.MouseClick += (_, e) =>
        {
            if (e.Button == MouseButtons.Left)
            {
                if (Visible && WindowState != FormWindowState.Minimized) Hide();
                else ShowAndActivate();
            }
        };
        _trayIcon.BalloonTipClicked += (_, _) => ShowAndActivate();

        _watcher.TooltipUpdated += tip => BeginInvokeSafe(() =>
        {
            _trayIcon.Text = ScheduleWatcher.TruncateTray(tip);
            _miNextLesson.Text = tip.Replace('\n', ' ').Replace("&", "&&");
        });
        _watcher.ScheduleChanged += msg => BeginInvokeSafe(() =>
        {
            _trayIcon.ShowBalloonTip(6000, "Изменение расписания", msg, ToolTipIcon.Info);
            try { _webView.CoreWebView2?.ExecuteScriptAsync("if(typeof fetchSchedule==='function')fetchSchedule();"); } catch { }
        });
        _watcher.UpcomingLesson += (title, body) => BeginInvokeSafe(() =>
        {
            _trayIcon.ShowBalloonTip(7000, title, body, ToolTipIcon.Info);
        });

        SystemEvents.SessionEnding += OnSessionEnding;
        Application.ApplicationExit += OnApplicationExit;

        Load += OnFormLoadAsync;
        Shown += (_, _) =>
        {
            WinTheme.ApplyTitleBarTheme(Handle, _settings.LightTheme, _settings.ThemeHex);
            if (_startHidden)
            {
                _startHidden = false;
                Hide();
                Opacity = 1;
                ShowInTaskbar = true;
            }
        };
        FormClosing += OnFormClosing;
        ResizeEnd += (_, _) => SaveWindowBounds();
        SizeChanged += (_, _) =>
        {
            if (!_startHidden && WindowState != FormWindowState.Minimized)
            {
                var prev = _lastNonMinimizedState;
                _lastNonMinimizedState = WindowState;
                if (prev != WindowState) SaveWindowBounds();
            }
        };
    }

    private void OnSessionEnding(object? sender, SessionEndingEventArgs e)
    {
        _reallyExiting = true;
        SaveWindowBounds();
        CleanupResources();
    }

    private void OnApplicationExit(object? sender, EventArgs e)
    {
        CleanupResources();
    }

    private static Icon LoadEmbeddedIcon()
    {
        try
        {
            using var s = Assembly.GetExecutingAssembly().GetManifestResourceStream("RaspisanieChkpz.Assets.app.ico");
            if (s != null) return new Icon(s);
        }
        catch { }
        return SystemIcons.Application;
    }

    private void RestoreWindowBounds()
    {
        StartPosition = FormStartPosition.CenterScreen;
        Size = new Size(Math.Clamp(_settings.WindowW, 400, 2200), Math.Clamp(_settings.WindowH, 540, 1400));
        if (_settings.WindowX.HasValue && _settings.WindowY.HasValue)
        {
            var rect = new Rectangle(_settings.WindowX.Value, _settings.WindowY.Value, Size.Width, Size.Height);
            if (Screen.AllScreens.Any(sc => sc.WorkingArea.IntersectsWith(rect)))
            {
                StartPosition = FormStartPosition.Manual;
                Location = new Point(_settings.WindowX.Value, _settings.WindowY.Value);
            }
        }
        if (_settings.WindowMaximized && !_startHidden)
        {
            WindowState = FormWindowState.Maximized;
        }
    }

    private void SaveWindowBounds()
    {
        try
        {
            var bounds = WindowState == FormWindowState.Normal ? Bounds : RestoreBounds;
            if (bounds.Width >= 400 && bounds.Height >= 540)
            {
                _settings.WindowX = bounds.X;
                _settings.WindowY = bounds.Y;
                _settings.WindowW = bounds.Width;
                _settings.WindowH = bounds.Height;
            }
            if (!_startHidden)
            {
                var effectiveState = WindowState == FormWindowState.Minimized
                    ? _lastNonMinimizedState
                    : WindowState;
                _settings.WindowMaximized = effectiveState == FormWindowState.Maximized;
            }
            _settings.Save();
        }
        catch { }
    }

    private bool IsAllowedInAppNavigation(string? rawUri)
    {
        if (string.IsNullOrWhiteSpace(rawUri)) return true;
        if (rawUri.StartsWith("about:", StringComparison.OrdinalIgnoreCase) ||
            rawUri.StartsWith("data:", StringComparison.OrdinalIgnoreCase) ||
            rawUri.StartsWith("blob:", StringComparison.OrdinalIgnoreCase))
        {
            return true;
        }
        if (!Uri.TryCreate(rawUri, UriKind.Absolute, out var uri)) return false;
        bool sameOrigin =
            uri.Scheme.Equals(_bridgeOriginUri.Scheme, StringComparison.OrdinalIgnoreCase) &&
            uri.Host.Equals(_bridgeOriginUri.Host, StringComparison.OrdinalIgnoreCase) &&
            uri.Port == _bridgeOriginUri.Port;
        if (!sameOrigin) return false;
        return uri.AbsolutePath is "/" or "/index.html";
    }

    private async void OnFormLoadAsync(object? sender, EventArgs e)
    {
        WinTheme.ApplyTitleBarTheme(Handle, _settings.LightTheme, _settings.ThemeHex);
        _watcher.Start();

        try
        {
            var env = await CoreWebView2Environment.CreateAsync(null, AppSettings.WebView2DataDir);
            if (IsDisposed || _lifetimeCts.IsCancellationRequested) return;
            await _webView.EnsureCoreWebView2Async(env);
            if (IsDisposed || _lifetimeCts.IsCancellationRequested) return;

            var core = _webView.CoreWebView2;
            core.Settings.AreDefaultContextMenusEnabled = true;
            core.Settings.AreDevToolsEnabled = false;
            core.Settings.IsStatusBarEnabled = false;
            core.Settings.IsZoomControlEnabled = true;

            // Пробрасываем локальный прямой мост (poo.susu.ru + edu.susu.ru без VPN) и закрытый токен X-Bridge-Token в fetch
            var bridgeJs = JsonSerializer.Serialize(_bridge.BaseUrl);
            var tokenJs = JsonSerializer.Serialize(_bridge.BridgeToken);
            var verJs = JsonSerializer.Serialize(AppSettings.AppVersion);
            var initScript =
                "(() => {\n" +
                $"  const __base = {bridgeJs};\n" +
                $"  const __tok = {tokenJs};\n" +
                "  window.__WIN_DESKTOP__ = true;\n" +
                "  window.__WIN_LOCAL_BRIDGE__ = __base;\n" +
                $"  window.__WIN_APP_VERSION__ = {verJs};\n" +
                "  const __origFetch = window.fetch.bind(window);\n" +
                "  window.fetch = function(input, init) {\n" +
                "    try {\n" +
                "      const urlStr = typeof input === 'string' ? input : (input && input.url ? input.url : '');\n" +
                "      const resolved = new URL(urlStr, window.location.href);\n" +
                "      if (resolved.origin === __base) {\n" +
                "        const opts = Object.assign({}, init);\n" +
                "        const hdrs = new Headers(opts.headers || (input instanceof Request ? input.headers : undefined));\n" +
                "        hdrs.set('X-Bridge-Token', __tok);\n" +
                "        opts.headers = hdrs;\n" +
                "        return __origFetch(input, opts);\n" +
                "      }\n" +
                "    } catch (_) {}\n" +
                "    return __origFetch(input, init);\n" +
                "  };\n" +
                "})();\n";
            await core.AddScriptToExecuteOnDocumentCreatedAsync(initScript);

            core.WebMessageReceived += (_, args) => HandleWebMessage(args.TryGetWebMessageAsString());
            core.NewWindowRequested += (_, args) =>
            {
                args.Handled = true;
                OpenExternalUrl(args.Uri);
            };
            core.NavigationStarting += (_, args) =>
            {
                if (!IsAllowedInAppNavigation(args.Uri))
                {
                    args.Cancel = true;
                    OpenExternalUrl(args.Uri);
                }
            };

            core.Navigate(_bridge.BaseUrl + "/");

            // Тихая отменяемая проверка обновлений через 8 секунд после старта
            _ = RunDelayedUpdateCheckAsync(_lifetimeCts.Token);
        }
        catch (WebView2RuntimeNotFoundException)
        {
            var res = MessageBox.Show(
                "Для работы приложения требуется компонент Microsoft Edge WebView2 Runtime (обычно уже встроен в Windows 10/11).\n\nОткрыть официальную страницу загрузки Microsoft?",
                "Требуется WebView2 Runtime",
                MessageBoxButtons.YesNo,
                MessageBoxIcon.Warning
            );
            if (res == DialogResult.Yes)
            {
                OpenExternalUrl("https://developer.microsoft.com/ru-ru/microsoft-edge/webview2/");
            }
            ExitApplication();
        }
        catch (Exception ex)
        {
            MessageBox.Show($"Не удалось запустить окно приложения:\n{ex.Message}", "Расписание ЧКПЗ", MessageBoxButtons.OK, MessageBoxIcon.Error);
            ExitApplication();
        }
    }

    private async Task RunDelayedUpdateCheckAsync(CancellationToken ct)
    {
        try
        {
            await Task.Delay(8000, ct);
            if (!ct.IsCancellationRequested)
            {
                await CheckUpdatesAsync(userInitiated: false);
            }
        }
        catch { }
    }

    private void HandleWebMessage(string? raw)
    {
        if (string.IsNullOrWhiteSpace(raw)) return;
        try
        {
            using var doc = JsonDocument.Parse(raw);
            var root = doc.RootElement;
            var type = root.TryGetProperty("type", out var tp) && tp.ValueKind == JsonValueKind.String ? tp.GetString() : "";
            if (type == "state")
            {
                bool light = root.TryGetProperty("light", out var lt) && lt.ValueKind == JsonValueKind.True;
                string hex = root.TryGetProperty("hex", out var hx) && hx.ValueKind == JsonValueKind.String ? (hx.GetString() ?? "") : "";
                string grp = root.TryGetProperty("group", out var gr) && gr.ValueKind == JsonValueKind.String ? (gr.GetString() ?? "") : "";
                bool dirty = false;
                if (_settings.LightTheme != light || (!string.IsNullOrEmpty(hex) && _settings.ThemeHex != hex))
                {
                    _settings.LightTheme = light;
                    if (!string.IsNullOrEmpty(hex)) _settings.ThemeHex = hex;
                    dirty = true;
                    var bg = light ? Color.FromArgb(245, 245, 244) : Color.Black;
                    WinTheme.ApplyTitleBarTheme(Handle, light, _settings.ThemeHex);
                    BackColor = bg;
                    try { _webView.DefaultBackgroundColor = bg; } catch { }
                }
                if (!string.IsNullOrWhiteSpace(grp) && _settings.Group != grp.Trim())
                {
                    _settings.Group = grp.Trim();
                    dirty = true;
                    _watcher.TickLessonsAndTooltip();
                }
                if (dirty) _settings.Save();
            }
        }
        catch { }
    }

    private async Task RefreshScheduleFromTrayAsync()
    {
        try
        {
            bool ok = await _watcher.PollScheduleAsync(notifyOnDiff: false, _lifetimeCts.Token);
            BeginInvokeSafe(() =>
            {
                try { _webView.CoreWebView2?.ExecuteScriptAsync("if(typeof fetchSchedule==='function')fetchSchedule();"); } catch { }
                _trayIcon.ShowBalloonTip(3000, "Расписание ЧКПЗ",
                    ok ? "Расписание обновлено" : "Не удалось подключиться — показан кэш",
                    ok ? ToolTipIcon.Info : ToolTipIcon.Warning);
            });
        }
        catch { }
    }

    private async Task CheckUpdatesAsync(bool userInitiated)
    {
        try
        {
            var res = await AppUpdater.CheckAsync(_lifetimeCts.Token);
            if (_lifetimeCts.IsCancellationRequested) return;
            BeginInvokeSafe(() =>
            {
                if (res.NetworkError)
                {
                    if (userInitiated)
                    {
                        MessageBox.Show("Не удалось проверить обновления — проверьте подключение к интернету.",
                            "Ошибка сети", MessageBoxButtons.OK, MessageBoxIcon.Warning);
                    }
                    return;
                }
                var upd = res.Update;
                if (upd == null)
                {
                    if (userInitiated)
                    {
                        MessageBox.Show($"У вас установлена последняя версия v{AppSettings.AppVersion}.",
                            "Обновления не требуются", MessageBoxButtons.OK, MessageBoxIcon.Information);
                    }
                    return;
                }
                var msg = $"Доступно обновление Расписание ЧКПЗ v{upd.VersionName}!\n\n{upd.Notes}\n\nСкачать новую версию для Windows?";
                var ans = MessageBox.Show(msg, "Доступно обновление", MessageBoxButtons.YesNo, MessageBoxIcon.Information);
                if (ans == DialogResult.Yes)
                {
                    OpenExternalUrl(upd.DownloadUrl);
                }
            });
        }
        catch { }
    }

    public void ShowAndActivate()
    {
        BeginInvokeSafe(() =>
        {
            Opacity = 1;
            ShowInTaskbar = true;
            Show();
            if (WindowState == FormWindowState.Minimized)
            {
                WindowState = _settings.WindowMaximized ? FormWindowState.Maximized : FormWindowState.Normal;
            }
            Activate();
            TopMost = true;
            TopMost = false;
            Focus();
        });
    }

    private void OnFormClosing(object? sender, FormClosingEventArgs e)
    {
        SaveWindowBounds();
        if (!_reallyExiting && e.CloseReason == CloseReason.UserClosing && _settings.MinimizeToTray)
        {
            e.Cancel = true;
            Hide();
            if (!_settings.TrayHintShown)
            {
                _settings.TrayHintShown = true;
                _settings.Save();
                _trayIcon.ShowBalloonTip(4000, "Расписание ЧКПЗ свернулось в трей",
                    "Приложение продолжает проверять замены расписания. Нажмите на иконку в трее, чтобы открыть снова.",
                    ToolTipIcon.Info);
            }
            return;
        }
        CleanupResources();
    }

    private void ExitApplication()
    {
        _reallyExiting = true;
        SaveWindowBounds();
        CleanupResources();
        try { Close(); } catch { }
        Application.Exit();
    }

    private void CleanupResources()
    {
        if (Interlocked.Exchange(ref _cleanedUp, 1) != 0) return;
        try { _lifetimeCts.Cancel(); } catch { }
        try { _trayIcon.Visible = false; _trayIcon.Dispose(); } catch { }
        try { _trayMenu.Dispose(); } catch { }
        try { _watcher.Dispose(); } catch { }
        try { _bridge.Dispose(); } catch { }
        try { _webView.Dispose(); } catch { }
        try { _appIcon.Dispose(); } catch { }
        try { _lifetimeCts.Dispose(); } catch { }
    }

    protected override void Dispose(bool disposing)
    {
        if (disposing)
        {
            SystemEvents.SessionEnding -= OnSessionEnding;
            Application.ApplicationExit -= OnApplicationExit;
            CleanupResources();
        }
        base.Dispose(disposing);
    }

    private static void OpenExternalUrl(string? url)
    {
        if (string.IsNullOrWhiteSpace(url)) return;
        if (!Uri.TryCreate(url, UriKind.Absolute, out var uri)) return;
        if (!uri.Scheme.Equals("https", StringComparison.OrdinalIgnoreCase) &&
            !uri.Scheme.Equals("http", StringComparison.OrdinalIgnoreCase) &&
            !uri.Scheme.Equals("tg", StringComparison.OrdinalIgnoreCase))
        {
            return;
        }
        try
        {
            Process.Start(new ProcessStartInfo(uri.AbsoluteUri) { UseShellExecute = true });
        }
        catch { }
    }

    private void BeginInvokeSafe(Action action)
    {
        if (IsDisposed || !IsHandleCreated) return;
        try
        {
            if (InvokeRequired) BeginInvoke(action);
            else action();
        }
        catch { }
    }
}
