using Microsoft.Extensions.Logging;
using Nickvision.Desktop.Application;
using Nickvision.Parabolic.Shared.Helpers;
using System;
using System.Diagnostics;
using System.IO;
using System.Linq;
using System.Net.NetworkInformation;
using System.Text.Json;
using System.Threading;
using System.Threading.Tasks;

namespace Nickvision.Parabolic.Shared.Services;

public enum VpnState
{
    /// <summary>Not checked yet.</summary>
    Unknown,
    Connected,
    Off
}

public class VpnTestResult
{
    public bool Ok { get; init; }
    /// <summary>The address and country the "what is my IP" service saw from yt-dlp.</summary>
    public string SeenIp { get; init; } = string.Empty;
    public string SeenCountry { get; init; } = string.Empty;
    /// <summary>PIA's VPN address from piactl, if PIA is installed.</summary>
    public string PiaIp { get; init; } = string.Empty;
    /// <summary>True if downloads go through the VPN, false if not, null if it couldn't be told.</summary>
    public bool? ThroughVpn { get; init; }
    public string Error { get; init; } = string.Empty;
}

public interface IVpnService
{
    event EventHandler? Changed;

    VpnState State { get; }

    /// <summary>"PIA" when PIA's piactl answered, otherwise "network" (the system's own network information).</summary>
    string Source { get; }

    /// <summary>Downloads wait while this is true ("Pause downloads when the VPN isn't connected" is on and the VPN is off).</summary>
    bool ShouldPauseDownloads { get; }

    Task RefreshAsync(CancellationToken cancellationToken = default);

    /// <summary>Settings → Test VPN. Only runs when you press the button.</summary>
    Task<VpnTestResult> TestAsync(CancellationToken cancellationToken = default);
}

/// <summary>
/// VPN indicator and "pause without VPN" (spec v5 section F).
/// Uses PIA's own command-line tool piactl, which runs on this computer and contacts nothing on the internet.
/// Without PIA, the computer's own network information shows whether any VPN adapter is up.
/// </summary>
public class VpnService : IVpnService, IDisposable
{
    /// <summary>Only contacted when you press Test VPN. Mullvad's checker: no account, no tracking.</summary>
    public const string TestAddress = "https://am.i.mullvad.net/json";
    private static readonly TimeSpan Interval = TimeSpan.FromSeconds(10);

    private readonly ILogger<VpnService> _logger;
    private readonly IConfigurationService _configurationService;
    // Looked up only when Test VPN is pressed: asking for it up front would create a loop (yt-dlp → queue guard → VPN)
    private readonly IServiceProvider _services;
    private readonly Timer _timer;
    private int _busy;

    public event EventHandler? Changed;

    public VpnState State { get; private set; }

    public string Source { get; private set; }

    public bool ShouldPauseDownloads => _configurationService.Get("PauseWithoutVpn", false) && State == VpnState.Off;

    public VpnService(ILogger<VpnService> logger, IConfigurationService configurationService, IServiceProvider services)
    {
        _logger = logger;
        _configurationService = configurationService;
        _services = services;
        // Known straight away when no VPN adapter is up, so nothing starts before the first full check
        State = AnyVpnAdapterUp() ? VpnState.Unknown : VpnState.Off;
        Source = string.Empty;
        // A plain timer (not a hosted service), so checking never holds up closing UniFetcher
        _timer = new Timer(_ => _ = TickAsync(), null, TimeSpan.FromSeconds(2), Interval);
        // React as soon as Windows reports a network change, not only on the timer
        NetworkChange.NetworkAddressChanged += OnNetworkChanged;
        NetworkChange.NetworkAvailabilityChanged += OnNetworkAvailabilityChanged;
    }

    public void Dispose()
    {
        NetworkChange.NetworkAddressChanged -= OnNetworkChanged;
        NetworkChange.NetworkAvailabilityChanged -= OnNetworkAvailabilityChanged;
        _timer.Dispose();
        GC.SuppressFinalize(this);
    }

    private void OnNetworkChanged(object? sender, EventArgs e) => _ = TickAsync();

