namespace NexusRemote.Core;

public static class ProtocolConstants
{
    public const int ProtocolVersion = 1;
    public const string DiscoveryMulticastAddress = "239.255.77.77";
    public const int DiscoveryPort = 48777;
    public const int ControlAndFilePort = 48778;
    public const int UdpFastPathPort = 48779;
    public const int PairingTtlSeconds = 120;
    public const int DefaultChunkSizeBytes = 128 * 1024;
    public const string TempPartExtension = ".nexuspart";
}
