using Microsoft.Extensions.Hosting;
using Microsoft.Extensions.Logging;
using Microsoft.Win32;
using System;
using System.Collections.Generic;
using System.IO;
using System.IO.Pipes;
using System.Linq;
using System.Text;
using System.Text.Json;
using System.Threading;
using System.Threading.Tasks;

namespace Nickvision.Parabolic.Shared.Services;

public class LinksReceivedEventArgs : EventArgs
{
    public IReadOnlyList<Uri> Urls { get; }
    /// <summary>True when the links should go to Bulk Import.</summary>
    public bool IsBulk { get; }
    public string Title { get; }

    public LinksReceivedEventArgs(IReadOnlyList<Uri> urls, bool isBulk, string title)
    {
        Urls = urls;
        IsBulk = isBulk;
        Title = title;
    }
}

public interface IInboxService
{
    /// <summary>The link UniFetcher was started with. Raised on a background thread.</summary>
    event EventHandler<LinksReceivedEventArgs>? LinksReceived;

    /// <summary>UniFetcher was started again: show the existing window. Raised on a background thread.</summary>
    event EventHandler? ActivationRequested;
}

/// <summary>
/// Listens on a local pipe, which only the current Windows user can open, so that starting UniFetcher a second
/// time brings the open window forward (and opens the link it was started with).
/// </summary>
public class InboxService : BackgroundService, IInboxService
{
    // Registry entry name used by older versions, removed on start
    private const string HostName = "com.unifetcher.host";

    private readonly ILogger<InboxService> _logger;

    public event EventHandler<LinksReceivedEventArgs>? LinksReceived;
    public event EventHandler? ActivationRequested;

    public InboxService(ILogger<InboxService> logger)
    {
        _logger = logger;
    }

    public static string PipeName => "UniFetcher.Inbox." + Environment.UserName;

    protected override async Task ExecuteAsync(CancellationToken stoppingToken)
    {
        if (!OperatingSystem.IsWindows())
        {
            return;
        }
        // Tidy up what older versions registered with the browsers
        UnregisterNativeHost();
        while (!stoppingToken.IsCancellationRequested)
        {
            try
            {
                await using var server = new NamedPipeServerStream(PipeName, PipeDirection.InOut, NamedPipeServerStream.MaxAllowedServerInstances, PipeTransmissionMode.Byte, PipeOptions.Asynchronous | PipeOptions.CurrentUserOnly);
                await server.WaitForConnectionAsync(stoppingToken);
                var line = await ReadLineAsync(server, stoppingToken);
                var accepted = line is not null && Handle(line);
                await server.WriteAsync(new[] { (byte)(accepted ? '1' : '0') }, stoppingToken);
                await server.FlushAsync(stoppingToken);
            }
            catch (OperationCanceledException)
            {
                return;
            }
            catch (Exception e)
            {
                _logger.LogError($"Start-up pipe error: {e.Message}");
                await Task.Delay(500, stoppingToken);
            }
        }
    }

    private bool Handle(string line)
    {
        try
        {
            using var doc = JsonDocument.Parse(line);
            var root = doc.RootElement;
            var type = root.GetProperty("type").GetString();
            if (type == "activate")
            {
                // Someone started UniFetcher again: bring this window forward (and open a link it was started with)
                ActivationRequested?.Invoke(this, EventArgs.Empty);
                if (root.TryGetProperty("urls", out var startUrls) && startUrls.GetArrayLength() > 0 && Uri.TryCreate(startUrls[0].GetString(), UriKind.Absolute, out var startUrl))
                {
                    LinksReceived?.Invoke(this, new LinksReceivedEventArgs([startUrl], false, string.Empty));
                }
                return true;
            }
            return false;
        }
        catch (Exception e)
        {
            _logger.LogWarning($"Ignored a malformed start-up message: {e.Message}");
            return false;
        }
    }

    private static async Task<string?> ReadLineAsync(Stream stream, CancellationToken token)
    {
        var buffer = new MemoryStream();
        var one = new byte[1];
        while (buffer.Length < 64 * 1024 * 1024)
        {
            var n = await stream.ReadAsync(one, token);
            if (n == 0 || one[0] == (byte)'\n')
            {
                break;
            }
            buffer.WriteByte(one[0]);
        }
        return buffer.Length == 0 ? null : Encoding.UTF8.GetString(buffer.ToArray());
    }

    /// <summary>Removes only UniFetcher's own entries left by older versions.</summary>
    private void UnregisterNativeHost()
    {
        if (!OperatingSystem.IsWindows())
        {
            return;
        }
        foreach (var browser in new[] { @"Software\Mozilla\NativeMessagingHosts\", @"Software\Google\Chrome\NativeMessagingHosts\", @"Software\BraveSoftware\Brave-Browser\NativeMessagingHosts\", @"Software\Microsoft\Edge\NativeMessagingHosts\" })
        {
            try
            {
                Registry.CurrentUser.DeleteSubKey(browser + HostName, false);
            }
            catch (Exception e)
            {
                _logger.LogDebug($"Could not remove {browser}{HostName}: {e.Message}");
            }
        }
    }
}
