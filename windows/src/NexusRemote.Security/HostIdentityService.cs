using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;
using System.Text;

namespace NexusRemote.Security;

public sealed class HostIdentityService
{
    private readonly string _secretsDir;
    private readonly ISecretProtector _protector;

    public string HostId { get; private set; } = string.Empty;
    public X509Certificate2 TlsCertificate { get; private set; } = null!;
    public string CertFingerprint { get; private set; } = string.Empty;

    public HostIdentityService(string baseDataDir, ISecretProtector protector)
    {
        _secretsDir = Path.Combine(baseDataDir, "secrets");
        _protector = protector;
        Directory.CreateDirectory(_secretsDir);
        LoadOrCreateIdentity();
    }

    private void LoadOrCreateIdentity()
    {
        var hostIdPath = Path.Combine(_secretsDir, "host_id.dat");
        if (File.Exists(hostIdPath))
        {
            var decrypted = _protector.Unprotect(File.ReadAllBytes(hostIdPath));
            HostId = Encoding.UTF8.GetString(decrypted);
        }
        else
        {
            HostId = Guid.NewGuid().ToString("D");
            var encrypted = _protector.Protect(Encoding.UTF8.GetBytes(HostId));
            File.WriteAllBytes(hostIdPath, encrypted);
        }

        var certPath = Path.Combine(_secretsDir, "tls_cert.pfx.dpapi");
        if (File.Exists(certPath))
        {
            try
            {
                var pfxBytes = _protector.Unprotect(File.ReadAllBytes(certPath));
                var cert = X509CertificateLoader.LoadPkcs12(
                    pfxBytes,
                    password: null,
                    X509KeyStorageFlags.Exportable | X509KeyStorageFlags.UserKeySet);

                if (cert.NotAfter > DateTimeOffset.UtcNow.AddDays(30))
                {
                    TlsCertificate = cert;
                    CertFingerprint = ComputeFingerprint(cert);
                    return;
                }
                cert.Dispose();
            }
            catch
            {
                // Regenerate certificate if corrupted or unrecoverable
            }
        }

        TlsCertificate = CreateSelfSignedTlsCertificate(HostId);
        CertFingerprint = ComputeFingerprint(TlsCertificate);
        var exported = TlsCertificate.Export(X509ContentType.Pfx);
        File.WriteAllBytes(certPath, _protector.Protect(exported));
    }

    public static string ComputeFingerprint(X509Certificate2 cert)
    {
        var hash = SHA256.HashData(cert.RawData);
        return $"sha256:{Convert.ToHexString(hash)}";
    }

    public static string[] GetLocalIPv4Addresses()
    {
        var ranked = new List<(int Score, string Ip)>();
        foreach (var nic in NetworkInterface.GetAllNetworkInterfaces())
        {
            if (nic.OperationalStatus != OperationalStatus.Up) continue;
            if (nic.NetworkInterfaceType is NetworkInterfaceType.Loopback or NetworkInterfaceType.Tunnel) continue;

            var desc = $"{nic.Name} {nic.Description}";
            if (desc.Contains("vEthernet", StringComparison.OrdinalIgnoreCase) ||
                desc.Contains("Hyper-V", StringComparison.OrdinalIgnoreCase) ||
                desc.Contains("WSL", StringComparison.OrdinalIgnoreCase) ||
                desc.Contains("VirtualBox", StringComparison.OrdinalIgnoreCase) ||
                desc.Contains("VMware", StringComparison.OrdinalIgnoreCase) ||
                desc.Contains("Docker", StringComparison.OrdinalIgnoreCase))
            {
                continue;
            }

            bool hasGateway = nic.GetIPProperties().GatewayAddresses.Any(g => g.Address.AddressFamily == AddressFamily.InterNetwork);
            int typeBonus = nic.NetworkInterfaceType switch
            {
                NetworkInterfaceType.Wireless80211 => 30,
                NetworkInterfaceType.Ethernet => 25,
                _ => 5
            };

            foreach (var addr in nic.GetIPProperties().UnicastAddresses)
            {
                if (addr.Address.AddressFamily != AddressFamily.InterNetwork || IPAddress.IsLoopback(addr.Address))
                    continue;

                var ipStr = addr.Address.ToString();
                if (ipStr.StartsWith("169.254.", StringComparison.Ordinal)) continue;

                int score = typeBonus + (hasGateway ? 40 : 0);
                if (ipStr.StartsWith("192.168.", StringComparison.Ordinal)) score += 20;
                else if (ipStr.StartsWith("10.", StringComparison.Ordinal)) score += 15;
                ranked.Add((score, ipStr));
            }
        }

        return ranked
            .OrderByDescending(x => x.Score)
            .Select(x => x.Ip)
            .Distinct()
            .ToArray();
    }

    private static X509Certificate2 CreateSelfSignedTlsCertificate(string hostId)
    {
        using var ecdsa = ECDsa.Create(ECCurve.NamedCurves.nistP256);
        var req = new CertificateRequest(
            $"CN=NexusRemote-{hostId}",
            ecdsa,
            HashAlgorithmName.SHA256);

        req.CertificateExtensions.Add(new X509BasicConstraintsExtension(false, false, 0, true));
        req.CertificateExtensions.Add(new X509KeyUsageExtension(X509KeyUsageFlags.DigitalSignature | X509KeyUsageFlags.KeyEncipherment, true));
        req.CertificateExtensions.Add(new X509EnhancedKeyUsageExtension(
            [new Oid("1.3.6.1.5.5.7.3.1")], // Server Authentication
            false));

        var sanBuilder = new SubjectAlternativeNameBuilder();
        sanBuilder.AddDnsName("localhost");
        sanBuilder.AddDnsName(Environment.MachineName);
        sanBuilder.AddIpAddress(IPAddress.Loopback);
        foreach (var ipStr in GetLocalIPv4Addresses())
        {
            if (IPAddress.TryParse(ipStr, out var ip))
                sanBuilder.AddIpAddress(ip);
        }
        req.CertificateExtensions.Add(sanBuilder.Build());

        var now = DateTimeOffset.UtcNow;
        using var transientCert = req.CreateSelfSigned(now.AddMinutes(-5), now.AddYears(3));
        return X509CertificateLoader.LoadPkcs12(
            transientCert.Export(X509ContentType.Pfx),
            password: null,
            X509KeyStorageFlags.Exportable | X509KeyStorageFlags.UserKeySet);
    }
}
