using System.Security.Cryptography;
using System.Text;

namespace Mero.Core.Crypto;

/// <summary>
/// Everything secret about Mero ID and library sync. Byte for byte what docs/sync-format.md says and what the
/// phone's SyncCrypto.kt does; the fixed vectors in the tests are the proof.
/// </summary>
public static class SyncCrypto
{
    public const string Alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789";
    public const int PinRounds = 310_000;

    public static string B64(ReadOnlySpan<byte> bytes) =>
        Convert.ToBase64String(bytes).TrimEnd('=').Replace('+', '-').Replace('/', '_');

    public static byte[] UnB64(string text)
    {
        var s = text.Replace('-', '+').Replace('_', '/');
        return Convert.FromBase64String(s.PadRight(s.Length + (4 - s.Length % 4) % 4, '='));
    }

    /// <summary>24 characters, ~140 bits, unbiased: bytes past the last whole multiple of 57 are drawn again.</summary>
    public static string NewRecoveryCode()
    {
        var limit = 256 - 256 % Alphabet.Length;
        var sb = new StringBuilder();
        while (sb.Length < 24)
        {
            var b = RandomNumberGenerator.GetBytes(1)[0];
            if (b < limit) sb.Append(Alphabet[b % Alphabet.Length]);
        }
        return sb.ToString();
    }

    public static string NewToken() => B64(RandomNumberGenerator.GetBytes(32));

    public static string TokenHash(string token) => Hex(SHA256.HashData(Encoding.UTF8.GetBytes(token)));

    /// <summary>A short random id for this device, used to name its own play history.</summary>
    public static string NewDeviceId() => B64(RandomNumberGenerator.GetBytes(9));

    public static string Hex(ReadOnlySpan<byte> bytes) => Convert.ToHexString(bytes).ToLowerInvariant();

    public static ItemKeys Keys(string recoveryCode) => new(recoveryCode);

    public sealed class ItemKeys
    {
        private readonly byte[] _enc;
        private readonly byte[] _slotKey;

        internal ItemKeys(string recoveryCode)
        {
            var ikm = Encoding.UTF8.GetBytes(recoveryCode);
            _enc = Hkdf(ikm, "mero-enc");
            _slotKey = Hkdf(ikm, "mero-slot");
            Proof = B64(Hkdf(ikm, "mero-proof"));
        }

        /// <summary>Proves this device knows the recovery code; the site keeps only its hash.</summary>
        public string Proof { get; }

        /// <summary>The opaque name the site files an item under: the same thing always gets the same slot.</summary>
        public string Slot(string kind, string key) =>
            B64(HMACSHA256.HashData(_slotKey, Encoding.UTF8.GetBytes(kind + "\n" + key)))[..22];

        public string Seal(string json) => B64(GcmSeal(_enc, Encoding.UTF8.GetBytes(json), null));

        public string Open(string blob) => Encoding.UTF8.GetString(GcmOpen(_enc, UnB64(blob), null));

        public string? OpenOrNull(string blob)
        {
            try { return Open(blob); } catch (Exception e) when (e is CryptographicException or FormatException or ArgumentException) { return null; }
        }
    }

    /// <summary>The PIN or password, stretched on the device into what the site checks and what locks the recovery code.</summary>
    public static PinKeysResult PinKeys(string pin, string username)
    {
        var salt = Encoding.UTF8.GetBytes("mero-id:" + username.Trim().ToLowerInvariant());
        var d = Rfc2898DeriveBytes.Pbkdf2(Encoding.UTF8.GetBytes(pin), salt, PinRounds, HashAlgorithmName.SHA256, 64);
        return new PinKeysResult(B64(d.AsSpan(0, 32)), d[32..64]);
    }

    public sealed class PinKeysResult
    {
        private readonly byte[] _wrap;
        internal PinKeysResult(string auth, byte[] wrap) { Auth = auth; _wrap = wrap; }
        public string Auth { get; }
        public string Wrap(string recoveryCode) => B64(GcmSeal(_wrap, Encoding.UTF8.GetBytes(recoveryCode), null));
        public string Unwrap(string wrapped) => Encoding.UTF8.GetString(GcmOpen(_wrap, UnB64(wrapped), null));
    }

