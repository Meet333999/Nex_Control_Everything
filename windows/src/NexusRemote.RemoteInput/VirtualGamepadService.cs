using Nefarius.ViGEm.Client;
using Nefarius.ViGEm.Client.Targets;
using Nefarius.ViGEm.Client.Targets.Xbox360;
using NexusRemote.Core;

namespace NexusRemote.RemoteInput;

public sealed class VirtualGamepadService : IDisposable
{
    private ViGEmClient? _client;
    private IXbox360Controller? _controller;
    private uint _lastSeq;
    private readonly object _gate = new();

    public bool IsDriverAvailable { get; private set; }
    public string StatusMessage { get; private set; } = "Not initialized";

    public bool TryInitialize()
    {
        lock (_gate)
        {
            if (IsDriverAvailable && _controller is not null) return true;
            try
            {
                _client = new ViGEmClient();
                _controller = _client.CreateXbox360Controller();
                _controller.AutoSubmitReport = false;
                _controller.Connect();
                IsDriverAvailable = true;
                StatusMessage = "ViGEmBus Xbox 360 Virtual Controller ready";
                return true;
            }
            catch (Exception ex)
            {
                IsDriverAvailable = false;
                StatusMessage = $"ViGEmBus driver not detected ({ex.Message}). Install ViGEmBus for Xbox 360 gamepad emulation.";
                _controller = null;
                _client?.Dispose();
                _client = null;
                return false;
            }
        }
    }

    public void ApplyState(GamepadStateFrame state)
    {
        lock (_gate)
        {
            if (!IsDriverAvailable || _controller is null) return;
            if (state.Sequence != 0 && state.Sequence < _lastSeq) return;
            _lastSeq = state.Sequence;

            ushort m = state.ButtonsMask;
            _controller.SetButtonState(Xbox360Button.A, (m & (1 << 0)) != 0);
            _controller.SetButtonState(Xbox360Button.B, (m & (1 << 1)) != 0);
            _controller.SetButtonState(Xbox360Button.X, (m & (1 << 2)) != 0);
            _controller.SetButtonState(Xbox360Button.Y, (m & (1 << 3)) != 0);
            _controller.SetButtonState(Xbox360Button.LeftShoulder, (m & (1 << 4)) != 0);
            _controller.SetButtonState(Xbox360Button.RightShoulder, (m & (1 << 5)) != 0);
            _controller.SetButtonState(Xbox360Button.Start, (m & (1 << 6)) != 0);
            _controller.SetButtonState(Xbox360Button.Back, (m & (1 << 7)) != 0);
            _controller.SetButtonState(Xbox360Button.Up, (m & (1 << 8)) != 0);
            _controller.SetButtonState(Xbox360Button.Down, (m & (1 << 9)) != 0);
            _controller.SetButtonState(Xbox360Button.Left, (m & (1 << 10)) != 0);
            _controller.SetButtonState(Xbox360Button.Right, (m & (1 << 11)) != 0);
            _controller.SetButtonState(Xbox360Button.LeftThumb, (m & (1 << 12)) != 0);
            _controller.SetButtonState(Xbox360Button.RightThumb, (m & (1 << 13)) != 0);
            _controller.SetButtonState(Xbox360Button.Guide, (m & (1 << 14)) != 0);

            _controller.SetAxisValue(Xbox360Axis.LeftThumbX, state.LeftX);
            _controller.SetAxisValue(Xbox360Axis.LeftThumbY, state.LeftY);
            _controller.SetAxisValue(Xbox360Axis.RightThumbX, state.RightX);
            _controller.SetAxisValue(Xbox360Axis.RightThumbY, state.RightY);
            _controller.SetSliderValue(Xbox360Slider.LeftTrigger, state.LeftTrigger);
            _controller.SetSliderValue(Xbox360Slider.RightTrigger, state.RightTrigger);

            _controller.SubmitReport();
        }
    }

    public void ResetNeutral()
    {
        ApplyState(new GamepadStateFrame(0, 0, 0, 0, 0, 0, 0, 0));
    }

    public void Dispose()
    {
        lock (_gate)
        {
            try { _controller?.Disconnect(); } catch { }
            _controller = null;
            _client?.Dispose();
            _client = null;
            IsDriverAvailable = false;
        }
    }
}
