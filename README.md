# SimpMusic (Modified) 2.9.0 — Android, Android TV, Windows & Linux

> **Unofficial Modified Version & Credits**  
> This is an **unofficial modified build** created and maintained by **bartix643** (https://github.com/Bartix64312).  
> It is **based on the original open-source projects**:
> - **SimpMusic** by **`maxrave-dev`** — https://github.com/maxrave-dev/SimpMusic
> - **SimpMusic `core`** by **`maxrave-dev`** — https://github.com/maxrave-dev/core
>
> All credit for the original application, architecture, and base features belongs to **`maxrave-dev`**.  
> This fork is **not affiliated with or endorsed by the original author**. Distributed under the **GNU General Public License v3.0 (GPL-3.0)** — the same license as the original repository (see [`LICENSE`](./LICENSE)).

> **Privacy & Security:** Every build in this release is **100% clean** — no bundled accounts, cookies, IP addresses, device names, or API keys are included. All logins and AI translation API keys are entered locally by the user.

---

## 📦 Downloads

| File | Platform / Device | Architecture | Size |
| --- | --- | --- | --- |
| `SimpMusic-Smartphone-2.9.0-arm64-v8a.apk` | Android Smartphones | `arm64-v8a` | 29.94 MB |
| `SimpMusic-TV-2.9.0-armeabi-v7a.apk` | Android TV / Google TV / TV Stick | `armeabi-v7a` | 29.90 MB |
| `SimpMusic-Universal-2.9.0.apk` | Android + Android TV (universal) | `armeabi-v7a` + `arm64-v8a` | 56.63 MB |
| `SimpMusic-Windows-2.9.0-x64.zip` | Windows 10/11 (portable) | `x64` (`SimpMusic.exe` + `JRE 21` + `libmpv-2.dll`) | 225.01 MB |
| `SimpMusic-Linux-2.9.0-amd64.deb` | Debian / Ubuntu / Mint / Pop!_OS | `amd64` (`.deb` installer) | 170.43 MB |
| `SimpMusic-Linux-2.9.0-x64.tar.gz` | Linux (any distro, portable) | `x64` (`JRE 21` + `libmpv.so.2` + `libskiko`) | 196.23 MB |

File integrity checksums: `SHA256SUMS.txt`.

> **iOS:** No `.ipa` build is currently available — building for iOS requires macOS with Xcode plus completing the `iosMain` targets and `iosApp` project.

---

## ✨ Key Changes & Features

- **Unified TV & Phone Project:** Single app package with no duplicate launcher icons, plus matching 16:9 banners for all 5 Android TV icon styles.
- **Full Android TV D-pad Navigation:** Crisp pink `#FF4081` focus ring (automatically hidden on touch input on phones), fullscreen landscape mode on TV, edge-to-edge layout with `WindowInsets` and `PredictiveBackHandler` on phones.
- **Spotify-Style FIFO Queue:** *Add to queue* inserts tracks in exact order (`A → B → C`) **right after manually queued tracks and before auto-generated Radio/Mix tracks at the bottom**; *Play next* inserts immediately after the current track.
- **`Usuń radio/mix` (Remove Radio/Mix) in Settings:** Available under **Settings → Playback** alongside the **Endless queue** switch — one tap disables auto-queue and clears auto-added tracks at the bottom while keeping the current track and everything you queued manually.
- **1-Tap Add to Queue from Search (D-pad Friendly):** Queue button and `⋮` menu directly inside **typing suggestions** and **search results** — separated as distinct D-pad focus targets (`Track → Queue → ⋮`) without having to open the artist page.
- **Lyrics Controls & Lock Screen Lyrics (Phone):** Built-in `Play/Pause` and `±10 s` controls inside the Lyrics view. Under **Settings → Lyrics → Lock screen lyrics** (phone only), choose between:
  1. *On playback card (below title)* — synced line replaces the subtitle/title on the media card,
  2. *Instead of album art (title at bottom)* — renders the active synced line as a `512×512` JPEG over the blurred, darkened album cover while keeping the real song title and artist untouched at the bottom,
  3. *Off* — standard album cover and title.
- **Android TV QR Login:** Log in to YouTube Music, Spotify, and Last.fm by scanning a QR code with your phone (with browser fallback).
- **Multi-Device Library Sync:** Sync between phone, Android TV, Windows, and Linux — pair multiple host devices at once (`+ Add another device (QR)` and `Sync all`).
- **Encrypted Account & AI Key Transfer (AES-256-GCM):** Securely pull **YouTube Music, Spotify, Last.fm, Discord (+ Rich Presence)**, and your **AI API key / translation settings** across paired devices.
- **LAN Playback Handoff, Remote Queue & Volume (`LanHandoff`, port `48522`):**
  - See what is playing on other devices (*"Playing on `<device>`"* banner), control playback remotely, and hand off tracks directly in-process without launching a duplicate window.
  - **Remote Add to Queue (`POST /v1/queue`):** From the `⋮` song menu or the Cast/audio output sheet on your phone, send any track straight into the TV's or PC's FIFO queue without interrupting what is currently playing there (if the receiver's queue is empty, it starts playing immediately).
  - **Remote Queue Viewer/Editor & Volume (`GET /v1/queue`, `POST /v1/queue/{remove,move,play}`, `GET/POST /v1/volume`):** Open the queue & volume sheet from the *"Playing on `<device>`"* banner or the Cast sheet to adjust TV/PC volume (`0–100%`), jump to a track, reorder, or remove items from the couch.
  - **Optional LAN Control PIN:** Off by default on home Wi-Fi; enable under **Settings → Playback** (e.g. for dorms/hotels). Enforced with constant-time `MessageDigest.isEqual` and a 60 s lockout after 5 failed attempts.
- **Party / Jam Session Mode (QR, port `48525`):** Launch from **Settings → Playback** on Android TV/phone — friends scan the QR code with any phone camera (no app install required), search YouTube Music, and queue songs onto the host with a **5 songs / 5 min per-IP limit**.
- **Android TV Ambient Screensaver:** Activates after 90 s of idle time while playing on TV (toggleable in **Settings → Playback**), displaying a clock, blurred cover backdrop, cover art, title/artist, active synced lyric line, and progress bar with gentle OLED pixel-shift drift.
- **Android TV Voice Search:** Microphone button beside the search bar on Android TV backed by `RecognizerIntent`.
- **Discord Token Sanitization & UX:** Strips quotes, `Bearer ` prefix, and whitespace when saving/syncing Discord tokens, and shows a clear status when Rich Presence is enabled without a valid token.
- **OWASP Mobile Top 10:2024 Hardening:**
  - **Android Keystore AES-256-GCM (`SecretBox`):** Encrypts stored YouTube cookies, Spotify `sp_dc` / personal token, Gemini AI key, Discord token/session, Last.fm session key, and Library Sync pairing keys at rest on Android/TV (backward-compatible with legacy plaintext values).
  - **Network & server hardening:** LAN-only IP enforcement, browser CSRF (`Origin` header) rejection, strict `videoId` regex & payload/rate limits on `LanHandoff`, no wildcard CORS on `TvQrLogin`/`TvPairHelper`/`JamSession`, constant-time token checks with 60 s lockout, safe `JSONObject` serialization, `Cache-Control: no-store` / `X-Content-Type-Options: nosniff` / `X-Frame-Options: DENY`.
  - **Platform hardening:** `android:allowBackup="false"` + `full_backup_content.xml` (Android 8–11), `http://` → `https://` upgrades for external APIs/thumbnails, R8 stripping of `Log.v`/`d`/`i` in release builds.
- **AI Lyrics Translation:** Updated default Gemini model **`gemini-3.1-flash-lite`**, automatic stripping of whitespace/newlines from pasted API keys, and automatic AI fallback after community lyrics `404`.
- **Own Updater, CI & Dependabot:** In-app update checker points to `Bartix64312/SimpMusic-Modified/releases/latest`, plus `.github/workflows/build-modified-release.yml` and `.github/dependabot.yml`.
- **Android 17 (SDK 37) Stability Fix:** Fixed `PendingIntent` crash in `SimpleMediaService`.
- **Linux Native Library Fix:** Removed `LD_LIBRARY_PATH` shadowing and bundled core OS libraries (`libsystemd.so.0`, `libdbus-1.so.3`, `libcap.so.2`, `libapparmor.so.1`, `libbz2.so.1.0`, `libzstd.so.1`, `liblz4.so.1`, `libgcrypt.so.20`, `libbsd.so.0`, `libmd.so.0`, `libcrypto.so.3`, `libssl.so.3`) from `resources/lib/` so `libnucleus_notification_linux.so` and `libmpv.so.2` cleanly use the host system libraries (fixing the `LIBSYSTEMD_251 not found` crash).

---

## 🛠️ Installation Guide

### 1. Android (Phone)
1. Download `SimpMusic-Smartphone-2.9.0-arm64-v8a.apk` (or `SimpMusic-Universal-2.9.0.apk`).
2. Open the APK and allow installation from unknown sources if prompted.
3. Install and launch.
   - Updates install cleanly over previous versions signed with the same key without losing data.
   - Requirements: Android 8.0+ (`minSdk=26`, `targetSdk=36`).

### 2. Android TV / Google TV / TV Stick
Download `SimpMusic-TV-2.9.0-armeabi-v7a.apk` (newer 64-bit boxes can also use `SimpMusic-Universal-2.9.0.apk`).

**Option A — Directly on the TV (easiest):**
- Transfer the `.apk` using **Send Files to TV**, **LocalSend**, **Downloader**, or a USB drive, then open and install it with a file manager.

**Option B — Via ADB from a computer:**
```powershell
# Windows (PowerShell)
adb connect YOUR_TV_IP:5555
adb push "SimpMusic-TV-2.9.0-armeabi-v7a.apk" /data/local/tmp/simpmusic.apk
adb shell pm install -r -d /data/local/tmp/simpmusic.apk
adb shell rm -f /data/local/tmp/simpmusic.apk
```
*(Replace `YOUR_TV_IP` with your TV's Wi-Fi IP address.)*

> **Projectivy Launcher tip:** After changing the app icon style inside SimpMusic settings, the launcher may briefly cache the old tile — restart the launcher or reboot the TV.

### 3. Android Auto
Android Auto support (`MediaLibraryService` + `Car App Library` screens) is already built in. Because this APK is sideloaded:
1. On your phone, go to **Settings → search for "Android Auto"**.
2. Scroll down and tap **Version** **10 times** to enable **Developer mode**.
3. Open **⋮ → Developer settings** and enable **Unknown sources**.
4. Under **Customize launcher**, make sure **SimpMusic** is checked.
5. Reconnect your phone to the car (or reboot).

*(Note: template car screens require a recent Android Auto release — `minCarApiLevel="8"`.)*

### 4. Windows 10 / 11 (Portable)
The Windows archive bundles **Java 21** and **`libmpv-2.dll`** — no extra runtime required.

**Extract and launch (PowerShell):**
```powershell
Expand-Archive -Path "SimpMusic-Windows-2.9.0-x64.zip" -DestinationPath "C:\SimpMusic" -Force
& "C:\SimpMusic\SimpMusic\SimpMusic.exe"
```

**Open firewall ports (required for Library Sync & `LanHandoff`):**
Make sure your home Wi-Fi profile is set to **`Private`** (Windows blocks inbound LAN traffic on `Public` networks):
```powershell
# Run PowerShell as Administrator
Set-NetConnectionProfile -InterfaceAlias "Wi-Fi" -NetworkCategory Private
New-NetFirewallRule -DisplayName "SimpMusic Sync TCP" -Direction Inbound -Action Allow -Protocol TCP -LocalPort 48517,48522,48525 -Profile Private
New-NetFirewallRule -DisplayName "SimpMusic Sync UDP" -Direction Inbound -Action Allow -Protocol UDP -LocalPort 48517,48522 -Profile Private
```
*(Port `48517` = Library Sync; port `48522` = `LanHandoff` playback banner, handoff, remote queue & volume; port `48525` = Party/Jam Session QR web UI.)*

### 5. Linux (x64 / amd64)
Packages include bundled **Eclipse Temurin JRE 21**, **`libskiko-linux-x64.so`**, and **`libmpv.so.2`** (core OS libraries are resolved from your host system).

**Debian / Ubuntu / Linux Mint / Pop!_OS (`.deb`):**
```bash
sudo apt install --reinstall ./SimpMusic-Linux-2.9.0-amd64.deb
simpmusic
```
*(Run as a regular user, not `sudo`/`root`. Also adds a **SimpMusic** entry to your application menu.)*

**Any other distro (portable `.tar.gz`):**
```bash
tar -xzf SimpMusic-Linux-2.9.0-x64.tar.gz
./SimpMusic/SimpMusic
```

**If a minimal system is missing audio/GUI libraries:**
```bash
sudo apt install libasound2 libfribidi0 libharfbuzz0b libfontconfig1 libfreetype6 libx11-xcb1 libx11-6 libxcb1 libgpg-error0
```
*(If using `ufw`: `sudo ufw allow 48517 && sudo ufw allow 48522`.)*

---

## 🤖 AI Lyrics Translation Setup (API Key)

SimpMusic first checks free community translations (`api-lyrics.simpmusic.org`, no key needed). If a track returns `404`, it automatically falls back to **AI translation**.

### Step 1 — Create a Google Gemini API Key (free tier)
1. Visit **https://aistudio.google.com/** and sign in with Google.
2. Click **Get API key → Create API key**.
3. Copy your key (never commit or share it publicly).

### Step 2 — Configure SimpMusic
Open **Settings** on your device:
1. **Translation language** → e.g. `en`, `pl`, `de`, `es`
2. **AI provider** → **`Gemini`** *(Google)*
3. **Your AI API key** → paste the key *(whitespace and line breaks are stripped automatically)*
4. **Custom AI model ID** → **leave blank** *(defaults to fast, reliable `gemini-3.1-flash-lite`)*
5. Turn on **Use AI lyrics translation**

> **Why `gemini-3.1-flash-lite`?** Older defaults (`gemini-2.0-flash`, `gemini-2.5-flash`) return `HTTP 404` for new API keys. `gemini-3.1-flash-lite` works reliably with SimpMusic's JSON schema.

### Entering the Key Easily on Android TV
- **Option 1:** Use the **Google TV** phone app remote keyboard to paste directly from your phone clipboard.
- **Option 2:** Enter it on one paired device (phone or PC) and transfer it securely via **Settings → Library sync → Pull accounts** (AES-256-GCM encrypted).

### Other Supported AI Providers
**OpenAI** (`gpt-4o`), **OpenRouter**, **Groq**, **DeepSeek**, **Mistral**, **xAI**, **Anthropic**, **Together**, **Fireworks**, **Cerebras**, and **Custom OpenAI** (custom base URL & headers, e.g. local **Ollama**).

---

## 🔄 Multi-Device Login & Library Sync

All devices must be on the **same Wi-Fi / LAN**.

1. On **TV / Windows / Linux**, open **Settings → Library sync** to display the pairing QR code.
2. On your **phone**, open **Settings → Library sync** and scan the QR code.
3. To pair additional devices (e.g. both TV and PC), tap **`+ Add another device (QR)`** — existing pairings are preserved.
4. Each paired card provides **Sync**, **Pull accounts** (AES-256-GCM encrypted transfer of YouTube Music, Spotify, Last.fm, Discord + Rich Presence, and AI API key/settings), and **Remove**.
5. Use **`Sync all (N)`** to sync every paired device in sequence.

> **Desktop login note (no WebView on Windows/Linux):** Log in on your **phone** first, then transfer YouTube Music, Spotify, Last.fm, and Discord sessions to your PC using **Library sync**.

---

## 📡 LAN Handoff & Remote Queue

1. Open **Now Playing** (works in *Apple Music, Spotify, M3 Expressive,* and *SoundCloud* styles) and tap the **Cast / Audio Output** icon.
   - Tap a discovered **SimpMusic** device to move playback directly to it at the current timestamp (pausing locally).
   - Tap the **Queue** icon next to a device to add the current song to its FIFO queue **without interrupting playback there**.
2. From any song's **`⋮` menu**, use **Add to queue on: `<device>`** (or the expandable device list when multiple devices are online).
3. While another device plays, a **"Playing on `<device>`"** banner appears with **Play/Pause**, **Next**, **×**, and one-tap takeover.

---

## ❓ Troubleshooting (FAQ)

- **No audio on TV while viewing with `scrcpy`:** `scrcpy` captures audio via `remote_submix` by default. Launch it with `scrcpy --no-audio` (or `scrcpy --audio-dup` on Android 13/14+ to hear audio on both).
- **"Playing on `<PC>`" banner not showing on phone:** Make sure the track is actively playing (not paused), Windows Wi-Fi is set to **`Private`**, and TCP/UDP ports `48517` & `48522` are allowed in the firewall.
- **`A migration from 29 to 28 was required but not found`:** An older v28 build was opened on a v29 database. Reinstall the latest build from this release (data is preserved).
- **Discord Rich Presence not connecting (`4004`):** The saved Discord user token is empty, expired, or revoked (this build does not ship a `DISCORD_CLIENT_ID` OAuth app; it uses `kizzy` token auth). Log out and sign in to Discord again on your phone, verify *Share activity* is enabled in Discord settings, then sync to your PC via `Library sync`.
- **APK signing notice:** APKs in this release are signed with the maintainer's dedicated RSA-4096 release key (`CN=bartix643, OU=SimpMusic-Modified, O=Bartix64312, C=PL`, SHA-256: `a19fa452e7f10b76f383c7b40d071fb75c97ba21c0f5880692abec1dcd9a013c`). If you are upgrading from an earlier `debug.keystore`-signed build, back up your data first (Settings → Backup or Library Sync), uninstall the old APK once, install the new one, and restore your backup. Future updates signed with this key will install seamlessly in-place.
- **Verify checksums:**
  ```bash
  sha256sum -c SHA256SUMS.txt
  ```
