using Nickvision.Parabolic.Shared.Helpers;
using Nickvision.Parabolic.Shared.Services;
using System;
using System.IO;
using System.Threading;
using System.Threading.Tasks;
using Xunit;

namespace UniFetcher.Tests;

/// <summary>Harmless local stand-ins for bad files. These must keep failing safely.</summary>
public class HostileFileTests
{
    private static readonly byte[] FakeProgram = "MZ\u0090\0\u0003\0\0\0\u0004\0\0\0\0\0\0\0"u8.ToArray();
    private static readonly byte[] Zip = [0x50, 0x4B, 0x03, 0x04, 0x14, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0];
    private static readonly byte[] Mp4 = [0, 0, 0, 0x18, 0x66, 0x74, 0x79, 0x70, 0x69, 0x73, 0x6F, 0x6D, 0, 0, 2, 0];

    private static bool Check(string name, byte[] content)
    {
        var folder = Directory.CreateTempSubdirectory("unifetcher-test-").FullName;
        try
        {
            var path = Path.Combine(folder, name);
            File.WriteAllBytes(path, content);
            return MediaSafety.IsExpected(path);
        }
        finally
        {
            Directory.Delete(folder, true);
        }
    }

    [Theory]
    [InlineData("song.mp3")]
    [InlineData("video.mp4")]
    [InlineData("cover.jpg")]
    [InlineData("setup.exe")]
    public void AProgramIsNeverAccepted(string name) => Assert.False(Check(name, FakeProgram));

    [Fact]
    public void AZipNamedAsAudioIsRefused() => Assert.False(Check("song.mp3", Zip));

    [Theory]
    [InlineData("picture.avif", "\0\0\0 ftypavif\0\0\0\0")]
    [InlineData("picture.bmp", "BM012345678901234")]
    [InlineData("clip.unknown_video", "\0\0\0 ftypisom\0\0\0\0")]
    [InlineData("sound.amr", "#!AMR\n0123456789")]
    public void LessCommonRealFilesAreKept(string name, string start) => Assert.True(Check(name, System.Text.Encoding.ASCII.GetBytes(start)));

    [Fact]
    public void AVideoIsAccepted() => Assert.True(Check("video.mp4", Mp4));

    [Theory]
    [InlineData("a.exe")]
    [InlineData("a.lnk")]
    [InlineData("a.bat")]
    [InlineData("a.mp4.exe")]
    [InlineData("a.hta")]
    [InlineData("noextension")]
    public void OnlyMediaIsEverOpened(string name) => Assert.False(MediaSafety.CanOpen(name));

    [Theory]
    [InlineData("../../evil")]
    [InlineData("..\\..\\evil")]
    [InlineData("CON")]
    [InlineData("nul.txt")]
    [InlineData("LPT1")]
    public void NamesStayInsideTheFolderAndAvoidDeviceNames(string name)
    {
        var safe = MediaSafety.SafeName(name);
        Assert.DoesNotContain('/', safe);
        Assert.DoesNotContain('\\', safe);
        Assert.False(safe.Equals("CON", StringComparison.OrdinalIgnoreCase));
        Assert.False(safe.StartsWith("nul", StringComparison.OrdinalIgnoreCase));
        Assert.False(safe.Equals("LPT1", StringComparison.OrdinalIgnoreCase));
    }

    [Fact]
    public void PercentSignsAreNotPlaceholders() => Assert.Equal("100%% %%(id)s", MediaSafety.EscapeTemplate("100% %(id)s"));

    private sealed class Endless : Stream
    {
        public override bool CanRead => true;
        public override bool CanSeek => false;
        public override bool CanWrite => false;
        public override long Length => throw new NotSupportedException();
        public override long Position { get => 0; set => throw new NotSupportedException(); }
        public override int Read(byte[] buffer, int offset, int count) => count;
        public override ValueTask<int> ReadAsync(Memory<byte> buffer, CancellationToken cancellationToken = default) => ValueTask.FromResult(buffer.Length);
        public override void Flush() { }
        public override long Seek(long offset, SeekOrigin origin) => throw new NotSupportedException();
        public override void SetLength(long value) => throw new NotSupportedException();
        public override void Write(byte[] buffer, int offset, int count) => throw new NotSupportedException();
    }

    [Fact]
    public async Task AnEndlessUpdateIsStopped() =>
        await Assert.ThrowsAsync<InvalidOperationException>(() => SignedUpdateService.CopyExactlyAsync(new Endless(), Stream.Null, 1_000_000));

    [Fact]
    public async Task AShortUpdateIsRefused() =>
        await Assert.ThrowsAsync<InvalidOperationException>(() => SignedUpdateService.CopyExactlyAsync(new MemoryStream(new byte[10]), Stream.Null, 11));

    // A signature made with a throwaway key (its private half was never saved)
    private const string TestKey = "b034c44665855d8ddb090d5ecd2d8c1fd44edc0853a0e1a2149f92aac27297ab";
    private const string Signed = "{\"files\":{\"UniFetcher-1.2.3-Setup-x64.exe\":\"3ISYi+NQJth+rcNlQOVn6Fn9SU3Mdd8mCQputJz22ryJWmLNgt2MG2OiwPQxeSVUKLupLxBth9hX8yrYftC6BA==\"}}";
    private static readonly string Hash = new('a', 64);
    private const string Name = "UniFetcher-1.2.3-Setup-x64.exe";

    [Fact]
    public void TheSigningToolsSignatureIsAccepted() => Assert.True(UpdateSignature.Verify(Signed, "v1.2.3", Name, Hash, TestKey));

    [Fact]
    public void AnotherFileTagOrKeyIsRefused()
    {
        Assert.False(UpdateSignature.Verify(Signed, "v9.9.9", Name, Hash, TestKey));
        Assert.False(UpdateSignature.Verify(Signed, "v1.2.3", Name, new string('b', 64), TestKey));
        Assert.False(UpdateSignature.Verify(Signed, "v1.2.3", "other.exe", Hash, TestKey));
        Assert.False(UpdateSignature.Verify(Signed, "v1.2.3", Name, Hash, new string('1', 64)));
        Assert.False(UpdateSignature.Verify("not json", "v1.2.3", Name, Hash, TestKey));
    }
}
