using NexusRemote.Core;
using Xunit;

namespace NexusRemote.Tests;

public class CoreProtocolTests
{
    [Fact]
    public void BinaryCodec_MouseDelta_RoundTrips()
    {
        var bytes = BinaryFrameCodec.EncodeMouseDelta(-42, 127);
        Assert.True(BinaryFrameCodec.TryReadHeader(bytes, out var type, out _));
        Assert.Equal(BinaryFrameType.MouseDelta, type);
        Assert.True(BinaryFrameCodec.TryDecodeMouseDelta(bytes, out var frame));
        Assert.Equal(-42, frame.Dx);
        Assert.Equal(127, frame.Dy);
    }

    [Fact]
    public void BinaryCodec_KeyEvent_WithUnicode_RoundTrips()
    {
        var bytes = BinaryFrameCodec.EncodeKeyEvent(0x41, 0x01, 3, "é");
        Assert.True(BinaryFrameCodec.TryReadHeader(bytes, out var type, out var flags));
        Assert.Equal(BinaryFrameType.KeyEvent, type);
        Assert.True(BinaryFrameCodec.TryDecodeKeyEvent(bytes, flags, out var frame));
        Assert.Equal(0x41, frame.VkCode);
        Assert.Equal(0x01, frame.Modifiers);
        Assert.Equal(3, frame.Action);
        Assert.Equal("é", frame.TextRune);
    }

    [Fact]
    public void BinaryCodec_GamepadState_RoundTrips()
    {
        var state = new GamepadStateFrame(0b10101, -12000, 30000, 4000, -5000, 200, 128, 99);
        var bytes = BinaryFrameCodec.EncodeGamepadState(state);
        Assert.True(BinaryFrameCodec.TryReadHeader(bytes, out var type, out _));
        Assert.Equal(BinaryFrameType.GamepadState, type);
        Assert.True(BinaryFrameCodec.TryDecodeGamepadState(bytes, out var decoded));
        Assert.Equal(state, decoded);
    }

    [Theory]
    [InlineData("https://example.com/watch?v=123", true)]
    [InlineData("http://192.168.1.10:8080/video", true)]
    [InlineData("javascript:alert(1)", false)]
    [InlineData("file:///C:/Windows/System32/cmd.exe", false)]
    [InlineData("data:text/html,<script>alert(1)</script>", false)]
    [InlineData("vbscript:msgbox(1)", false)]
    [InlineData("", false)]
    public void SafeUrlValidator_EnforcesHttpAndHttpsOnly(string url, bool expectedValid)
    {
        var ok = SafeUrlValidator.TryValidateHttpUrl(url, out var uri, out _);
        Assert.Equal(expectedValid, ok);
        if (expectedValid) Assert.NotNull(uri);
    }
}
