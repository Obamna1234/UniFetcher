# Downloads the programs UniFetcher bundles, only from their official GitHub releases:
#   yt-dlp  -> github.com/yt-dlp/yt-dlp
#   ffmpeg  -> github.com/yt-dlp/FFmpeg-Builds (the builds yt-dlp recommends)
#   deno    -> github.com/denoland/deno (yt-dlp needs it for YouTube)
# Usage: scripts/fetch-tools.ps1 -Arch x64|arm64 -OutDir <folder>
# Needs GH_TOKEN set (GitHub Actions provides it) for the `gh` command.
param(
    [Parameter(Mandatory = $true)][ValidateSet("x64", "arm64")][string]$Arch,
    [Parameter(Mandatory = $true)][string]$OutDir
)
$ErrorActionPreference = "Stop"
$ProgressPreference = "SilentlyContinue"

# yt-dlp: a fixed stable release (the app then follows your chosen channel by itself). Update the version and
# both hashes together; they come from that release's SHA2-256SUMS.
$YtdlpVersion = "2026.12.12"
$YtdlpSha256 = @{
    "x64"   = "4ecf269cf8d492df9a1e5c8b52658a2b531bb18cb7739045229707fa3d8c76b6"
    "arm64" = "3d672ebda85418e572033f6239c9f93f1c93b0db4f85460a84e62333e3e2a229"
}
# deno: keep in step with DenoBundledVersion in the Shared project.
$DenoVersion = "2.8.0"
# SHA-256 of Deno's two Windows zips for that version. Update them together with the version.
$DenoSha256 = @{
    "x64"   = "9B98D1F456878C8AC5CAA55779A04F2F1F91F8E942D6EF3F887681698F634ADF"
    "arm64" = "B5CD6E83911A3B40F90A89900EB41C8C1FFBB72B1607172D4C5D35D9EA7B4649"
}

# Stops the build if a downloaded file is not the one its checksum names.
function Assert-Sha256([string]$File, [string]$Expected) {
    if (-not $Expected) { throw "No published checksum found for $File" }
    $actual = (Get-FileHash -Algorithm SHA256 -Path $File).Hash
    if ($actual -ne $Expected) { throw "Checksum mismatch for ${File}: got $actual, expected $Expected" }
    Write-Host "Checksum OK: $File"
}
# Reads the hash for one file from a "<hash>  <name>" list.
function Get-ListedSha256([string]$List, [string]$Name) {
    $line = Get-Content $List | Where-Object { ($_ -split '\s+', 2)[1] -in @($Name, "*$Name") } | Select-Object -First 1
    if ($line) { return ($line -split '\s+', 2)[0] }
}

New-Item -ItemType Directory -Force -Path $OutDir | Out-Null
$tmp = Join-Path $env:RUNNER_TEMP "unifetcher-tools-$Arch"
Remove-Item -Recurse -Force $tmp -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force -Path $tmp | Out-Null

# yt-dlp
$ytdlpAsset = if ($Arch -eq "arm64") { "yt-dlp_arm64.exe" } else { "yt-dlp.exe" }
gh release download $YtdlpVersion -R yt-dlp/yt-dlp -p $ytdlpAsset -D $tmp
if ($LASTEXITCODE -ne 0) { throw "Could not download $ytdlpAsset $YtdlpVersion" }
Assert-Sha256 (Join-Path $tmp $ytdlpAsset) $YtdlpSha256[$Arch]
Move-Item (Join-Path $tmp $ytdlpAsset) (Join-Path $OutDir "yt-dlp.exe") -Force

# ffmpeg + ffprobe
$ffName = if ($Arch -eq "arm64") { "ffmpeg-master-latest-winarm64-gpl" } else { "ffmpeg-master-latest-win64-gpl" }
gh release download latest -R yt-dlp/FFmpeg-Builds -p "$ffName.zip" -D $tmp
if ($LASTEXITCODE -ne 0) { throw "Could not download $ffName.zip from yt-dlp/FFmpeg-Builds" }
gh release download latest -R yt-dlp/FFmpeg-Builds -p "checksums.sha256" -D $tmp
if ($LASTEXITCODE -ne 0) { throw "Could not download the FFmpeg checksums" }
Assert-Sha256 (Join-Path $tmp "$ffName.zip") (Get-ListedSha256 (Join-Path $tmp "checksums.sha256") "$ffName.zip")
Expand-Archive -Force (Join-Path $tmp "$ffName.zip") (Join-Path $tmp "ffmpeg")
$ffBin = Get-ChildItem -Recurse -Path (Join-Path $tmp "ffmpeg") -Filter "ffmpeg.exe" | Select-Object -First 1
if (-not $ffBin) { throw "ffmpeg.exe not found in $ffName.zip" }
Copy-Item $ffBin.FullName (Join-Path $OutDir "ffmpeg.exe") -Force
Copy-Item (Join-Path $ffBin.DirectoryName "ffprobe.exe") (Join-Path $OutDir "ffprobe.exe") -Force

# deno
$denoArch = if ($Arch -eq "arm64") { "aarch64" } else { "x86_64" }
gh release download "v$DenoVersion" -R denoland/deno -p "deno-$denoArch-pc-windows-msvc.zip" -D $tmp
if ($LASTEXITCODE -ne 0) { throw "Could not download deno $DenoVersion" }
Assert-Sha256 (Join-Path $tmp "deno-$denoArch-pc-windows-msvc.zip") $DenoSha256[$Arch]
Expand-Archive -Force (Join-Path $tmp "deno-$denoArch-pc-windows-msvc.zip") (Join-Path $tmp "deno")
Copy-Item (Join-Path $tmp "deno\deno.exe") (Join-Path $OutDir "deno.exe") -Force

Get-ChildItem $OutDir | Format-Table Name, Length
