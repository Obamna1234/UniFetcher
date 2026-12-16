# UniFetcher how-to guide

Simple step-by-step help for installing, updating and releasing UniFetcher. Everything happens on your phone and on github.com. No computer needed.

**Contents**

1. [Install UniFetcher from Releases](#1-install-unifetch-from-releases)
2. [Allow "Install unknown apps"](#2-allow-install-unknown-apps)
3. [Install a test build](#3-install-a-test-build)
4. [Update UniFetcher](#4-update-unifetch)
5. [If an update fails to install](#5-if-an-update-fails-to-install)
6. [Copy an error log and report a bug](#6-copy-an-error-log-and-report-a-bug)
7. [Set up the signing key (one time)](#7-set-up-the-signing-key-one-time)
8. [Release a new version](#8-release-a-new-version)
9. [App lock and privacy settings](#9-app-lock-and-privacy-settings)
10. [Saving to an SD card or USB drive, and temporary files](#10-saving-to-an-sd-card-or-usb-drive-and-temporary-files)
11. [Cookies, sessions and why a download failed](#11-cookies-sessions-and-why-a-download-failed)

---

## 1. Install UniFetcher from Releases

1. On your phone, open **https://github.com/Obamna1234/UniFetcher/releases/latest** in Chrome or Samsung Internet.
2. Scroll down to **Assets** and tap to expand it if needed.
3. Tap the file ending in **`-arm64-v8a.apk`**. This fits almost every phone from the last several years, including the Samsung Galaxy A55.
   - Older or unusual phone? Tap **`-universal.apk`** instead. It works everywhere but is bigger.
4. When the download finishes, tap **Open** (or find it in **My Files → Downloads**).
5. If your phone asks about installing unknown apps, follow [section 2](#2-allow-install-unknown-apps), then come back.
6. Tap **Install**. When it's done, tap **Open**.

> If Google Play Protect shows a warning, that's normal for apps not from the Play Store. Tap **More details → Install anyway**.

## 2. Allow "Install unknown apps"

Android only installs apps from places you've allowed. You only need to do this once per app you install from (your browser or My Files).

**When the pop-up appears during install:**

1. Tap **Settings** on the pop-up.
2. Turn on **Allow from this source**.
3. Press back. The install screen comes back.

**Or set it up beforehand (Samsung):**

1. Open **Settings → Security and privacy → More security settings → Install unknown apps**.
   (On some phones: **Settings → Apps → ⋮ menu → Special access → Install unknown apps**.)
2. Tap **Chrome** (or **Samsung Internet**, or **My Files**).
3. Turn on **Allow from this source**.

You can turn it off again after installing if you like.

## 3. Install a test build

Every time new code is pushed, GitHub builds a test version of UniFetcher. Test builds have a separate app ID, so they install as **"UniFetcher Debug"** next to the normal app and don't touch its data.

1. Sign in to github.com on your phone (test builds can only be downloaded when signed in).
2. Open **https://github.com/Obamna1234/UniFetcher/actions**.
3. Tap the newest run named **Build** that has a **green tick ✅**.
4. Scroll down to **Artifacts** and tap the file ending in **`-arm64-v8a.apk`** (or **`-universal.apk`** for other phones).
5. When it has downloaded, tap **Open** (or find it in **My Files → Downloads**), then **Install**.

> Until the signing key is set up ([section 7](#7-set-up-the-signing-key-one-time)), each test build is signed differently. To install a newer test build, first uninstall the old "UniFetcher Debug" (long-press its icon → **Uninstall**). After the key is set up, newer test builds install straight over older ones.

## 4. Update UniFetcher

**From inside the app:** UniFetcher checks this repository's Releases page for updates (Settings → About → Auto update). When an update is found, tap **Update**, then **Install**.

**By hand:** follow [section 1](#1-install-unifetch-from-releases) again with the newer APK. Android installs it over the old version and **keeps all your data**, as long as it's an official release from this repository.

## 5. If an update fails to install

| What you see | What to do |
|---|---|
| **"App not installed"** or **"conflicts with an existing package"** | The installed copy was signed with a different key (for example an old test build, or a copy built somewhere else). Uninstall UniFetcher, then install the new APK. ⚠️ Uninstalling deletes UniFetcher's settings and history; downloaded videos in your Downloads folder stay. |
| **"App not installed"** and it's the same release you already have, or older | Android won't install an older or identical version over a newer one. Download the latest release instead. |
| **"There was a problem parsing the package"** | The download was incomplete or you picked a file for a different phone type. Delete it, download again, and try the **universal** APK. |
| **Nothing happens / install button greyed out** | Check [section 2](#2-allow-install-unknown-apps), and make sure you have at least 500 MB free storage. |
| **Play Protect blocked it** | Tap **More details → Install anyway**. |

Still stuck? [Report a bug](#6-copy-an-error-log-and-report-a-bug) and say which step failed.

## 6. Copy an error log and report a bug

**Copy the log in UniFetcher:**

- **A download failed:** tap the failed download in the list and choose **Copy report**.
- **The app crashed:** a crash screen appears. Tap **Copy and exit**.
- **Later, or for anything else:** go to **Settings → Troubleshooting → Activity and crash log** and tap
  **Copy everything**. It lists what UniFetcher did and the last 3 crashes. It stays on your phone, shows
  site names only (never full links, titles or cookies), records nothing in Incognito, and **Clear** or
  Quick wipe deletes it. You can switch it off on the same screen.
- **Your phone details:** go to **Settings → About** and tap **Version**. Your app version and phone info are copied.
- **Need a screenshot?** UniFetcher blocks screenshots by default. Turn off **Settings → Privacy & security → Hide from recent apps and screenshots** while you take it, then turn it back on.

**Report it on GitHub:**

1. Open **https://github.com/Obamna1234/UniFetcher/issues** (sign in first).
2. Tap **New issue → Bug report**.
3. Describe what you did and what went wrong.
4. In **Error log**, long-press and **Paste** what you copied.
5. ⚠️ Before submitting, delete anything private: cookies, passwords, or links to private videos. Issues on this repository are public.
6. Tap **Submit new issue**.

## 7. Set up the signing key (one time)

Release APKs must be "signed" with a private key so Android knows updates really come from you.

The keys are stored in GitHub as **environment secrets** in a locked environment called **release**: hidden values that only release builds of version tags (and main's smoke test) can use. Test builds of other branches and pull requests never get them. Nobody, not even you, can read a secret back, and keys are never saved in the code.

**One key, the new one (since November 2026).** The original key was exposed on 1 Nov 2026 and retired. Releases are signed only with the new key, `unifetcher-2026`. Phones that had a version signed with the old key need to **uninstall UniFetcher once and install the new version** (settings and history on that phone are lost). Fresh installs, including Android 7 and 8, just work.

| Name | Value |
|---|---|
| `UNIFETCH_NEW_KEYSTORE_BASE64` | the whole contents of `UNIFETCH_NEW_KEYSTORE_BASE64.txt` |
| `UNIFETCH_NEW_KEY_ALIAS` | `unifetcher-2026` |
| `UNIFETCH_NEW_KEYSTORE_PASSWORD` | the password in `NEW_SIGNING_KEY_SECRETS.txt` (the key's own password is the same) |

If the old `UNIFETCH_KEYSTORE_*` / `UNIFETCH_KEY_*` secrets still exist they're ignored (delete them). Only if you set a repository variable `ROTATE_FROM_OLD_KEY` = `true` are releases signed with the old key and *rotated* to the new one (`.github/scripts/sign-rotated.sh`), which keeps the old key trusted on Android 7 and 8. With only the `NEW` ones, the new key is used directly (`.github/scripts/choose-signing-key.sh`).

**Where they go:** **Settings → Environments → release → Environment secrets → Add environment secret**. The **release** environment's **Deployment branches and tags** setting should be **Selected branches and tags**, allowing the branch `main` and tags `v*`.

**Back up both keystores and their passwords** somewhere private and safe, such as a password manager. If they're lost, future versions can't update the installed app.

⚠️ Never put a keystore or password in the code, an issue, a workflow artifact or any public place.

## 8. Release a new version

Pushing a **version tag** tells GitHub to build signed APKs and publish them on the Releases page with automatic release notes. The tag also sets the app's version number, so there's nothing else to edit.

Version tags look like **`v1.2.3`**: raise the last number for fixes, the middle number for new features. For a test release, add `-beta.1` (e.g. `v1.3.0-beta.1`); it's marked as a pre-release.

**Do it on github.com:**

1. Make sure the newest **Build** run on the [Actions page](https://github.com/Obamna1234/UniFetcher/actions) has a green tick ✅, and the signing key is set up ([section 7](#7-set-up-the-signing-key-one-time)).
2. Open **https://github.com/Obamna1234/UniFetcher/releases/new**
3. Tap **Choose a tag**, type the new version (e.g. `v0.1.0`) and tap **Create new tag: v0.1.0 on publish**. Leave the target as **main**.
4. Type anything in the title (it will be replaced) and tap **Publish release**.
5. Open the [Actions page](https://github.com/Obamna1234/UniFetcher/actions). A run named **Release** starts. It takes about 10–20 minutes.
6. When it shows a green tick ✅, the APKs appear on the release automatically, ready to install ([section 1](#1-install-unifetch-from-releases)).

**Or let Claude release it.** Change the text in the **RELEASE_REQUEST** file to the new version (e.g. `v0.1.11`) on the main branch. The **Release request** workflow waits for that commit's build and tests to pass, then creates the tag and releases Android and Windows, the same as above. If a check fails, nothing is released. Asking Claude to "release it" does exactly this.

> Publishing the release on github.com creates the tag, which starts the Release build. The build then fills in the APKs and notes on that same release.

**If the Release run fails (red ✗):** tap it to see which step failed. "Missing GitHub Secrets" means [section 7](#7-set-up-the-signing-key-one-time) isn't finished. Fix it, delete the release *and* its tag (on the [Tags page](https://github.com/Obamna1234/UniFetcher/tags)), and try again.

## 9. App lock and privacy settings

Everything here is in **Settings → Privacy & security**.

**Turn on the app lock**

1. Turn on **App lock**.
2. Choose **PIN** or **Pattern**, enter it, then enter it again to confirm.
3. Optional: turn on **Unlock with fingerprint** and touch the sensor once to confirm it works.
4. Optional: tap **Lock after leaving the app** to choose how long UniFetcher can be in the background before it asks again.

⚠️ **If you forget your PIN or pattern**, there is no reset. The only way back in is to clear UniFetcher's storage (phone **Settings → Apps → UniFetcher → Storage → Clear storage**). That erases UniFetcher's history and settings, but your downloaded videos stay where they are.

**Other settings**

- **Hide from recent apps and screenshots** (on by default): UniFetcher shows as a blank card in the app switcher and can't be screenshotted.
- **Discreet notifications:** notifications only say "UniFetcher", with no video titles or links, and don't show on the lock screen. To turn download notifications off completely, use **Settings → General → Download notification**.
- **Quick wipe:** clears download history, saved cookies and logins, built-in browser data, cached thumbnails and temporary files. Your downloaded files, settings and app lock are kept. It won't run while downloads are in progress.

## 10. Saving to an SD card or USB drive, and temporary files

**Where temporary files go.** While a video downloads, its unfinished video and audio pieces (and then the step that joins them) are kept in a temporary folder. A long video can need several GB. Each download has its own folder, which is deleted when the download finishes or when you remove it from the list. A stopped download keeps its pieces so it can carry on later, even after a restart.

| Setting | Temporary files go to |
|---|---|
| **Same as download folder** (default) | Phone downloads: **Internal storage → Download → UniFetcher → tmp**. SD card / USB drive downloads: UniFetcher's own folder on that drive (`Android/data/com.unifetch.app/files/tmp`) |
| **Internal storage** | **Internal storage → Download → UniFetcher → tmp** |
| **SD card or USB drive** | UniFetcher's own folder on the card or drive. Only offered when one is plugged in |

Change it in **Settings → Download directory → Temporary files location**, which also shows the free space for each choice.

- UniFetcher's own folder on a card or drive needs **no extra permission**. Android deletes it if you uninstall UniFetcher, which is fine for temporary files.
- If temporary files are on a different storage from the download folder, each finished video is moved across. That takes a little longer and briefly needs space on both.

**Save downloads to an SD card or USB drive**

1. Plug in the card or drive (for USB, through a USB-C adapter) and check it shows in your file manager. Use **exFAT** for drives: FAT32 can't hold files over 4 GB.
2. In UniFetcher, go to **Settings → Download directory → SD card or USB drive folder**.
3. Open the drive in the picker, choose or create a folder, then tap **Use this folder → Allow**. The switch turns on.
4. Check **Temporary files location**. If it says the phone doesn't let UniFetcher keep temporary files on the drive (some phones, such as some Xiaomi models with USB drives), choose **Internal storage**. Finished videos still go to the drive, but each one needs room on the phone while it downloads.

**When downloads pause**

UniFetcher pauses the queue instead of letting downloads fail, shows a banner and notification, and carries on by itself once it's fixed:

- **Storage almost full:** less free space than your limit where temporary files go. Free up space, or change **Pause downloads when free space is below** (2 GB, 1 GB, 500 MB or Off).
- **SD card or USB drive removed:** plug it back in.
- **Choose where temporary files go:** see step 4 above.

A single video that's too big for the free space fails with a message saying how much it needs. Free space (or change the location), then tap **Retry**. If the drive was unplugged as a video finished, the video is kept safely in the temporary folder: plug the drive back in and tap **Retry** to copy it across.

## 11. Cookies, sessions and why a download failed

**Automatic site sessions (on by default).** Some sites only let a real browser download their videos. When a site refuses a download (errors like "HTTP Error 403" or "410"), UniFetcher quietly opens that link in a hidden built-in browser, lets the site set its cookies, and tries once more. Sites that needed this are remembered, so their later downloads use the session straight away. While a download uses cookies, its progress shows a 🍪.

- You don't need to add cookies by hand anymore. If you have, and they stop working, UniFetcher tries an automatic session once.
- Logins and "verify you are human" checks are **never** done for you.
- See or delete saved sessions: **Settings → Network → Sites with saved sessions** (**Forget** one site, or **Forget all**). Turn the feature off with **Automatic site sessions**.
- Cookies stay on your phone. Quick wipe deletes them.

**"Action needed": human checks and logins.** If a site wants you to tick "I'm not a robot", solve a CAPTCHA or log in, its videos move to the **Action needed** tab on the download screen (you also get one notification). Everything else keeps downloading.

1. Open the **Action needed** tab. Each site shows how many videos are waiting.
2. Tap **Open** next to a site. It opens in UniFetcher's built-in browser.
3. Pass the check (or log in), then tap **Done**. That site's videos retry by themselves.

Nothing expires while videos wait there, even for days or after the app is closed: UniFetcher keeps only the page links, and the session is made fresh when you tap Done. UniFetcher never solves these checks for you.

**Colour code on the download list.** Download cards have a coloured border so you can see what's going on at a glance (also in the app: **⋮ → What the colours mean**):

- **Orange:** needs your action (a site check or login). See "Action needed" above.
- **Red:** failed and can't be downloaded. The card says why (see the table below).
- **Grey:** you cancelled it.
- **No border:** downloading, waiting or finished.

**Why a download failed.** A failed download shows one reason:

| Reason | What it means | What to try |
|---|---|---|
| Site not supported | yt-dlp can't read this site (or the site just changed). Cookies won't help | Wait for a yt-dlp update (automatic) |
| Blocked by site security | A CAPTCHA, bot check or too many requests | Open the site in a browser and pass the check, try another VPN server, or try later |
| Session rejected | A browser session was tried and refreshed, and the site still refused | The site may block VPNs or this kind of app. Try another VPN server |
| Needs login | The video needs an account | Log in on the cookies screen (Settings → Network → Cookies), then Retry |
| Video unavailable | Removed, private or blocked in your region | Nothing to fix. Check it plays in a browser |
| DRM: not supported | The video is copy-protected | UniFetcher doesn't support DRM |
| Network problem | The connection dropped or timed out | Check your connection or VPN, then Retry |
| Not enough space | Not enough room for temporary files | See section 10 |

**Copy diagnostic.** Tap a failed download and choose **Copy diagnostic**. It copies the reason, whether cookies were used, the steps UniFetcher tried, and yt-dlp's error, with cookie values and link tokens removed, ready to paste into a bug report.

## 12. Pages with more than one video (preview clips)

Some video pages also play short, silent preview clips. Before a download starts, the download screen asks **If the page has more than one video**:

- **Main video only** (default): downloads just the video the link is for. Preview clips and images are skipped.
- **Everything on the page**: the main video goes to your usual folder, and the rest is sorted into folders next to it:
  - **UniFetcher short videos**: clips of 60 seconds or less, and any clip without sound (animated "GIF" previews are usually saved by sites as small silent videos)
  - **UniFetcher other videos**: longer extra videos
  - **UniFetcher images**: pictures and real .gif files

Your choice is remembered for next time and also applies to bulk imports and quick downloads. Only the main video is added to the download history. Real playlists and channels aren't affected by this setting.

## 13. Sites that are hard to download from

UniFetcher uses yt-dlp, which knows about 1,800 sites and updates itself. For other sites:

- **Video finder** (Settings → Network, on by default). If yt-dlp can't read a page, UniFetcher opens it in its hidden built-in browser for up to about 45 seconds, notes the video stream the page's own player loads, and downloads that. Preview clips and adverts are avoided.
- If no video shows up, the download goes to **Action needed** with **"Video not found: open the page and press play"**:
  1. Tap the orange **Action needed** tab, then **Open** next to the site.
  2. Press play on the video (pass a check or log in first if the page asks).
  3. When **"Video found ✓"** appears at the top, tap **Done**. The download starts with the video you played.
- **Retries:** slow or unreliable sites get more attempts, with a growing pause between them. After a network failure, UniFetcher waits 20 seconds and tries once more in smaller pieces, carrying on where it stopped.
- **What can't be downloaded:** copy-protected (DRM) videos, and members-only videos without a membership. Nothing is clicked, solved or bypassed for you.
- If a site still fails, tap the failed download → **Copy diagnostic**, and include it when you report the problem. It lists every step UniFetcher tried.

## 14. Using a VPN

UniFetcher doesn't touch your VPN. Everything it does (downloads, the built-in browser, updates) uses your phone's normal connection, so when your VPN is on, it goes through the VPN.

- **VPN on / off** chip on the downloads screen, and **Settings → Network → VPN**. This comes from Android's own network information; nothing is contacted.
- **Pause downloads when no VPN is active** (off by default): if the VPN drops, UniFetcher stops its downloads straight away and carries on when the VPN is back.
- **Test VPN**: shows the IP address and country websites see from UniFetcher. Check it's your VPN server's location, not your real one. It asks am.i.mullvad.net, only when you tap it.

**Phone-wide kill switch (recommended).** Android itself can block all internet when the VPN drops, which is stronger than any app setting:

1. In your VPN app (e.g. PIA), open **Per App Settings** (or "split tunnelling") and make sure UniFetcher is **not** excluded.
2. Samsung: **Settings → Connections → More connection settings → VPN**. Xiaomi/Redmi: **Settings → Connection & sharing → VPN**.
3. Tap the ⚙ next to your VPN and turn on **Always-on VPN** and **Block connections without VPN**.

## 15. Preview a video before downloading, and opening links from other apps

**Preview**

1. Paste or share a link to UniFetcher as usual.
2. On the download screen, tap **Preview**. The video plays straight from the site.
3. Tap **Download** in the player if you want to keep it, or the **X** to close.

- Nothing is saved while you watch: no file, no cache, no history.
- UniFetcher doesn't track you, but the site you watch still sees a request from your internet address.
  Use your VPN (section 14) to hide it.
- It works without an Instagram or Facebook account for **public** posts only. Private accounts, stories
  and posts a site hides from logged-out visitors show **Needs login**. Sites can change this at any time.
- "Can't preview this one, but you can download it" means the site sends the video in a form the player
  can't stream. Downloading still works.

**Open a link from another app**

- **Most reliable:** in the other app, tap **Share → UniFetcher**.
- **Open with:** when you tap a link and Android shows an "Open with" list, pick **UniFetcher**. Recent
  Android versions often open web links in your browser without asking; use Share in that case.
- Either way UniFetcher only shows the Preview / Download screen. Nothing downloads by itself.

## 16. Importing a list of links from a file

1. Save your links in a note, a text file or a web page (you can paste them with other text around them).
2. In UniFetcher, tap **+** (new task), then **Import from file**.
3. Pick one or more files. Files on the SD card or in cloud apps that show up in the picker work too.
4. UniFetcher shows how many links it found and how many repeats it removed. Untick any you don't want and tap **Proceed**.

- It reads what is **inside** the file, not its name. PDF files and Word files can't be read yet: copy the
  links out as text, or save the page as HTML.
- Links with a password in them, and links to your own phone or home network, are ignored.
- Nothing is sent anywhere; the file is only read, never changed or deleted.

## 17. Saved links and many links at once

1. Tap **+**, then the **Saved links** chip.
2. Tick the links you want, or tick **Select all**. The count shows how many are ticked.
3. **Remove selected** deletes the ticked ones (it asks first). You can also swipe a single link to the left.
4. Tap **Continue**. One link opens the normal screen. Several open the "same settings for all" screen.
5. To give some links their own settings, tap **Choose links to edit one by one**, tick them, tap **Done**,
   then **Download**. The others start downloading with the shared settings and your picks come up one at a time.