    private void OnNetworkAvailabilityChanged(object? sender, NetworkAvailabilityEventArgs e) => _ = TickAsync();

    private async Task TickAsync()
    {
        if (Interlocked.Exchange(ref _busy, 1) == 1)
        {
            return;
        }
        try
        {
            await RefreshAsync();
        }
        catch (Exception e)
        {
            _logger.LogWarning($"VPN check failed: {e.Message}");
        }
        finally
        {
            Interlocked.Exchange(ref _busy, 0);
        }
    }

    public async Task RefreshAsync(CancellationToken cancellationToken = default)
    {
        var (state, source) = await DetectAsync(cancellationToken);
        if (state != State || source != Source)
        {
            _logger.LogInformation($"VPN: {state} (from {source}).");
            State = state;
            Source = source;
            Changed?.Invoke(this, EventArgs.Empty);
        }
    }

    private async Task<(VpnState, string)> DetectAsync(CancellationToken cancellationToken)
    {
        var piactl = PiactlPath();
        if (piactl is not null)
        {
            var answer = (await RunAsync(piactl, ["get", "connectionstate"], TimeSpan.FromSeconds(5), cancellationToken)).Trim();
            if (!string.IsNullOrEmpty(answer))
            {
                return (ParsePiaState(answer), "PIA");
            }
        }
        return (AnyVpnAdapterUp() ? VpnState.Connected : VpnState.Off, "network");
    }

    /// <summary>piactl answers e.g. "Connected", "Disconnected", "Connecting", "Reconnecting".</summary>
    public static VpnState ParsePiaState(string answer) => answer.Trim().Equals("Connected", StringComparison.OrdinalIgnoreCase) ? VpnState.Connected : VpnState.Off;

    /// <summary>A network adapter that is up and looks like a VPN tunnel (WireGuard, OpenVPN, PIA's wgpia0, ...).</summary>
    public static bool AnyVpnAdapterUp()
    {
        try
        {
            return NetworkInterface.GetAllNetworkInterfaces().Any(n => n.OperationalStatus == OperationalStatus.Up && IsVpnAdapter(n.NetworkInterfaceType, n.Name, n.Description));
        }
        catch
        {
            return false;
        }
    }

    public static bool IsVpnAdapter(NetworkInterfaceType type, string name, string description)
    {
        if (type is NetworkInterfaceType.Loopback)
        {
            return false;
        }
        var text = (name + " " + description).ToLowerInvariant();
        // Not VPNs, even though some are tunnels
        string[] notVpn = ["teredo", "isatap", "6to4", "loopback", "hyper-v", "vethernet", "virtualbox", "vmware", "bluetooth", "wsl", "docker"];
        if (notVpn.Any(text.Contains))
        {
            return false;
        }
        string[] words = ["vpn", "wireguard", "wintun", "wgpia", "tap-windows", "tap-pia", "openvpn", "tun0", "utun", "private internet access", "pia ", "tailscale", "nordlynx", "proton", "mullvad", "surfshark", "windscribe", "tunnel", "fortinet", "cisco anyconnect", "globalprotect", "zerotier"];
        return type is NetworkInterfaceType.Ppp or NetworkInterfaceType.Tunnel || words.Any(text.Contains);
    }

