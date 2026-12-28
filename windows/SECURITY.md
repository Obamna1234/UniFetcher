# Security notes

## October 2026 security review

A read-only security review of UniFetcher for Windows (the WinUI app, native-messaging host, browser
extension, and installer) was carried out. **No critical or high-severity issues were found.** The
extension ↔ native-host ↔ app chain — the main concern for this class of app — is well mitigated:
`CurrentUserOnly` named pipes, single-ID `allowed_origins`/`allowed_extensions`, http/https scheme
enforcement on every URL, and a user-confirmation dialog before any download. The tool updater is HTTPS,
GitHub-prefix-locked, and SHA-256 verified.

### Fixed in this pass (low-severity, behaviour-preserving)

1. **Native host launch (CWE-426/CWE-377).** `UniFetcher.NativeHost` now starts the app with
   `UseShellExecute = false`, launching the verified absolute path directly instead of via the OS shell.
   No browser-supplied data reaches the launch.
2. **Removed dead `unifetcher://` scheme handling (CWE-939).** The custom-scheme rewrite in
   `StartupGuard` and `MainWindowController.UrlFromArgs` was removed — the installer does not register that
   protocol, so it was unreachable dead code and a latent URI-handler surface. Command-line URL handling is
   now restricted to `http`/`https` in both places (the latter previously accepted any absolute URI).

### Deferred (needs a design decision — not changed, to avoid breaking updates)

- **Signature pinning on downloaded tools (Low).** `ToolUpdateService` verifies HTTPS + a GitHub prefix +
  SHA-256 before running `yt-dlp.exe`/`ffmpeg`. Adding Authenticode verification is desirable but **cannot
  be a blanket requirement**: upstream `yt-dlp.exe` is not Authenticode-signed, so a signature-required
  gate would break tool updates. A targeted approach (pin ffmpeg's publisher where signed, and/or add a
  second trust anchor) is recommended as a future change.

### November 2026 follow-up (with the Android fixes)

- **Dependency scanning (CWE-1104).** The repository's **Dependency scan** workflow lists vulnerable NuGet
  packages (including transitive ones) on every push, pull request and weekly.
- **Not applicable on Windows:** aria2c / CVE-2026-50574 (aria2c isn't bundled and its setting is hidden),
  cleartext WebView, FileProvider paths and template import (none exist here).
- **Recommended later:** `CommunityToolkit.Labs.WinUI.Controls.TokenView` is a pre-release (Labs) package;
  move to a stable equivalent when one exists.
- **Self-update (checked 28 Dec 2026):** the app's updater (Nickvision.Desktop 2026.5.3,
  `UpdaterService`) compares the downloaded installer's SHA-256 with the digest GitHub records for that
  release file and only starts the installer if they match. This protects against a damaged or altered
  download, not against a release published by someone who controls the repository (the installer isn't
  code-signed). Each release also attaches `SHA256SUMS-Windows.txt` for checking a download by hand.

### 23 November 2026: AMO API key revoked; Firefox signing removed

The Firefox add-on (AMO) API key was revoked by the owner after the 1 Nov key-backup exposure, and Firefox extension signing was removed for good: no workflow uses `AMO_JWT_ISSUER` / `AMO_JWT_SECRET` any more, and the Firefox extension ships unsigned.

## Reporting a problem

Open an issue on GitHub (without personal data), or contact the repository owner.
