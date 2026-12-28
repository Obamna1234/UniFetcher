using Nickvision.Parabolic.Shared.Services;
using System.Net.NetworkInformation;
using Xunit;

namespace UniFetcher.Tests;

public class VpnServiceTests
{
    [Theory]
    [InlineData("Connected", VpnState.Connected)]
    [InlineData("Connected\r\n", VpnState.Connected)]
    [InlineData("Disconnected", VpnState.Off)]
    [InlineData("Connecting", VpnState.Off)]
    [InlineData("Reconnecting", VpnState.Off)]
    public void PiaStateIsReadCorrectly(string answer, VpnState expected) => Assert.Equal(expected, VpnService.ParsePiaState(answer));

    [Theory]
    [InlineData(NetworkInterfaceType.Unknown, "wgpia0", "WireGuard Tunnel", true)]
    [InlineData(NetworkInterfaceType.Ethernet, "Local Area Connection 2", "TAP-Windows Adapter V9", true)]
    [InlineData(NetworkInterfaceType.Ppp, "My VPN", "WAN Miniport", true)]
    [InlineData(NetworkInterfaceType.Ethernet, "Ethernet", "Realtek PCIe GbE Family Controller", false)]
    [InlineData(NetworkInterfaceType.Wireless80211, "Wi-Fi", "Intel Wi-Fi 6 AX201", false)]
    [InlineData(NetworkInterfaceType.Tunnel, "Teredo Tunneling Pseudo-Interface", "Teredo", false)]
    [InlineData(NetworkInterfaceType.Loopback, "Loopback Pseudo-Interface 1", "Software Loopback Interface 1", false)]
    [InlineData(NetworkInterfaceType.Ethernet, "Ethernet 3", "Private Internet Access Network Adapter", true)]
    [InlineData(NetworkInterfaceType.Unknown, "OpenVPN Wintun", "Wintun Userspace Tunnel", true)]
    [InlineData(NetworkInterfaceType.Ethernet, "vEthernet (WSL)", "Hyper-V Virtual Ethernet Adapter", false)]
    public void VpnAdaptersAreRecognised(NetworkInterfaceType type, string name, string description, bool expected) => Assert.Equal(expected, VpnService.IsVpnAdapter(type, name, description));

    [Fact]
    public void TestServiceAnswerIsRead()
    {
        var (ip, country) = VpnService.ParseIpInfo("{\"ip\":\"203.0.113.7\",\"country\":\"Australia\",\"mullvad_exit_ip\":false}");
        Assert.Equal("203.0.113.7", ip);
        Assert.Equal("Australia", country);
        Assert.Equal((string.Empty, string.Empty), VpnService.ParseIpInfo("<html>error</html>"));
        Assert.Equal((string.Empty, string.Empty), VpnService.ParseIpInfo(""));
    }

    [Fact]
    public void TestServiceIsOnlyTheDocumentedOne() => Assert.Equal("https://am.i.mullvad.net/json", VpnService.TestAddress);
}
