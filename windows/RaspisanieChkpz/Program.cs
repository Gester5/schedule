namespace RaspisanieChkpz;

internal static class Program
{
    private const string MutexName = "Local\\RaspisanieCHKPZ_WinApp_SingleInstance_v1";
    private const string WakeEventName = "Local\\RaspisanieCHKPZ_WinApp_Wake_v1";

    [STAThread]
    static void Main(string[] args)
    {
        using var mutex = new Mutex(initiallyOwned: true, MutexName, out bool isFirstInstance);
        if (!isFirstInstance)
        {
            // Уже запущен экземпляр — пробуждаем его окно и выходим
            try
            {
                using var wake = EventWaitHandle.OpenExisting(WakeEventName);
                wake.Set();
            }
            catch { }
            return;
        }

        ApplicationConfiguration.Initialize();
        AppSettings.RefreshAutoStartPathIfEnabled();

        bool startHidden = args.Any(a => a.Equals("--tray", StringComparison.OrdinalIgnoreCase));
        var settings = AppSettings.Load();
        using var form = new MainForm(settings, startHidden);

        using var wakeHandle = new EventWaitHandle(false, EventResetMode.AutoReset, WakeEventName);
        using var exitCts = new CancellationTokenSource();
        int wakeStarted = 0;
        form.HandleCreated += (_, _) =>
        {
            if (Interlocked.Exchange(ref wakeStarted, 1) != 0) return;
            var wakeThread = new Thread(() =>
            {
                var handles = new WaitHandle[] { wakeHandle, exitCts.Token.WaitHandle };
                try
                {
                    while (WaitHandle.WaitAny(handles) == 0)
                    {
                        form.ShowAndActivate();
                    }
                }
                catch { }
            })
            { IsBackground = true };
            wakeThread.Start();
        };

        try
        {
            Application.Run(form);
        }
        finally
        {
            exitCts.Cancel();
        }
    }
}
