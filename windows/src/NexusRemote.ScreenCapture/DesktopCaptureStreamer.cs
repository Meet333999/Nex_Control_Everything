using System.Drawing;
using System.Drawing.Drawing2D;
using System.Drawing.Imaging;
using System.IO;
using System.Runtime.InteropServices;
using NexusRemote.Core;

namespace NexusRemote.ScreenCapture;

public sealed record CaptureProfile(
    int TargetWidth,
    int TargetHeight,
    int TargetFps,
    long JpegQuality
)
{
    public static CaptureProfile FromPreset(StreamQualityPreset preset) => preset switch
    {
        StreamQualityPreset.Low => new CaptureProfile(854, 480, 15, 45L),
        StreamQualityPreset.Balanced => new CaptureProfile(1280, 720, 30, 56L),
        StreamQualityPreset.High => new CaptureProfile(1920, 1080, 30, 68L),
        _ => new CaptureProfile(1280, 720, 24, 54L)
    };
}

public sealed class DesktopCaptureStreamer : IAsyncDisposable
{
    private readonly ImageCodecInfo? _jpegCodec;
    private volatile CaptureProfile _profile = CaptureProfile.FromPreset(StreamQualityPreset.Balanced);
    private volatile bool _paused;
    private int _sequence;
    private int _sendInFlight;
    private CancellationTokenSource? _cts;
    private Task? _loopTask;

    public bool IsStreaming => _cts is not null && !_cts.IsCancellationRequested;
    public bool IsPaused => _paused;
    public CaptureProfile CurrentProfile => _profile;

    public DesktopCaptureStreamer()
    {
        _jpegCodec = ImageCodecInfo.GetImageEncoders()
            .FirstOrDefault(c => c.FormatID == ImageFormat.Jpeg.Guid);
    }

    public void SetPreset(StreamQualityPreset preset, int? customWidth = null, int? customHeight = null, int? customFps = null)
    {
        var baseProfile = CaptureProfile.FromPreset(preset);
        _profile = baseProfile with
        {
            TargetWidth = customWidth ?? baseProfile.TargetWidth,
            TargetHeight = customHeight ?? baseProfile.TargetHeight,
            TargetFps = Math.Clamp(customFps ?? baseProfile.TargetFps, 5, 60)
        };
    }

    public void Pause() => _paused = true;
    public void Resume() => _paused = false;

    public void Start(Func<byte[], Task> sendBinaryFrameAsync)
    {
        Stop();
        _paused = false;
        _cts = new CancellationTokenSource();
        var token = _cts.Token;
        _loopTask = Task.Run(() => CaptureLoopAsync(sendBinaryFrameAsync, token), token);
    }

    public void Stop()
    {
        if (_cts is null) return;
        _cts.Cancel();
        _cts.Dispose();
        _cts = null;
    }

