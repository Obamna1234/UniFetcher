# UniFetcher for Windows — Status

Spec: `UNIFETCHER_WINDOWS_SPEC.md` (v3) in the UniFetcher Claude project. If work is interrupted, a new session reads this file and the spec and carries on.

**Where to work:** only in [Obamna1234/UniFetcher](https://github.com/Obamna1234/UniFetcher) (this app is in `windows/`; Android is at the root; any Linux and macOS versions go here too). The old UniFetcher-Windows repository is no longer used. Releases follow [RELEASING.md](../RELEASING.md).

Base project: **Parabolic** by Nickvision (MIT, C# / WinUI 3, .NET 10). Internal code names (`Nickvision.Parabolic.*`) are kept so upstream fixes stay easy to merge; everything users see says UniFetcher.

## Stages
| # | Stage | State |
|---|-------|-------|
| 1 | Fork setup, rename, credits, remove external links, workflows, `.gitignore`, `HOW_TO.md`, `STATUS.md` | Done (build passing) |
| 2 | yt-dlp and ffmpeg updating, auto-retry | Done (build passing) |
| 3 | Queue improvements, pause on connection loss, external drive, duplicate detection, quality preset, batch downloads | Done (build passing) |
| 4 | Dedicated "UniFetcher" Firefox profile sessions, VPN handling | Done (build passing) |
| 5 | Browser extension (native messaging, video detection, send all tabs; Firefox version unsigned) | Done (build passing) |
| 6 | Bulk import (paste, file, drag-and-drop, send all tabs, end report) | Done (build passing) |
| 7 | Organising downloads, incognito, discreet notifications, clear history | Done (build passing) |

## Now (Dec 2026)
Done: v5 bugs 2–3 (Keyring Back/explanation), v5 F (VPN indicator, pause without VPN, Test VPN), and the video finder.

Owner's decisions (26 Dec 2026):
- **Make Linux and macOS versions** (overrides v7's "not planned"). Plan: a cross-platform window (Avalonia UI) on top of the existing `Nickvision.Parabolic.Shared` code, which already builds on Linux/macOS. Builds and tests on GitHub's Linux and macOS machines; releases as AppImage/.tar.gz (Linux) and .dmg (macOS). Unsigned at first (macOS will warn; HOW_TO explains "Open anyway").
- **Add Download window**: keep it inside the main window (it already moves with it). No separate window.
- **Instagram/Facebook photos**: add them (photo-only posts and photos in carousels).
- **VPN indicator**: yes (done).

Next, in order: photos from Instagram/Facebook → Linux/macOS stage 1 (Avalonia app: add link, queue, settings basics, CI builds + start-up test on Linux and macOS) → remaining v5 items (A playlists/seasons, C uBlock, D file safety, E sidebar, G user agent) → v7/v8.

## Decisions so far
- GitHub Actions in `.github/workflows` are pinned to exact commit SHAs (tag in a comment), so a moved or hijacked tag can't change what the build or release runs. To update one, look up the new tag's commit and replace the SHA. (October 2026 security review from the Sevbify project; nothing else needed changing: tool updates are checksum-verified, the extension is off by default, and the native host only accepts http(s) links from UniFetcher's own extension over a current-user-only pipe.)
- Bundled programs come only from official GitHub releases: yt-dlp (yt-dlp/yt-dlp), ffmpeg (yt-dlp/FFmpeg-Builds), deno (denoland/deno, needed by yt-dlp for YouTube).
- Deno is updated only with UniFetcher releases (the app no longer contacts denoland), to keep to the spec's network list.
- aria2c is not bundled (no official Windows build source); its setting is hidden.
- Installer files are named `UniFetcher-<version>-Setup-<arch>.exe` (not `UniFetcher-Setup-<version>.exe`) because the built-in updater recognises installers by the ending `setup-x64.exe`.
- yt-dlp/ffmpeg updates live in `ToolUpdateService` (Shared/Services). Installed copies go to `%LOCALAPPDATA%\UniFetcher\tools`; only the current and previous version are kept (for Roll back). ffmpeg is refreshed at most weekly because FFmpeg-Builds publishes daily (~100 MB each).
- Queue pausing (internet / drive missing / drive full) lives in `QueueGuardService`; interrupted downloads are put back in the queue as fresh items, keeping partial files so yt-dlp resumes.
- Duplicate detection uses UniFetcher's own `unifetcher_downloaded` table (`DownloadRegistryService`), filled when a download *succeeds* (Parabolic's history is filled when a download is *added*).
- Parabolic's "Overwrite existing files" setting is forced off and hidden; aria2c settings are hidden.
- Sessions: `FirefoxProfileService` (profile in `%APPDATA%\UniFetcher\FirefoxProfile`, registered as "UniFetcher" in profiles.ini) and `SiteSessionService` (table `unifetcher_sessions`). yt-dlp reads a private, checkpointed copy of the profile's cookies.sqlite via `--cookies-from-browser firefox:<copy>`, so the UniFetcher window doesn't need closing; it's closed only if the file can't be copied. Firefox session-only cookies aren't stored on disk, so they can't be used.
- Parabolic's "Cookies from Browser" setting: `None` now means "UniFetcher profile".
- Extension: one source in `extension/src` + two manifests; `scripts/build-extension.ps1` builds both. Chromium ID is fixed by the public `key` in `manifest.chrome.json` (`iofbbjgpimljhofeflakhkjknpelglob`); Firefox ID `unifetcher-extension@obamna1234.github.io`. Native host `com.unifetcher.host` = `UniFetcher.NativeHost` (AOT console app) → named pipe `UniFetcher.Inbox.<user>` → `InboxService`. Registration is per-user (HKCU) on every app start.
- Bulk Import: `LinkImportParser` (formats), `BulkImportService` (tables `unifetcher_bulk_jobs` / `unifetcher_bulk_items`, background worker that keeps the download queue topped up one fetch at a time), `BulkImportWindow` (built in code). Bulk downloads are tagged with `DownloadOptions.BulkItemId`, are not added to Parabolic's crash recovery (Bulk Import resumes them itself), and report their final result through `IDownloadService.DownloadFinished`.
- Downloads Library is `LibraryWindow` (built in code) over Parabolic's history table; it replaces Parabolic's History dialog in the View menu. Windows notifications use the Windows App SDK `AppNotificationManager` (`WindowsNotifier`).
- Temporary files: `--paths temp:` is the download folder unless `TempFolder` is set (then `<TempFolder>\UniFetcher temp`). `QueueGuardService` pauses with `TempMissing` / `DriveFull` for it. Fetching info (no video data) still uses Windows' temp folder.
- Documents for Bulk Import: `DocumentTextExtractor` (PDF via PdfPig 0.1.9 + raw /URI scan incl. compressed streams; zip-based Office/ODF/EPUB/Samsung Notes; RTF; EML/MHT with quoted-printable and base64; UTF-8/UTF-16 scan of other binaries) → `LinkImportParser`.
- Test builds are versioned `0.0.0-dev.<run>`; releases take their version from the tag.

## Fixed after the first real-PC test (27 Oct)
- Second start crashed (settings database opened from two places at once at start-up) → database is opened once in `Program.Main` before anything else. This was v5-changes bug 1 ("won't open again after closing").
- Installer no longer needs admin (per-user install, HKCU link handler). Single-instance guard with stuck-copy recovery, crash message + `crash.log`, process always exits after the window closes.
- Build now runs a start-up test (install, open/close ×3) and prints `crash.log` / `app.log` errors / Windows crash events as run annotations.

## Antivirus (27 Oct)
- Malwarebytes quarantined a test build. Code audit found nothing malicious (only GitHub + the sites you download from; bundled tools from official releases). Removed behaviour that looks suspicious: reading other processes' command lines, ending processes, unifetcher:// handler; browser-extension registry entries are opt-in (`BrowserExtensionEnabled`, default off). Waiting on the user for the detection name/file to know exactly what was flagged.

## Next
- `claude/ANDROID_TO_WINDOWS_CHANGES.md` items 1–10: **done** (failure reasons, Action needed view, colours + key, Copy diagnostic, Resume stopped / Clear failed and stopped, keep-free-space, skip already downloaded, safe move, start-up test, update check). Logic in `FailureReason.cs`, `ActionNeededService`, `Diagnostic.cs`; tests in `UniFetcher.Tests`.
- Still to do from `claude/UNIFETCHER_WINDOWS_V5_CHANGES.md`: features A–E and G (stage 10).
- All 7 stages are built. For what comes next, see "Now" above.

## Waiting on you
- Nothing. (Firefox extension signing was removed for good on 23 Nov 2026; the Firefox version still builds unsigned and nothing depends on it.)
