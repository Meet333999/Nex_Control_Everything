using SIPSorcery.Net;
using NexusRemote.Core;

namespace NexusRemote.ScreenCapture;

/// <summary>
/// Manages WebRTC peer signaling (SDP Offer/Answer + ICE candidates) using SIPSorcery.
/// </summary>
public sealed class WebRtcSignalingSession : IDisposable
{
    private RTCPeerConnection? _peerConnection;

    public event Action<RtcSignalPayload>? LocalSignalGenerated;
    public event Action<string>? StateChanged;

    public async Task<RtcSignalPayload> HandleOfferAsync(RtcSignalPayload offer, string streamId, string direction, string[]? stunUrls = null)
    {
        Dispose();

        var iceServers = (stunUrls is { Length: > 0 } ? stunUrls : ["stun:stun.l.google.com:19302"])
            .Select(u => new RTCIceServer { urls = u })
            .ToList();

        var config = new RTCConfiguration { iceServers = iceServers };
        _peerConnection = new RTCPeerConnection(config);

        _peerConnection.onicecandidate += candidate =>
        {
            if (candidate is null) return;
            LocalSignalGenerated?.Invoke(new RtcSignalPayload(
                streamId,
                direction,
                Candidate: candidate.candidate,
                SdpMid: candidate.sdpMid,
                SdpMLineIndex: candidate.sdpMLineIndex));
        };

        _peerConnection.onconnectionstatechange += state =>
        {
            StateChanged?.Invoke(state.ToString());
        };

        if (!string.IsNullOrWhiteSpace(offer.Sdp))
        {
            var setOfferResult = _peerConnection.setRemoteDescription(new RTCSessionDescriptionInit
            {
                type = RTCSdpType.offer,
                sdp = offer.Sdp
            });

            if (setOfferResult != SetDescriptionResultEnum.OK)
            {
                throw new InvalidOperationException($"Failed to apply WebRTC offer: {setOfferResult}");
            }
        }

        var answer = _peerConnection.createAnswer();
        await _peerConnection.setLocalDescription(answer);

        return new RtcSignalPayload(streamId, direction, Sdp: answer.sdp);
    }

    public void AddIceCandidate(RtcSignalPayload signal)
    {
        if (_peerConnection is null || string.IsNullOrWhiteSpace(signal.Candidate)) return;
        _peerConnection.addIceCandidate(new RTCIceCandidateInit
        {
            candidate = signal.Candidate,
            sdpMid = signal.SdpMid,
            sdpMLineIndex = (ushort)(signal.SdpMLineIndex ?? 0)
        });
    }

    public void Dispose()
    {
        try { _peerConnection?.close(); } catch { }
        _peerConnection?.Dispose();
        _peerConnection = null;
    }
}
