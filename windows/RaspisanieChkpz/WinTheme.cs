using System.Runtime.InteropServices;

namespace RaspisanieChkpz;

internal static class WinTheme
{
    private const int DWMWA_USE_IMMERSIVE_DARK_MODE_BEFORE_20H1 = 19;
    private const int DWMWA_USE_IMMERSIVE_DARK_MODE = 20;
    private const int DWMWA_CAPTION_COLOR = 35;
    private const uint SWP_NOSIZE = 0x0001;
    private const uint SWP_NOMOVE = 0x0002;
    private const uint SWP_NOZORDER = 0x0004;
    private const uint SWP_NOACTIVATE = 0x0010;
    private const uint SWP_FRAMECHANGED = 0x0020;

    [DllImport("dwmapi.dll", PreserveSig = true)]
    private static extern int DwmSetWindowAttribute(IntPtr hwnd, int attr, ref int attrValue, int attrSize);

    [DllImport("user32.dll", SetLastError = true)]
    private static extern bool SetWindowPos(IntPtr hWnd, IntPtr hWndInsertAfter, int x, int y, int cx, int cy, uint uFlags);

    /// <summary>
    /// Синхронизирует нативный заголовок окна Windows 10/11 с тёмной или светлой темой приложения.
    /// </summary>
    public static void ApplyTitleBarTheme(IntPtr hwnd, bool light, string? hexColor = null)
    {
        if (hwnd == IntPtr.Zero) return;
        try
        {
            int darkVal = light ? 0 : 1;
            int hr = DwmSetWindowAttribute(hwnd, DWMWA_USE_IMMERSIVE_DARK_MODE, ref darkVal, sizeof(int));
            if (hr != 0)
            {
                DwmSetWindowAttribute(hwnd, DWMWA_USE_IMMERSIVE_DARK_MODE_BEFORE_20H1, ref darkVal, sizeof(int));
            }

            if (!string.IsNullOrWhiteSpace(hexColor) && TryParseHexToColorRef(hexColor, out int colorRef))
            {
                DwmSetWindowAttribute(hwnd, DWMWA_CAPTION_COLOR, ref colorRef, sizeof(int));
            }

            // Принудительно перерисовываем неклиентскую рамку (особенно важно на Windows 10 при смене темы на лету)
            SetWindowPos(hwnd, IntPtr.Zero, 0, 0, 0, 0, SWP_NOMOVE | SWP_NOSIZE | SWP_NOZORDER | SWP_NOACTIVATE | SWP_FRAMECHANGED);
        }
        catch { }
    }

    private static bool TryParseHexToColorRef(string hex, out int colorRef)
    {
        colorRef = 0;
        var s = hex.Trim().TrimStart('#');
        if (s.Length != 6) return false;
        if (!int.TryParse(s[0..2], System.Globalization.NumberStyles.HexNumber, null, out int r)) return false;
        if (!int.TryParse(s[2..4], System.Globalization.NumberStyles.HexNumber, null, out int g)) return false;
        if (!int.TryParse(s[4..6], System.Globalization.NumberStyles.HexNumber, null, out int b)) return false;
        // Win32 COLORREF: 0x00BBGGRR
        colorRef = (b << 16) | (g << 8) | r;
        return true;
    }
}
