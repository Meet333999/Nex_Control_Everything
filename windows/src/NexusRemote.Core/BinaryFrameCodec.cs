using System.Buffers.Binary;
using System.Text;

namespace NexusRemote.Core;

public enum BinaryFrameType : byte
{
    MouseDelta = 0x01,
    MouseButton = 0x02,
    MouseScroll = 0x03,
    MouseAbsTouch = 0x04,
    KeyEvent = 0x05,
    GamepadState = 0x06,
    VideoFramePcToPhone = 0x10,
    VideoFramePhoneToPc = 0x11
}

public readonly record struct MouseDeltaFrame(short Dx, short Dy);
public readonly record struct MouseButtonFrame(byte Button, byte Action);
public readonly record struct MouseScrollFrame(short DeltaX, short DeltaY);
public readonly record struct MouseAbsTouchFrame(ushort NormX, ushort NormY, byte Action);
public readonly record struct KeyEventFrame(ushort VkCode, ushort Modifiers, byte Action, string? TextRune);
public readonly record struct GamepadStateFrame(
    ushort ButtonsMask,
    short LeftX,
    short LeftY,
    short RightX,
    short RightY,
    byte LeftTrigger,
    byte RightTrigger,
    uint Sequence);

public readonly record struct VideoFramePacket(
    BinaryFrameType Direction,
    ushort Flags,
    int Width,
    int Height,
    int Sequence,
    ReadOnlyMemory<byte> Payload);

public static class BinaryFrameCodec
{
    public const int HeaderSize = 4;

    public static bool TryReadHeader(ReadOnlySpan<byte> data, out BinaryFrameType type, out ushort flags)
    {
        type = default;
        flags = 0;
        if (data.Length < HeaderSize || data[0] != ProtocolConstants.ProtocolVersion)
            return false;

        type = (BinaryFrameType)data[1];
        flags = BinaryPrimitives.ReadUInt16LittleEndian(data.Slice(2, 2));
        return true;
    }

    public static byte[] EncodeMouseDelta(short dx, short dy)
    {
        var buf = new byte[8];
        WriteHeader(buf, BinaryFrameType.MouseDelta, 0);
        BinaryPrimitives.WriteInt16LittleEndian(buf.AsSpan(4, 2), dx);
        BinaryPrimitives.WriteInt16LittleEndian(buf.AsSpan(6, 2), dy);
        return buf;
    }

    public static bool TryDecodeMouseDelta(ReadOnlySpan<byte> data, out MouseDeltaFrame frame)
    {
        frame = default;
        if (data.Length < 8) return false;
        frame = new MouseDeltaFrame(
            BinaryPrimitives.ReadInt16LittleEndian(data.Slice(4, 2)),
            BinaryPrimitives.ReadInt16LittleEndian(data.Slice(6, 2)));
        return true;
    }

    public static byte[] EncodeMouseButton(byte button, byte action)
    {
        var buf = new byte[6];
        WriteHeader(buf, BinaryFrameType.MouseButton, 0);
        buf[4] = button;
        buf[5] = action;
        return buf;
    }

    public static bool TryDecodeMouseButton(ReadOnlySpan<byte> data, out MouseButtonFrame frame)
    {
        frame = default;
        if (data.Length < 6) return false;
        frame = new MouseButtonFrame(data[4], data[5]);
        return true;
    }

    public static byte[] EncodeMouseScroll(short dx, short dy)
    {
        var buf = new byte[8];
        WriteHeader(buf, BinaryFrameType.MouseScroll, 0);
        BinaryPrimitives.WriteInt16LittleEndian(buf.AsSpan(4, 2), dx);
        BinaryPrimitives.WriteInt16LittleEndian(buf.AsSpan(6, 2), dy);
        return buf;
    }

    public static bool TryDecodeMouseScroll(ReadOnlySpan<byte> data, out MouseScrollFrame frame)
    {
        frame = default;
        if (data.Length < 8) return false;
        frame = new MouseScrollFrame(
            BinaryPrimitives.ReadInt16LittleEndian(data.Slice(4, 2)),
            BinaryPrimitives.ReadInt16LittleEndian(data.Slice(6, 2)));
        return true;
    }

    public static byte[] EncodeMouseAbsTouch(ushort normX, ushort normY, byte action)
    {
        var buf = new byte[9];
        WriteHeader(buf, BinaryFrameType.MouseAbsTouch, 0);
        BinaryPrimitives.WriteUInt16LittleEndian(buf.AsSpan(4, 2), normX);
        BinaryPrimitives.WriteUInt16LittleEndian(buf.AsSpan(6, 2), normY);
        buf[8] = action;
        return buf;
    }

    public static bool TryDecodeMouseAbsTouch(ReadOnlySpan<byte> data, out MouseAbsTouchFrame frame)
    {
        frame = default;
        if (data.Length < 9) return false;
        frame = new MouseAbsTouchFrame(
            BinaryPrimitives.ReadUInt16LittleEndian(data.Slice(4, 2)),
            BinaryPrimitives.ReadUInt16LittleEndian(data.Slice(6, 2)),
            data[8]);
        return true;
    }

