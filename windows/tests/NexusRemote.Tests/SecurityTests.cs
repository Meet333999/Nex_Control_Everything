using System.Security.Cryptography;
using System.Text;
using NexusRemote.Core;
using NexusRemote.Security;
using Xunit;

namespace NexusRemote.Tests;

public class SecurityTests
{
    [Fact]
    public void DpapiProtector_RoundTripsSecret()
    {
        var protector = new DpapiSecretProtector();
        var secret = Encoding.UTF8.GetBytes("nexus-super-secret-key-material");
        var protectedBytes = protector.Protect(secret);
        Assert.NotEqual(secret, protectedBytes);
        var unprotected = protector.Unprotect(protectedBytes);
        Assert.Equal(secret, unprotected);
    }

    [Fact]
    public void SignatureVerifier_VerifiesRfc3279EcdsaSignature()
    {
        using var ecdsa = ECDsa.Create(ECCurve.NamedCurves.nistP256);
        var spkiB64 = Convert.ToBase64String(ecdsa.ExportSubjectPublicKeyInfo());
        var nonce = SignatureVerifier.GenerateNonce();
        var sig = ecdsa.SignData(nonce, HashAlgorithmName.SHA256, DSASignatureFormat.Rfc3279DerSequence);
        var sigB64 = Convert.ToBase64String(sig);

        Assert.True(SignatureVerifier.VerifyDeviceNonceSignature(spkiB64, nonce, sigB64));
        nonce[0] ^= 0xFF;
        Assert.False(SignatureVerifier.VerifyDeviceNonceSignature(spkiB64, nonce, sigB64));
    }

    [Fact]
    public void PairingManager_TokenIsSingleUseAndExpires()
    {
        var pm = new PairingManager();
        var code = pm.CreatePairingCode(ttlSeconds: 60);
        Assert.True(pm.TryConsumeToken(code.Token));
        Assert.False(pm.TryConsumeToken(code.Token)); // single-use

        var expired = pm.CreatePairingCode(ttlSeconds: -1);
        Assert.False(pm.TryConsumeToken(expired.Token));
    }

    [Fact]
    public void AesGcmCrypto_DetectsTampering()
    {
        var key = RandomNumberGenerator.GetBytes(32);
        var plain = "Sensitive remote payload"u8.ToArray();
        var sealedData = AesGcmCrypto.Encrypt(key, plain);
        Assert.Equal(plain, AesGcmCrypto.Decrypt(key, sealedData));

        sealedData[^1] ^= 0x01;
        Assert.ThrowsAny<CryptographicException>(() => AesGcmCrypto.Decrypt(key, sealedData));
    }

    [Fact]
    public void SessionTokenManager_RevokesDeviceTokens()
    {
        var stm = new SessionTokenManager();
        var entry = stm.IssueToken("dev-1", "Pixel 7");
        Assert.True(stm.ValidateToken(entry.Token, "dev-1", out _));
        Assert.False(stm.ValidateToken(entry.Token, "dev-2", out _));

        stm.RevokeDeviceTokens("dev-1");
        Assert.False(stm.ValidateToken(entry.Token, "dev-1", out _));
    }
}
