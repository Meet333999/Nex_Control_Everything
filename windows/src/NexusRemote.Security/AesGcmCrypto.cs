using System.Security.Cryptography;

namespace NexusRemote.Security;

public static class AesGcmCrypto
{
    public const int NonceSize = 12;
    public const int TagSize = 16;

    public static byte[] Encrypt(ReadOnlySpan<byte> key32, ReadOnlySpan<byte> plaintext, ReadOnlySpan<byte> associatedData = default)
    {
        if (key32.Length != 32) throw new ArgumentException("Key must be 32 bytes.", nameof(key32));

        var output = new byte[NonceSize + TagSize + plaintext.Length];
        var nonce = output.AsSpan(0, NonceSize);
        var tag = output.AsSpan(NonceSize, TagSize);
        var cipher = output.AsSpan(NonceSize + TagSize);

        RandomNumberGenerator.Fill(nonce);
        using var aes = new AesGcm(key32, TagSize);
        aes.Encrypt(nonce, plaintext, cipher, tag, associatedData);
        return output;
    }

    public static byte[] Decrypt(ReadOnlySpan<byte> key32, ReadOnlySpan<byte> sealedData, ReadOnlySpan<byte> associatedData = default)
    {
        if (key32.Length != 32) throw new ArgumentException("Key must be 32 bytes.", nameof(key32));
        if (sealedData.Length < NonceSize + TagSize) throw new CryptographicException("Invalid sealed payload.");

        var nonce = sealedData.Slice(0, NonceSize);
        var tag = sealedData.Slice(NonceSize, TagSize);
        var cipher = sealedData.Slice(NonceSize + TagSize);
        var plaintext = new byte[cipher.Length];

        using var aes = new AesGcm(key32, TagSize);
        aes.Decrypt(nonce, cipher, tag, plaintext, associatedData);
        return plaintext;
    }
}
