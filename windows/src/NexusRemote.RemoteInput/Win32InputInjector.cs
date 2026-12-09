using System.Runtime.InteropServices;
using NexusRemote.Core;

namespace NexusRemote.RemoteInput;

public interface IInputInjector
{
    void MoveMouseRelative(int dx, int dy);
    void MoveMouseAbsolute(ushort normX, ushort normY, byte action);
    void MouseButton(byte button, byte action);
    void MouseScroll(int deltaX, int deltaY);
    void KeyEvent(ushort vkCode, ushort modifiers, byte action, string? textRune);
    void SendMediaVirtualKey(ushort vkCode);
}

public sealed class Win32InputInjector : IInputInjector
{
    private const uint InputMouse = 0;
    private const uint InputKeyboard = 1;

    private const uint MouseEventFMove = 0x0001;
    private const uint MouseEventFLeftDown = 0x0002;
    private const uint MouseEventFLeftUp = 0x0004;
    private const uint MouseEventFRightDown = 0x0008;
    private const uint MouseEventFRightUp = 0x0010;
    private const uint MouseEventFMiddleDown = 0x0020;
    private const uint MouseEventFMiddleUp = 0x0040;
    private const uint MouseEventFWheel = 0x0800;
    private const uint MouseEventFHWheel = 0x1000;
    private const uint MouseEventFVirtualDesk = 0x4000;
    private const uint MouseEventFAbsolute = 0x8000;

    private const uint KeyEventFExtendedKey = 0x0001;
    private const uint KeyEventFKeyUp = 0x0002;
    private const uint KeyEventFUnicode = 0x0004;
    private const uint KeyEventFScanCode = 0x0008;

    private const ushort VkControl = 0x11;
    private const ushort VkShift = 0x10;
    private const ushort VkMenu = 0x12; // Alt
    private const ushort VkLWin = 0x5B;

    public void MoveMouseRelative(int dx, int dy)
    {
        if (dx == 0 && dy == 0) return;
        SendMouseInput(dx, dy, 0, MouseEventFMove);
    }

    public void MoveMouseAbsolute(ushort normX, ushort normY, byte action)
    {
        uint flags = MouseEventFMove | MouseEventFAbsolute | MouseEventFVirtualDesk;
        if (action == 1) flags |= MouseEventFLeftDown;
        else if (action == 2) flags |= MouseEventFLeftUp;
        else if (action == 3)
        {
            SendMouseInput(normX, normY, 0, MouseEventFMove | MouseEventFAbsolute | MouseEventFVirtualDesk);
            SendMouseInput(0, 0, 0, MouseEventFRightDown | MouseEventFRightUp);
            return;
        }
        SendMouseInput(normX, normY, 0, flags);
    }

    public void MouseButton(byte button, byte action)
    {
        // button: 1=Left, 2=Right, 3=Middle; action: 1=Down, 2=Up, 3=Click, 4=DoubleClick
        uint downFlag = button switch
        {
            1 => MouseEventFLeftDown,
            2 => MouseEventFRightDown,
            3 => MouseEventFMiddleDown,
            _ => 0
        };
        uint upFlag = button switch
        {
            1 => MouseEventFLeftUp,
            2 => MouseEventFRightUp,
            3 => MouseEventFMiddleUp,
            _ => 0
        };
        if (downFlag == 0) return;

        switch (action)
        {
            case 1:
                SendMouseInput(0, 0, 0, downFlag);
                break;
            case 2:
                SendMouseInput(0, 0, 0, upFlag);
                break;
            case 3:
                SendMouseInput(0, 0, 0, downFlag | upFlag);
                break;
            case 4:
                SendMouseInput(0, 0, 0, downFlag | upFlag);
                SendMouseInput(0, 0, 0, downFlag | upFlag);
                break;
        }
    }

    public void MouseScroll(int deltaX, int deltaY)
    {
        if (deltaY != 0)
            SendMouseInput(0, 0, deltaY, MouseEventFWheel);
        if (deltaX != 0)
            SendMouseInput(0, 0, deltaX, MouseEventFHWheel);
    }