    /// <summary>This computer's one-off key pair for "Log in with your phone".</summary>
    public sealed class LoginKeys
    {
        private readonly ECDiffieHellman _key;
        private readonly byte[] _pubRaw;

        private LoginKeys(ECDiffieHellman key)
        {
            _key = key;
            _pubRaw = EncodePoint(key);
            PublicKey = B64(_pubRaw);
        }

        public static LoginKeys Generate() => new(ECDiffieHellman.Create(ECCurve.NamedCurves.nistP256));

        public string PublicKey { get; }

        public string Open(string sealedCode)
        {
            var bytes = UnB64(sealedCode);
            using var eph = DecodePoint(bytes[..65]);
            var k = Hkdf(_key.DeriveRawSecretAgreement(eph.PublicKey), "mero-login");
            return Encoding.UTF8.GetString(GcmOpen(k, bytes[65..], _pubRaw));
        }
    }

    /// <summary>The recovery code sealed so that only the computer holding publicKey's private half can read it.</summary>
    public static string SealTo(string publicKey, string recoveryCode)
    {
        var pcRaw = UnB64(publicKey);
        using var pc = DecodePoint(pcRaw);
        using var eph = ECDiffieHellman.Create(ECCurve.NamedCurves.nistP256);
        var k = Hkdf(eph.DeriveRawSecretAgreement(pc.PublicKey), "mero-login");
        return B64([.. EncodePoint(eph), .. GcmSeal(k, Encoding.UTF8.GetBytes(recoveryCode), pcRaw)]);
    }

    /// <summary>Four digits both screens show when the code is typed instead of scanned, so a swapped key is noticed.</summary>
    public static string Check(string publicKey)
    {
        var h = SHA256.HashData(UnB64(publicKey));
        return (((h[0] << 8) | h[1]) % 10000).ToString("D4");
    }

    // --- primitives ---

    private static byte[] EncodePoint(ECDiffieHellman key)
    {
        var q = key.ExportParameters(false).Q;
        return [4, .. q.X!, .. q.Y!];
    }

    private static ECDiffieHellman DecodePoint(byte[] raw)
    {
        if (raw.Length != 65 || raw[0] != 4) throw new CryptographicException("not an uncompressed P-256 key");
        return ECDiffieHellman.Create(new ECParameters
        {
            Curve = ECCurve.NamedCurves.nistP256,
            Q = new ECPoint { X = raw[1..33], Y = raw[33..65] },
        });
    }

    /// <summary>HKDF-SHA256 with an all-zero salt and one 32-byte output block.</summary>
    private static byte[] Hkdf(byte[] ikm, string info)
    {
        byte[] block = [.. Encoding.UTF8.GetBytes(info), 1];
        return HMACSHA256.HashData(HMACSHA256.HashData(new byte[32], ikm), block);
    }

    /// <summary>nonce (12 bytes) followed by AES-256-GCM ciphertext and its 16-byte tag.</summary>
    private static byte[] GcmSeal(byte[] key, byte[] plain, byte[]? aad)
    {
        var nonce = RandomNumberGenerator.GetBytes(12);
        var ct = new byte[plain.Length];
        var tag = new byte[16];
        using var gcm = new AesGcm(key, 16);
        gcm.Encrypt(nonce, plain, ct, tag, aad);
        return [.. nonce, .. ct, .. tag];
    }

    private static byte[] GcmOpen(byte[] key, byte[] sealedBytes, byte[]? aad)
    {
        if (sealedBytes.Length < 28) throw new CryptographicException("too short");
        var plain = new byte[sealedBytes.Length - 28];
        using var gcm = new AesGcm(key, 16);
        gcm.Decrypt(sealedBytes[..12], sealedBytes[12..^16], sealedBytes[^16..], plain, aad);
        return plain;
    }
}
