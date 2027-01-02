using Microsoft.Extensions.Logging;
using Nickvision.Desktop.Network;
using Nickvision.Parabolic.Shared.Helpers;
using System;
using System.Diagnostics;
using System.IO;
using System.Net.Http;
using System.Runtime.InteropServices;
using System.Security.Cryptography;
using System.Text.Json;
using System.Threading.Tasks;

namespace Nickvision.Parabolic.Shared.Services;

public interface ISignedUpdateService
{
    /// <summary>Downloads the installer of this version, verifies its signature and starts it.</summary>
    Task<bool> InstallAsync(string version, IProgress<DownloadProgress>? progress = null);
}

/// <summary>Replaces the library's updater once an update key is set: nothing unsigned is ever run.</summary>
public class SignedUpdateService : ISignedUpdateService
{
    private const string Releases = "https://github.com/Obamna1234/UniFetcher/releases/download/";

    private readonly ILogger<SignedUpdateService> _logger;
    private readonly HttpClient _httpClient;

    public SignedUpdateService(ILogger<SignedUpdateService> logger, IHttpClientFactory httpClientFactory)
    {
        _logger = logger;
        _httpClient = httpClientFactory.CreateClient();
        _httpClient.Timeout = TimeSpan.FromMinutes(30);
        _httpClient.DefaultRequestHeaders.UserAgent.ParseAdd("UniFetcher");
    }

    public async Task<bool> InstallAsync(string version, IProgress<DownloadProgress>? progress = null)
    {
        var tag = "v" + version;
        var arch = RuntimeInformation.OSArchitecture == Architecture.Arm64 ? "arm64" : "x64";
        var name = $"UniFetcher-{version}-Setup-{arch}.exe";
        var folder = Directory.CreateTempSubdirectory("unifetcher-update-").FullName;
        var part = Path.Combine(folder, name + ".part");
        try
        {
            var size = await PublishedSizeAsync(tag, name);
            using var signatureResponse = await _httpClient.GetAsync(Releases + tag + "/" + UpdateSignature.FileName, HttpCompletionOption.ResponseHeadersRead);
            signatureResponse.EnsureSuccessStatusCode();
            if (signatureResponse.Content.Headers.ContentLength is not (> 0 and <= UpdateSignature.MaxFileBytes))
            {
                throw new InvalidOperationException("The update's signature file has an unexpected size");
            }
            var signatures = await signatureResponse.Content.ReadAsStringAsync();
            using var response = await _httpClient.GetAsync(Releases + tag + "/" + name, HttpCompletionOption.ResponseHeadersRead);
            response.EnsureSuccessStatusCode();
            if (response.RequestMessage?.RequestUri?.Scheme != Uri.UriSchemeHttps)
            {
                throw new InvalidOperationException("The update wasn't served over https");
            }
            await using (var source = await response.Content.ReadAsStreamAsync())
            await using (var file = new FileStream(part, FileMode.Create, FileAccess.Write, FileShare.None))
            {
                await CopyExactlyAsync(source, file, size, progress);
            }
            string hash;
            await using (var file = File.OpenRead(part))
            {
                hash = Convert.ToHexStringLower(await SHA256.HashDataAsync(file));
            }
            if (!UpdateSignature.Verify(signatures, tag, name, hash, UpdateSignature.PublicKeyHex))
            {
                throw new InvalidOperationException("The update isn't signed with UniFetcher's update key");
            }
            var setup = Path.Combine(folder, name);
            File.Move(part, setup);
            Process.Start(new ProcessStartInfo(setup) { UseShellExecute = true });
            return true;
        }
        catch (Exception e)
        {
            _logger.LogError($"Update not installed: {e.Message}");
            try
            {
                Directory.Delete(folder, true);
            }
            catch (IOException)
            {
            }
            return false;
        }
    }

    /// <summary>Copies exactly <paramref name="size"/> bytes; a longer or shorter stream is refused.</summary>
    public static async Task CopyExactlyAsync(Stream source, Stream target, long size, IProgress<DownloadProgress>? progress = null)
    {
        var buffer = new byte[81920];
        long read = 0;
        long reported = 0;
        int n;
        while ((n = await source.ReadAsync(buffer)) > 0)
        {
            read += n;
            if (read > size)
            {
                throw new InvalidOperationException("The update is bigger than published");
            }
            await target.WriteAsync(buffer.AsMemory(0, n));
            if (read - reported > 512 * 1024 || read == size)
            {
                progress?.Report(new DownloadProgress(size, read, read == size));
                reported = read;
            }
        }
        if (read != size)
        {
            throw new InvalidOperationException("The update didn't finish downloading");
        }
    }

    private async Task<long> PublishedSizeAsync(string tag, string name)
    {
        var text = await _httpClient.GetStringAsync("https://api.github.com/repos/Obamna1234/UniFetcher/releases/tags/" + tag);
        using var json = JsonDocument.Parse(text);
        foreach (var asset in json.RootElement.GetProperty("assets").EnumerateArray())
        {
            if (asset.GetProperty("name").GetString() == name)
            {
                return asset.GetProperty("size").GetInt64();
            }
        }
        throw new InvalidOperationException($"{name} isn't on the {tag} release");
    }
}