    public void KeyEvent(ushort vkCode, ushort modifiers, byte action, string? textRune)
    {
        // Note: Keys are never logged or persisted.
        if (!string.IsNullOrEmpty(textRune) && modifiers == 0)
        {
            foreach (var ch in textRune)
            {
                SendUnicodeChar(ch, isKeyUp: false);
                SendUnicodeChar(ch, isKeyUp: true);
            }
            return;
        }

        var modList = new List<ushort>(4);
        if ((modifiers & 0x01) != 0) modList.Add(VkControl);
        if ((modifiers & 0x02) != 0) modList.Add(VkShift);
        if ((modifiers & 0x04) != 0) modList.Add(VkMenu);
        if ((modifiers & 0x08) != 0) modList.Add(VkLWin);

        if (action is 1 or 3)
        {
            foreach (var mod in modList) SendVirtualKey(mod, isKeyUp: false);
            if (vkCode != 0) SendVirtualKey(vkCode, isKeyUp: false);
        }
        if (action is 2 or 3)
        {
            if (vkCode != 0) SendVirtualKey(vkCode, isKeyUp: true);
            for (int i = modList.Count - 1; i >= 0; i--) SendVirtualKey(modList[i], isKeyUp: true);
        }
    }

    public void SendMediaVirtualKey(ushort vkCode)
    {
        SendVirtualKey(vkCode, isKeyUp: false);
        SendVirtualKey(vkCode, isKeyUp: true);
    }

    private static void SendMouseInput(int dx, int dy, int mouseData, uint flags)
    {
        var input = new INPUT
        {
            type = InputMouse,
            U = new InputUnion
            {
                mi = new MOUSEINPUT
                {
                    dx = dx,
                    dy = dy,
                    mouseData = unchecked((uint)mouseData),
                    dwFlags = flags,
                    time = 0,
                    dwExtraInfo = IntPtr.Zero
                }
            }
        };
        _ = SendInput(1, [input], Marshal.SizeOf<INPUT>());
    }

    private static void SendVirtualKey(ushort vk, bool isKeyUp)
    {
        var scan = (ushort)MapVirtualKey(vk, 0);
        uint flags = isKeyUp ? KeyEventFKeyUp : 0;
        if (IsExtendedKey(vk)) flags |= KeyEventFExtendedKey;

        var input = new INPUT
        {
            type = InputKeyboard,
            U = new InputUnion
            {
                ki = new KEYBDINPUT
                {
                    wVk = vk,
                    wScan = scan,
                    dwFlags = flags,
                    time = 0,
                    dwExtraInfo = IntPtr.Zero
                }
            }
        };
        _ = SendInput(1, [input], Marshal.SizeOf<INPUT>());
    }

    private static void SendUnicodeChar(char ch, bool isKeyUp)
    {
        var input = new INPUT
        {
            type = InputKeyboard,
            U = new InputUnion
            {
                ki = new KEYBDINPUT
                {
                    wVk = 0,
                    wScan = ch,
                    dwFlags = KeyEventFUnicode | (isKeyUp ? KeyEventFKeyUp : 0),
                    time = 0,
                    dwExtraInfo = IntPtr.Zero
                }
            }
        };
        _ = SendInput(1, [input], Marshal.SizeOf<INPUT>());
    }

    private static bool IsExtendedKey(ushort vk) =>
        vk is 0x21 or 0x22 or 0x23 or 0x24 or 0x25 or 0x26 or 0x27 or 0x28 or 0x2D or 0x2E or 0x5B or 0x5C or 0xA3 or 0xA5;

    [DllImport("user32.dll", SetLastError = true)]
    private static extern uint SendInput(uint nInputs, INPUT[] pInputs, int cbSize);

    [DllImport("user32.dll")]
    private static extern uint MapVirtualKey(uint uCode, uint uMapType);

    [StructLayout(LayoutKind.Sequential)]
    private struct INPUT
    {
        public uint type;
        public InputUnion U;
    }

    [StructLayout(LayoutKind.Explicit)]
    private struct InputUnion
    {
        [FieldOffset(0)] public MOUSEINPUT mi;
        [FieldOffset(0)] public KEYBDINPUT ki;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct MOUSEINPUT
    {
        public int dx;
        public int dy;
        public uint mouseData;
        public uint dwFlags;
        public uint time;
        public IntPtr dwExtraInfo;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct KEYBDINPUT
    {
        public ushort wVk;
        public ushort wScan;
        public uint dwFlags;
        public uint time;
        public IntPtr dwExtraInfo;
    }
}
