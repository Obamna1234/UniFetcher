using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;

namespace Nickvision.Parabolic.Shared.Helpers;

/// <summary>
/// Downloaded files are data. Only audio and video files are ever opened, and a finished download is kept only
/// if its first bytes look like the kind of file its name says it is.
/// </summary>
public static class MediaSafety
{
    private static readonly HashSet<string> Media = new(StringComparer.OrdinalIgnoreCase)
    {
        ".mp3", ".m4a", ".m4b", ".aac", ".ogg", ".oga", ".opus", ".wav", ".flac", ".aif", ".aiff", ".wma", ".mka", ".weba", ".ac3", ".eac3",
        ".mp4", ".m4v", ".mov", ".webm", ".mkv", ".avi", ".flv", ".ts", ".m2ts", ".3gp", ".mpg", ".mpeg", ".ogv", ".wmv", ".f4v", ".f4a", ".f4b", ".3g2", ".mts", ".mp2", ".spx", ".caf", ".asf", ".amr", ".mk3d"
    };

    private static readonly HashSet<string> Images = new(StringComparer.OrdinalIgnoreCase) { ".jpg", ".jpeg", ".png", ".webp", ".gif", ".bmp", ".avif", ".heic" };

    // Plain-text side files yt-dlp writes next to a video
    private static readonly HashSet<string> Text = new(StringComparer.OrdinalIgnoreCase) { ".srt", ".vtt", ".ass", ".ssa", ".lrc", ".txt", ".description", ".json", ".m3u", ".ttml", ".srv1", ".srv2", ".srv3", ".json3" };

    /// <summary>True if the app may hand this file to Windows to open. Anything else is only shown in its folder.</summary>
    public static bool CanOpen(string path) => Media.Contains(Path.GetExtension(path.TrimEnd(' ', '.')));

    /// <summary>True if the finished download may be kept.</summary>
    public static bool IsExpected(string path)
    {
        var extension = Path.GetExtension(path);
        if (Text.Contains(extension))
        {
            return true;
        }
        var head = new byte[16];
        int read;
        using (var file = File.OpenRead(path))
        {
            read = file.ReadAtLeast(head, head.Length, false);
        }
        var bytes = head.AsSpan(0, read);
        // yt-dlp's name for a direct link of undetermined type: kept only if it is media, and never opened
        if (Media.Contains(extension) || extension.Equals(".unknown_video", StringComparison.OrdinalIgnoreCase))
        {
            // Some MP3 files start with zero padding
            if (extension.Equals(".mp3", StringComparison.OrdinalIgnoreCase) && read == head.Length && !bytes.ContainsAnyExcept((byte)0))
            {
                return true;
            }
            return IsMediaContent(bytes);
        }
        return Images.Contains(extension) && IsImageContent(bytes);
    }

    public static bool IsImageContent(ReadOnlySpan<byte> b) =>
        b.StartsWith(new byte[] { 0xFF, 0xD8, 0xFF }) || b.StartsWith(new byte[] { 0x89, 0x50, 0x4E, 0x47 }) || b.StartsWith("GIF8"u8)
        || (b.Length >= 12 && b.StartsWith("RIFF"u8) && b[8..12].SequenceEqual("WEBP"u8))
        || b.StartsWith("BM"u8)
        || (b.Length >= 12 && b[4..8].SequenceEqual("ftyp"u8) && (b[8..12].SequenceEqual("avif"u8) || b[8..12].SequenceEqual("avis"u8)
            || b[8..12].SequenceEqual("heic"u8) || b[8..12].SequenceEqual("heix"u8) || b[8..12].SequenceEqual("mif1"u8) || b[8..12].SequenceEqual("msf1"u8)));

    /// <summary>Any known audio or video container (sites often use a neighbouring extension, e.g. .m4a for WebM).</summary>
    public static bool IsMediaContent(ReadOnlySpan<byte> b)
    {
        if (b.Length < 4)
        {
            return false;
        }
        if (b.Length >= 8)
        {
            var box = b[4..8];
            if (box.SequenceEqual("ftyp"u8) || box.SequenceEqual("moov"u8) || box.SequenceEqual("mdat"u8) || box.SequenceEqual("free"u8)
                || box.SequenceEqual("wide"u8) || box.SequenceEqual("skip"u8) || box.SequenceEqual("styp"u8))
            {
                return true;
            }
        }
        if (b.Length >= 12 && b.StartsWith("RIFF"u8) && (b[8..12].SequenceEqual("WAVE"u8) || b[8..12].SequenceEqual("AVI "u8)))
        {
            return true;
        }
        return b.StartsWith("ID3"u8) || b.StartsWith("OggS"u8) || b.StartsWith("fLaC"u8) || b.StartsWith("FLV"u8) || b.StartsWith("FORM"u8)
            || b.StartsWith("caff"u8) || b.StartsWith("ADIF"u8) || b.StartsWith("#!AMR"u8)
            || (b.Length >= 8 && b[4] == 0x47) // transport stream with timestamps (.m2ts, .mts)
            || b.StartsWith(new byte[] { 0x1A, 0x45, 0xDF, 0xA3 }) // WebM / Matroska
            || b.StartsWith(new byte[] { 0x30, 0x26, 0xB2, 0x75 }) // WMA / WMV
            || b.StartsWith(new byte[] { 0x00, 0x00, 0x01, 0xBA }) || b.StartsWith(new byte[] { 0x00, 0x00, 0x01, 0xB3 }) // MPEG
            || b.StartsWith(new byte[] { 0x0B, 0x77 }) // AC-3
            || (b[0] == 0xFF && (b[1] & 0xE0) == 0xE0) // MP3 / AAC frame
            || (b[0] == 0x47 && b.Length >= 4 && (b[3] & 0x30) != 0); // MPEG transport stream
    }

    private static readonly string[] ReservedNames = ["CON", "PRN", "AUX", "NUL", "CONIN$", "CONOUT$",
        "COM0", "COM1", "COM2", "COM3", "COM4", "COM5", "COM6", "COM7", "COM8", "COM9",
        "LPT0", "LPT1", "LPT2", "LPT3", "LPT4", "LPT5", "LPT6", "LPT7", "LPT8", "LPT9"];

    /// <summary>A name (no folder) that Windows accepts: no path separators, no device names.</summary>
    public static string SafeName(string name)
    {
        var safe = name.Replace('/', '_').Replace('\\', '_').TrimEnd(' ', '.');
        if (safe.Length == 0)
        {
            return "download";
        }
        var stem = safe.Split('.')[0].TrimEnd(' ');
        return ReservedNames.Contains(stem, StringComparer.OrdinalIgnoreCase) ? "_" + safe : safe;
    }

    /// <summary>yt-dlp reads "%(...)s" in an output name as a placeholder, so a literal "%" is written as "%%".</summary>
    public static string EscapeTemplate(string text) => text.Replace("%", "%%");
}
