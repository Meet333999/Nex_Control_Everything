using System.Security.Cryptography;

namespace NexusRemote.Security;

public static class SignatureVerifier
{
    public static bool VerifyDeviceNonceSignature(string publicKeySpkiB64, byte[] nonce, string signatureB64)
    {
        try
        {
            var spkiBytes = Convert.FromBase64String(publicKeySpkiB64);
            var sigBytes = Convert.FromBase64String(signatureB64);

            using var ecdsa = ECDsa.Create();
            ecdsa.ImportSubjectPublicKeyInfo(spkiBytes, out _);

            // Android Keystore SHA256withECDSA emits RFC3279 DER-encoded signatures
            return ecdsa.VerifyData(nonce, sigBytes, HashAlgorithmName.SHA256, DSASignatureFormat.Rfc3279DerSequence);
        }
        catch
        {
            return false;
        }
    }

    public static byte[] GenerateNonce(int length = 32) => RandomNumberGenerator.GetBytes(length);
}