    public static byte[] EncodeKeyEvent(ushort vkCode, ushort modifiers, byte action, string? textRune = null)
    {
        var runeBytes = string.IsNullOrEmpty(textRune) ? [] : Encoding.UTF8.GetBytes(textRune);
        var buf = new byte[10 + runeBytes.Length];
        WriteHeader(buf, BinaryFrameType.KeyEvent, runeBytes.Length > 0 ? (ushort)0x01 : (ushort)0x00);
        BinaryPrimitives.WriteUInt16LittleEndian(buf.AsSpan(4, 2), vkCode);
        BinaryPrimitives.WriteUInt16LittleEndian(buf.AsSpan(6, 2), modifiers);
        buf[8] = action;
        buf[9] = 0;
        if (runeBytes.Length > 0)
            runeBytes.CopyTo(buf.AsSpan(10));
        return buf;
    }

    public static bool TryDecodeKeyEvent(ReadOnlySpan<byte> data, ushort flags, out KeyEventFrame frame)
    {
        frame = default;
        if (data.Length < 10) return false;
        var vk = BinaryPrimitives.ReadUInt16LittleEndian(data.Slice(4, 2));
        var mods = BinaryPrimitives.ReadUInt16LittleEndian(data.Slice(6, 2));
        var action = data[8];
        string? rune = null;
        if ((flags & 0x01) != 0 && data.Length > 10)
            rune = Encoding.UTF8.GetString(data[10..]);
        frame = new KeyEventFrame(vk, mods, action, rune);
        return true;
    }

    public static byte[] EncodeGamepadState(GamepadStateFrame state)
    {
        var buf = new byte[20];
        WriteHeader(buf, BinaryFrameType.GamepadState, 0);
        BinaryPrimitives.WriteUInt16LittleEndian(buf.AsSpan(4, 2), state.ButtonsMask);
        BinaryPrimitives.WriteInt16LittleEndian(buf.AsSpan(6, 2), state.LeftX);
        BinaryPrimitives.WriteInt16LittleEndian(buf.AsSpan(8, 2), state.LeftY);
        BinaryPrimitives.WriteInt16LittleEndian(buf.AsSpan(10, 2), state.RightX);
        BinaryPrimitives.WriteInt16LittleEndian(buf.AsSpan(12, 2), state.RightY);
        buf[14] = state.LeftTrigger;
        buf[15] = state.RightTrigger;
        BinaryPrimitives.WriteUInt32LittleEndian(buf.AsSpan(16, 4), state.Sequence);
        return buf;
    }

    public static bool TryDecodeGamepadState(ReadOnlySpan<byte> data, out GamepadStateFrame frame)
    {
        frame = default;
        if (data.Length < 20) return false;
        frame = new GamepadStateFrame(
            BinaryPrimitives.ReadUInt16LittleEndian(data.Slice(4, 2)),
            BinaryPrimitives.ReadInt16LittleEndian(data.Slice(6, 2)),
            BinaryPrimitives.ReadInt16LittleEndian(data.Slice(8, 2)),
            BinaryPrimitives.ReadInt16LittleEndian(data.Slice(10, 2)),
            BinaryPrimitives.ReadInt16LittleEndian(data.Slice(12, 2)),
            data[14],
            data[15],
            BinaryPrimitives.ReadUInt32LittleEndian(data.Slice(16, 4)));
        return true;
    }

    public static byte[] EncodeVideoFrame(BinaryFrameType direction, ushort flags, int width, int height, int seq, ReadOnlySpan<byte> payload)
    {
        var buf = new byte[16 + payload.Length];
        WriteHeader(buf, direction, flags);
        BinaryPrimitives.WriteInt32LittleEndian(buf.AsSpan(4, 4), width);
        BinaryPrimitives.WriteInt32LittleEndian(buf.AsSpan(8, 4), height);
        BinaryPrimitives.WriteInt32LittleEndian(buf.AsSpan(12, 4), seq);
        payload.CopyTo(buf.AsSpan(16));
        return buf;
    }

    public static bool TryDecodeVideoFrame(ReadOnlyMemory<byte> data, BinaryFrameType direction, ushort flags, out VideoFramePacket packet)
    {
        packet = default;
        var span = data.Span;
        if (span.Length < 16) return false;
        packet = new VideoFramePacket(
            direction,
            flags,
            BinaryPrimitives.ReadInt32LittleEndian(span.Slice(4, 4)),
            BinaryPrimitives.ReadInt32LittleEndian(span.Slice(8, 4)),
            BinaryPrimitives.ReadInt32LittleEndian(span.Slice(12, 4)),
            data[16..]);
        return true;
    }

    private static void WriteHeader(Span<byte> buf, BinaryFrameType type, ushort flags)
    {
        buf[0] = ProtocolConstants.ProtocolVersion;
        buf[1] = (byte)type;
        BinaryPrimitives.WriteUInt16LittleEndian(buf.Slice(2, 2), flags);
    }
}