    private async Task CaptureLoopAsync(Func<byte[], Task> sendBinaryFrameAsync, CancellationToken ct)
    {
        using var ms = new MemoryStream(128 * 1024);
        var bounds = System.Windows.Forms.Screen.PrimaryScreen?.Bounds ?? new Rectangle(0, 0, 1920, 1080);

        Bitmap? rawBmp = null;
        Bitmap? scaledBmp = null;
        int lastSrcW = 0, lastSrcH = 0, lastDstW = 0, lastDstH = 0;

        try
        {
            while (!ct.IsCancellationRequested)
            {
                var prof = _profile;
                int frameIntervalMs = Math.Max(16, 1000 / Math.Max(1, prof.TargetFps));
                var started = Environment.TickCount64;

                if (_paused || Volatile.Read(ref _sendInFlight) == 1)
                {
                    await Task.Delay(16, ct);
                    continue;
                }

                try
                {
                    bounds = System.Windows.Forms.Screen.PrimaryScreen?.Bounds ?? bounds;
                    int srcW = Math.Max(1, bounds.Width);
                    int srcH = Math.Max(1, bounds.Height);

                    var (dstW, dstH) = ComputeAspectFit(srcW, srcH, prof.TargetWidth, prof.TargetHeight);

                    if (rawBmp is null || lastSrcW != srcW || lastSrcH != srcH)
                    {
                        rawBmp?.Dispose();
                        rawBmp = new Bitmap(srcW, srcH, PixelFormat.Format24bppRgb);
                        lastSrcW = srcW;
                        lastSrcH = srcH;
                    }

                    if (scaledBmp is null || lastDstW != dstW || lastDstH != dstH)
                    {
                        scaledBmp?.Dispose();
                        scaledBmp = new Bitmap(dstW, dstH, PixelFormat.Format24bppRgb);
                        lastDstW = dstW;
                        lastDstH = dstH;
                    }

                    using (var g = Graphics.FromImage(rawBmp))
                    {
                        g.CopyFromScreen(bounds.Left, bounds.Top, 0, 0, new Size(srcW, srcH), CopyPixelOperation.SourceCopy);
                        DrawCursorOverlay(g, bounds.Left, bounds.Top);
                    }

                    using (var sg = Graphics.FromImage(scaledBmp))
                    {
                        sg.CompositingMode = CompositingMode.SourceCopy;
                        sg.InterpolationMode = InterpolationMode.Low;
                        sg.CompositingQuality = CompositingQuality.HighSpeed;
                        sg.DrawImage(rawBmp, 0, 0, dstW, dstH);
                    }

                    ms.SetLength(0);
                    if (_jpegCodec is not null)
                    {
                        using var ep = new EncoderParameters(1);
                        ep.Param[0] = new EncoderParameter(Encoder.Quality, prof.JpegQuality);
                        scaledBmp.Save(ms, _jpegCodec, ep);
                    }
                    else
                    {
                        scaledBmp.Save(ms, ImageFormat.Jpeg);
                    }

                    var seq = Interlocked.Increment(ref _sequence);
                    var packet = BinaryFrameCodec.EncodeVideoFrame(
                        BinaryFrameType.VideoFramePcToPhone,
                        0,
                        dstW,
                        dstH,
                        seq,
                        ms.GetBuffer().AsSpan(0, (int)ms.Length));

                    // Non-blocking send: drop future frames while this frame transmits so latency stays < 1 frame
                    if (Interlocked.CompareExchange(ref _sendInFlight, 1, 0) == 0)
                    {
                        _ = Task.Run(async () =>
                        {
                            try { await sendBinaryFrameAsync(packet); }
                            catch { }
                            finally { Volatile.Write(ref _sendInFlight, 0); }
                        }, ct);
                    }
                }
                catch (OperationCanceledException)
                {
                    break;
                }
                catch
                {
                    await Task.Delay(250, ct);
                }

                var elapsed = (int)(Environment.TickCount64 - started);
                // Adaptive backpressure: if encode+send took longer than budget, sleep a brief yield
                int delay = Math.Max(4, frameIntervalMs - elapsed);
                await Task.Delay(delay, ct);
            }
        }
        catch (OperationCanceledException)
        {
            // Expected on stop
        }
        finally
        {
            rawBmp?.Dispose();
            scaledBmp?.Dispose();
        }
    }

    private static (int W, int H) ComputeAspectFit(int srcW, int srcH, int maxW, int maxH)
    {
        double ratio = Math.Min((double)maxW / srcW, (double)maxH / srcH);
        if (ratio > 1.0) ratio = 1.0;
        int w = Math.Max(2, ((int)(srcW * ratio)) & ~1);
        int h = Math.Max(2, ((int)(srcH * ratio)) & ~1);
        return (w, h);
    }

    private static void DrawCursorOverlay(Graphics g, int offsetX, int offsetY)
    {
        try
        {
            var ci = new CURSORINFO { cbSize = Marshal.SizeOf<CURSORINFO>() };
            if (GetCursorInfo(ref ci) && (ci.flags & 0x00000001) != 0 && ci.hCursor != IntPtr.Zero)
            {
                using var cursor = new System.Windows.Forms.Cursor(ci.hCursor);
                var pt = new Point(ci.ptScreenPos.X - offsetX - cursor.HotSpot.X, ci.ptScreenPos.Y - offsetY - cursor.HotSpot.Y);
                cursor.Draw(g, new Rectangle(pt, cursor.Size));
            }
        }
        catch
        {
            // Ignore cursor draw errors across UAC/desktop switches
        }
    }

    [DllImport("user32.dll")]
    private static extern bool GetCursorInfo(ref CURSORINFO pci);

    [StructLayout(LayoutKind.Sequential)]
    private struct POINT { public int X; public int Y; }

    [StructLayout(LayoutKind.Sequential)]
    private struct CURSORINFO
    {
        public int cbSize;
        public int flags;
        public IntPtr hCursor;
        public POINT ptScreenPos;
    }

    public async ValueTask DisposeAsync()
    {
        Stop();
        if (_loopTask is not null)
        {
            try { await _loopTask; } catch { }
        }
    }
}
