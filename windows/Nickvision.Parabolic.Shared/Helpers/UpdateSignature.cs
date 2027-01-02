using Org.BouncyCastle.Crypto.Parameters;
using Org.BouncyCastle.Crypto.Signers;
using System;
using System.Text;
using System.Text.Json;

namespace Nickvision.Parabolic.Shared.Helpers;

/// <summary>
/// App updates are signed (Ed25519) with a key that is never stored on GitHub. The signature covers the release
/// tag (which holds the version), the file name and the file's SHA-256. tools/sign_windows_release.py makes it.
/// </summary>
public static class UpdateSignature
{
    /// <summary>The public half of the update key, as 64 hex characters. Empty until the owner has made the key.</summary>
    public const string PublicKeyHex = "";

    public const string FileName = "UniFetcher-update-signatures.json";
    public const int MaxFileBytes = 64 * 1024;

    public static bool IsRequired => PublicKeyHex.Length > 0;

    public static byte[] Message(string tag, string name, string sha256) =>
        Encoding.UTF8.GetBytes($"unifetcher-update-v1\n{tag}\n{name}\n{sha256.ToLowerInvariant()}");

    /// <summary>True only if <paramref name="signatures"/> signs exactly this tag, file name and hash.</summary>
    public static bool Verify(string signatures, string tag, string name, string sha256, string publicKeyHex)
    {
        try
        {
            if (publicKeyHex.Length != 64 || signatures.Length > MaxFileBytes)
            {
                return false;
            }
            using var json = JsonDocument.Parse(signatures);
            var signature = Convert.FromBase64String(json.RootElement.GetProperty("files").GetProperty(name).GetString()!);
            var message = Message(tag, name, sha256);
            var verifier = new Ed25519Signer();
            verifier.Init(false, new Ed25519PublicKeyParameters(Convert.FromHexString(publicKeyHex)));
            verifier.BlockUpdate(message, 0, message.Length);
            return verifier.VerifySignature(signature);
        }
        catch (Exception e) when (e is JsonException or FormatException or InvalidOperationException or System.Collections.Generic.KeyNotFoundException or ArgumentException)
        {
            return false;
        }
    }
}
