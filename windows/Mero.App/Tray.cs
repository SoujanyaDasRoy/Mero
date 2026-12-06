using System.Runtime.InteropServices;
using Mero.Core.Playback;
using Microsoft.UI.Xaml;
using WinRT.Interop;

namespace Mero.App;

/// <summary>The notification-area icon: click to show Mero, right-click for play/pause, next, previous, show, quit.</summary>
public sealed class Tray : IDisposable
{
    private const uint WmTray = 0x8001, NimAdd = 0, NimDelete = 2, NifMessage = 1, NifIcon = 2, NifTip = 4;
    private const uint WmLButtonUp = 0x202, WmRButtonUp = 0x205, TpmReturnCmd = 0x100, TpmRightButton = 2, MfString = 0;
    private const uint ImageIcon = 1, LrLoadFromFile = 0x10;

    private delegate IntPtr SubclassProc(IntPtr hWnd, uint msg, IntPtr wParam, IntPtr lParam, IntPtr id, IntPtr data);

    [StructLayout(LayoutKind.Sequential, CharSet = CharSet.Unicode)]
    private struct NotifyIconData
    {
        public uint cbSize; public IntPtr hWnd; public uint uID, uFlags, uCallbackMessage; public IntPtr hIcon;
        [MarshalAs(UnmanagedType.ByValTStr, SizeConst = 128)] public string szTip;
        public uint dwState, dwStateMask;
        [MarshalAs(UnmanagedType.ByValTStr, SizeConst = 256)] public string szInfo;
        public uint uVersion;
        [MarshalAs(UnmanagedType.ByValTStr, SizeConst = 64)] public string szInfoTitle;
        public uint dwInfoFlags; public Guid guidItem; public IntPtr hBalloonIcon;
    }

    [StructLayout(LayoutKind.Sequential)] private struct Point { public int X, Y; }

    [DllImport("shell32.dll", CharSet = CharSet.Unicode)] private static extern bool Shell_NotifyIconW(uint message, ref NotifyIconData data);
    [DllImport("comctl32.dll")] private static extern bool SetWindowSubclass(IntPtr hWnd, SubclassProc proc, IntPtr id, IntPtr data);
    [DllImport("comctl32.dll")] private static extern IntPtr DefSubclassProc(IntPtr hWnd, uint msg, IntPtr wParam, IntPtr lParam);
    [DllImport("user32.dll", CharSet = CharSet.Unicode)] private static extern IntPtr LoadImageW(IntPtr inst, string name, uint type, int cx, int cy, uint flags);
    [DllImport("user32.dll")] private static extern IntPtr CreatePopupMenu();
    [DllImport("user32.dll", CharSet = CharSet.Unicode)] private static extern bool AppendMenuW(IntPtr menu, uint flags, UIntPtr id, string text);
    [DllImport("user32.dll")] private static extern uint TrackPopupMenu(IntPtr menu, uint flags, int x, int y, int reserved, IntPtr hWnd, IntPtr rect);
    [DllImport("user32.dll")] private static extern bool DestroyMenu(IntPtr menu);
    [DllImport("user32.dll")] private static extern bool GetCursorPos(out Point p);
    [DllImport("user32.dll")] private static extern bool SetForegroundWindow(IntPtr hWnd);

    private readonly MainWindow _window;
    private readonly IntPtr _hwnd;
    private readonly SubclassProc _proc; // kept so the delegate is not collected while Windows holds it
    private NotifyIconData _data;
    private bool _added;

    public Tray(MainWindow window)
    {
        _window = window;
        _hwnd = WindowNative.GetWindowHandle(window);
        _proc = OnMessage;
        SetWindowSubclass(_hwnd, _proc, 1, IntPtr.Zero);
        var icon = LoadImageW(IntPtr.Zero, Path.Combine(AppContext.BaseDirectory, "Assets", "mero.ico"), ImageIcon, 16, 16, LrLoadFromFile);
        _data = new NotifyIconData
        {
            cbSize = (uint)Marshal.SizeOf<NotifyIconData>(), hWnd = _hwnd, uID = 1, uFlags = NifMessage | NifIcon | NifTip,
            uCallbackMessage = WmTray, hIcon = icon, szTip = "Mero", szInfo = "", szInfoTitle = "",
        };
        _added = Shell_NotifyIconW(NimAdd, ref _data);
    }

    private IntPtr OnMessage(IntPtr hWnd, uint msg, IntPtr wParam, IntPtr lParam, IntPtr id, IntPtr data)
    {
        if (msg == WmTray)
        {
            var e = (uint)(lParam.ToInt64() & 0xFFFF);
            if (e == WmLButtonUp) _window.DispatcherQueue.TryEnqueue(_window.ShowFromTray);
            else if (e == WmRButtonUp) ShowMenu();
            return IntPtr.Zero;
        }
        if (msg == 0x004A && Program.ReadLink(lParam) is { } link) // another Mero was started with a mero:// link
        {
            _window.DispatcherQueue.TryEnqueue(() => _window.OpenLink(link));
            return (IntPtr)1;
        }
        return DefSubclassProc(hWnd, msg, wParam, lParam);
    }

    private void ShowMenu()
    {
        var playing = Services.Player.Status == PlayerStatus.Playing;
        var menu = CreatePopupMenu();
        AppendMenuW(menu, MfString, 1, playing ? "Pause" : "Play");
        AppendMenuW(menu, MfString, 2, "Next");
        AppendMenuW(menu, MfString, 3, "Previous");
        AppendMenuW(menu, MfString, 4, "Show Mero");
        AppendMenuW(menu, MfString, 5, "Quit");
        GetCursorPos(out var p);
        SetForegroundWindow(_hwnd); // or the menu would not close when clicking elsewhere
        var cmd = TrackPopupMenu(menu, TpmReturnCmd | TpmRightButton, p.X, p.Y, 0, _hwnd, IntPtr.Zero);
        DestroyMenu(menu);
        _window.DispatcherQueue.TryEnqueue(() =>
        {
            var player = Services.Player;
            switch (cmd)
            {
                case 1: player.TogglePause(); break;
                case 2: _ = player.NextAsync(); break;
                case 3: _ = player.PreviousAsync(); break;
                case 4: _window.ShowFromTray(); break;
                case 5: _window.Quit(); break;
            }
        });
    }

    public void Dispose()
    {
        if (_added) Shell_NotifyIconW(NimDelete, ref _data);
        _added = false;
    }
}