    public async Task<VpnTestResult> TestAsync(CancellationToken cancellationToken = default)
    {
        var piaIp = string.Empty;
        var piactl = PiactlPath();
        if (piactl is not null)
        {
            piaIp = (await RunAsync(piactl, ["get", "vpnip"], TimeSpan.FromSeconds(5), cancellationToken)).Trim();
            if (piaIp.Equals("Unknown", StringComparison.OrdinalIgnoreCase))
            {
                piaIp = string.Empty;
            }
        }
        // Ask through yt-dlp itself: the same program and connection downloads use, so split-tunnel mistakes show up.
        // yt-dlp saves the service's short answer to a temporary file in UniFetcher's own folder, which is deleted straight after.
        var folder = Path.Combine(Path.GetTempPath(), "UniFetcher");
        Directory.CreateDirectory(folder);
        var file = Path.Combine(folder, $"vpn-test-{Guid.NewGuid():N}.json");
        string answer;
        try
        {
            var ytdlp = (IYtdlpExecutableService)_services.GetService(typeof(IYtdlpExecutableService))!;
            // Same connection downloads use, including UniFetcher's proxy setting if there is one
            var proxy = _configurationService.ProxyUrl;
            string[] proxyArgs = string.IsNullOrEmpty(proxy) ? [] : ["--proxy", proxy];
            await RunAsync(ytdlp.ExecutablePath ?? "yt-dlp", ["--ignore-config", "--no-cache-dir", "--no-part", "--no-mtime", "--no-warnings", "--quiet", .. proxyArgs, "-o", file, TestAddress], TimeSpan.FromSeconds(40), cancellationToken);
            answer = File.Exists(file) && new FileInfo(file).Length < 64 * 1024 ? await File.ReadAllTextAsync(file, cancellationToken) : string.Empty;
        }
        finally
        {
            try { File.Delete(file); } catch { }
        }
        var (ip, country) = ParseIpInfo(answer);
        if (string.IsNullOrEmpty(ip))
        {
            return new VpnTestResult { Ok = false, PiaIp = piaIp, Error = "Couldn't reach the test service through yt-dlp. Check your internet connection." };
        }
        bool? through = !string.IsNullOrEmpty(piaIp) ? ip == piaIp : State == VpnState.Connected ? null : false;
        return new VpnTestResult { Ok = true, SeenIp = ip, SeenCountry = country, PiaIp = piaIp, ThroughVpn = through };
    }

    /// <summary>Reads the service's answer: {"ip": "...", "country": "...", ...}.</summary>
    public static (string Ip, string Country) ParseIpInfo(string json)
    {
        try
        {
            using var doc = JsonDocument.Parse(json);
            if (doc.RootElement.ValueKind == JsonValueKind.Object && doc.RootElement.TryGetProperty("ip", out var ip) && ip.ValueKind == JsonValueKind.String)
            {
                var country = doc.RootElement.TryGetProperty("country", out var c) && c.ValueKind == JsonValueKind.String ? c.GetString()! : string.Empty;
                return (ip.GetString()!, country);
            }
        }
        catch
        {
            // not the expected answer
        }
        return (string.Empty, string.Empty);
    }

    private static string? PiactlPath()
    {
        string[] candidates = OperatingSystem.IsWindows()
            ? [Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ProgramFiles), "Private Internet Access", "piactl.exe")]
            : ["/usr/local/bin/piactl", "/opt/piavpn/bin/piactl", "/Applications/Private Internet Access.app/Contents/MacOS/piactl"];
        return candidates.FirstOrDefault(File.Exists);
    }

    private async Task<string> RunAsync(string exe, string[] args, TimeSpan timeout, CancellationToken cancellationToken, bool includeErrors = false)
    {
        try
        {
            var info = new ProcessStartInfo(exe) { RedirectStandardOutput = true, RedirectStandardError = true, UseShellExecute = false, CreateNoWindow = true };
            foreach (var arg in args)
            {
                info.ArgumentList.Add(arg);
            }
            using var process = Process.Start(info);
            if (process is null)
            {
                return string.Empty;
            }
            using var limit = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken);
            limit.CancelAfter(timeout);
            var stdout = process.StandardOutput.ReadToEndAsync(limit.Token);
            var stderr = process.StandardError.ReadToEndAsync(limit.Token);
            try
            {
                await process.WaitForExitAsync(limit.Token);
            }
            catch (OperationCanceledException)
            {
                // Only ends the tool UniFetcher itself started
                try { process.Kill(true); } catch { }
                throw;
            }
            return includeErrors ? await stdout + "\n" + await stderr : await stdout;
        }
        catch (OperationCanceledException) when (!cancellationToken.IsCancellationRequested)
        {
            return string.Empty;
        }
        catch (Exception e) when (e is not OperationCanceledException)
        {
            _logger.LogDebug($"Could not run {Path.GetFileName(exe)}: {e.Message}");
            return string.Empty;
        }
    }
}
