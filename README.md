<div align="center">
 
<p><b>🇬🇧 English</b> &nbsp;|&nbsp; <a href="README.id.md">🇮🇩 Bahasa Indonesia</a></p>
 
<img src="docs/Square284x284Logo.png" width="116" height="116" alt="Sela Logo" />
 
# Sela
 
**A modern music player for Desktop (Windows) & Native Android by PGM Community.**
 
YouTube Music streaming, optional YouTube Music account login with algorithm-based recommendations & automatic sync, multi-source Lossless audio upgrades (**FLAC / ALAC / Internet Archive / JioSaavn 320 kbps / Audius 320 kbps / Navidrome / Jellyfin**), word-by-word synced lyrics with an in-tab zoom mode, Dynamic Island, **Listen Together** across networks via Cloudflare Workers, **WASAPI Exclusive (Bit-Perfect)**, Equalizer & DSP, and **Discord Rich Presence**. Built lightweight with **Svelte 5 + Tauri 2 + Rust** (Desktop) and **Jetpack Compose + Media3 ExoPlayer + Rust Core** (Native Android).
 
<p>
  <img src="https://img.shields.io/badge/Version-v0.5.0-a8c9f5?style=flat-square&labelColor=1e2024" alt="Version v0.5.0" />
  <img src="https://img.shields.io/badge/Platform-Windows%20x64%20%7C%20Android%20ARM64%20%2F%20ARMv7%20%2F%20Universal-34d399?style=flat-square&labelColor=1e2024" alt="Platform" />
  <img src="https://img.shields.io/badge/Built%20With-Svelte%205%20%E2%80%A2%20Jetpack%20Compose%20%E2%80%A2%20Rust-ff3e00?style=flat-square&labelColor=1e2024" alt="Built With" />
  <img src="https://img.shields.io/badge/License-GPL--3.0-blue?style=flat-square&labelColor=1e2024" alt="License GPL-3.0" />
</p>
 
<p>
  <a href="https://selamusic.my.id/">
    <img src="https://img.shields.io/badge/Download_Sela-selamusic.my.id-2563eb?style=for-the-badge&logo=icloud&logoColor=white" alt="Download Sela" />
  </a>
  &nbsp;
  <a href="https://github.com/muhammadrifaldi65/sela_music_player/releases">
    <img src="https://img.shields.io/badge/GitHub_Releases-v0.5.0-181717?style=for-the-badge&logo=github&logoColor=white" alt="GitHub Releases" />
  </a>
</p>
 
</div>
 
---
 
## Screenshots
 
<div align="center">
  <img src="docs/home.png" alt="Sela Home Screen" width="100%" />
  <p><sub><b>Personal Home</b>: Dynamic greeting based on the time of day &amp; your YouTube Music account name, adaptive recommendations, and smooth swipe navigation.</sub></p>
</div>
 
<table>
  <tr>
    <td width="50%" align="center">
      <img src="docs/fulldflt.png" alt="Now Playing Default" width="100%" /><br />
      <sub><b>Now Playing Full-Bleed</b>: Clean default view with a dynamic blurred background that blends into the album art.</sub>
    </td>
    <td width="50%" align="center">
      <img src="docs/fullvinyl.png" alt="Now Playing Vinyl Mode" width="100%" /><br />
      <sub><b>Now Playing Vinyl Mode</b>: Alternative vinyl record / Vinyl Sleeve view with aesthetic synced lyrics.</sub>
    </td>
  </tr>
  <tr>
    <td width="50%" align="center">
      <img src="docs/idledynmc.png" alt="Dynamic Island Compact" width="100%" /><br />
      <sub><b>Dynamic Island (Idle / Compact)</b>: A compact pill that stays on top of your screen while music plays.</sub>
    </td>
    <td width="50%" align="center">
      <img src="docs/opendynmc.png" alt="Dynamic Island Expanded" width="100%" /><br />
      <sub><b>Dynamic Island (Expanded)</b>: Quick play/pause, track skip, and progress bar controls right from the glass island.</sub>
    </td>
  </tr>
  <tr>
    <td width="50%" align="center">
      <img src="docs/listentgthr.png" alt="Listen Together" width="100%" /><br />
      <sub><b>Listen Together</b>: Real-time music sync across devices &amp; networks, complete with room chat and Discord Party.</sub>
    </td>
    <td width="50%" align="center">
      <img src="docs/auth.png" alt="YouTube Music Account Login" width="100%" /><br />
      <sub><b>YouTube Music Account Integration</b>: Secure login, 1-click account switching, and automatic background sync.</sub>
    </td>
  </tr>
</table>
 
---
 
## What's New in v0.5.0
 
- **Multi-Source Lossless & Hi-Fi Streaming (Auto-Upgrade)**: Keeps your YouTube Music account's recommendation algorithm on Home, while automatically checking & upgrading audio to the best available quality behind the scenes: **Private Server (Navidrome / OpenSubsonic / Jellyfin)** & **FLAC/ALAC Addon Server** → **Internet Archive (FLAC 16/24-bit)** → **JioSaavn (320 kbps AAC)** → **Audius (320 kbps)**, then instant fallback to **YouTube Opus**.
- **Listen Together Cloud via Cloudflare Workers**: Create or join real-time music rooms across different Wi-Fi networks, cities, or mobile data from **both Desktop and Android** using an invite link or room code (`SELA-XXXX`). Includes a listener list, chat + vector icon reactions, and **Discord Party** integration.
- **100% Native Android (Jetpack Compose + Media3 ExoPlayer + Rust Core)**: Full migration from WebView to Native Android with a **Liquid Glass** theme, a glass navigation bar you can slide smoothly with haptics, **Dynamic Island**, persistent audio cache with per-source/codec key separation (fixing the first-track-repeating bug), and 120Hz scroll optimizations.
- **In-Tab Lyrics Zoom Mode**: The separate full-screen lyrics view is replaced by a **zoom** button directly inside the Now Playing **Lyrics** tab. When zoomed, only a cover card + title are shown, with a shrink button and the full lyrics.
- **Clean Flat Playlists**: Removed the card box on each track row in the playlist page so the track list appears inline with thin, clean divider lines.
- **WASAPI Exclusive (Bit-Perfect DAC) & AutoMix**: `libmpv` exclusive output mode for audiophiles with no Windows Mixer resampling, plus a smooth equal-power S-curve transition.
- **Liquid Glass Theme & Animated Album Canvas**: A transparent liquid glass theme with specular highlights on Desktop and Android, plus support for animated album art (*motion artwork*) in Now Playing.
 
---
 
## What's New in v0.4.x
 
- **Full Migration to Svelte 5 (Runes)**: A lighter, more responsive desktop interface with smooth GPU animations and no freezes/Not Responding on Windows.
- **Full YouTube Music Account Client**: Log in via the top-right profile (including a **Switch Google account** button), automatic background sync of Liked Songs & Playlists, two-way Like, native Home/FYP recommendations & Radio from your account, plus a **dynamic time-based greeting** with your account name (Indonesian & English).
- **Dual-Mode MiniPlayer & Dynamic Island**: **Full** mode (artwork + live synced lyrics) and a compact **Compact** mode, always on top of other windows.
- **Discord Rich Presence Customization + Live Preview**: Configure the member list status text, custom app name, rows 1–3 layout, cover + Sela badge, clickable links, action buttons, and privacy mode, with a real-time Discord card preview.
- **GitHub Auto-Update & Native Windows Controls**: Control buttons in the Windows Taskbar preview, prevent the computer from sleeping during playback, auto-pause when another app plays sound, and automatic updates from GitHub Releases.
 
---
 
## Key Features
 
- **YouTube Music Streaming & Search**: Fast search with autocomplete suggestions, local search history, **Channel Uploader** pages, and **Quick Search (`Ctrl+K`)**.
- **Adaptive Home & Server Region**: Logged-out mode includes a server region picker, adaptive *Music Taste*, and *Reset Home*; when logged in to YouTube Music, Home is fully personalized by your account.
- **Offline Mode & Lossless Local Music Folders**: Download songs or entire playlists to play without internet, and scan local folders (**FLAC, WAV, ALAC, MP3, M4A**) with genuine **LOSSLESS** badges and *Direct Bit-Perfect Mode*.
- **Multi-Source Lyrics + Translation & Lyric Cards**: Parallel search across **LRCLIB, LyricsPlus (per-word), Netease, and KuGou**, with ±30-second offset adjustment, **Translation / Romaji**, **Lyrics Zoom Mode**, and **1080×1350 PNG Lyric Card** export.
- **YouTube Comments, Karaoke Video Screen & Focus Mode**: Read & post YouTube comments directly from Now Playing, karaoke video with **Vocal Remover**, **Pitch Transpose (±6 semitones)**, **A–B Loop**, and **Focus / Driving Mode**.
- **6-Band Equalizer, Reverb & Hi-Res Studio Engine**: Smooth EQ presets (*Flat, Bass Boost, Pop, Rock, Acoustic, Vocal, Late Night*), *Slowed + Reverb*, *Nightcore*, *Studio*, volume normalization, playback speed, crossfade / AutoMix, and Sleep Timer (*fade-out*).
- **Collections, Smart Mix, Sela Replay & Auto-Backup**: Local & community playlists, Liked Songs, automatic Smart Mix, stats + **Sela Replay** posters, automatic SQLite backups, and **Wi-Fi Phone Remote (QR + PIN)**.
- **Integrations & Utilities**: Custom **Discord Rich Presence**, **Last.fm** scrobbling (Windows credentials protected by DPAPI), global keyboard shortcuts, tray icon, and automatic updates from GitHub Releases.
 
---
 
## Tech Stack
 
| Component | Technology |
| --- | --- |
| Desktop UI | Svelte 5 (Runes), TypeScript, Vite 6 |
| Native Desktop App | Tauri 2, Rust |
| Android UI & Native | Kotlin, Jetpack Compose, Material 3, Media3 ExoPlayer, Rust Core (JNI) |
| Listen Together Relay | Cloudflare Workers + SQLite Durable Objects |
| Local Storage | SQLite (`rusqlite`, WAL mode) |
| Desktop Audio & Video | `libmpv` (6-Band EQ, Reverb, Vocal Remover, Pitch, WASAPI Exclusive, Direct Mode) |
| Desktop & Android Extraction | `yt-dlp`, Node.js runtime, NewPipeExtractor, Innertube |
| Lyrics & Translation | LRCLIB, LyricsPlus, Netease Cloud Music, KuGou |
| Native Integrations | Windows SMTC & Taskbar Controls, Discord Rich Presence, Last.fm, Wi-Fi Phone Remote, GitHub Releases Updater |
 
---
 
## Running on Windows (Development)
 
### 1. Prerequisites
 
- Windows x64
- [Node.js](https://nodejs.org/) 22.18+ with `npm`
- [Rust stable](https://rustup.rs/) with the MSVC toolchain
- Visual Studio Build Tools (**Desktop development with C++** & Windows SDK)
- Microsoft Edge WebView2 Runtime
 
### 2. Prepare the Native Runtime
 
Runtime binaries are **not included in the repository**. Place the following files before running or building the app:
 
```text
landing/
├── yt-dlp.exe
├── native-runtime/
│   ├── libmpv-2.dll
│   └── node.exe
├── package.json
└── src-tauri/
```
 
| File | Source |
| --- | --- |
| `yt-dlp.exe` | [Official yt-dlp release](https://github.com/yt-dlp/yt-dlp/releases) (Windows x64) |
| `native-runtime/libmpv-2.dll` | Extract the DLL from [mpv.net portable x64](https://github.com/mpvnet-player/mpv.net/releases) |
| `native-runtime/node.exe` | [Node.js Windows x64](https://nodejs.org/en/download) binary |
 
### 3. Install & Run
 
```powershell
npm ci
npm run tauri -- dev
```
 
---
 
## Build and Testing
 
```powershell
# Svelte/TypeScript checks and frontend build
npm run build
 
# Frontend unit tests
npm test
 
# Build Windows NSIS installer (v0.5.0)
npx tauri build
 
# Build native Rust library for Android (ARMv7 & x86_64 + ARM64)
cd src-tauri
cargo ndk -t arm64-v8a -t armeabi-v7a -t x86_64 -o ..\android-native\app\src\main\jniLibs build --release --lib
 
# Build Android release APKs (ARM64, ARMv7, and Universal)
cd ..\android-native
.\gradlew.bat :app:assembleRelease
```
 
`v0.5.0` build outputs are collected in `releases/v0.5.0/`:
- **Windows x64**: `Sela_0.5.0_x64-setup.exe` (automatically bundles `yt-dlp`, `libmpv`, and `node.exe`).
- **Android ARM64**: `Sela_0.5.0_arm64-v8a.apk` (recommended for modern phones).
- **Android ARMv7**: `Sela_0.5.0_armeabi-v7a.apk` (for 32-bit ARM devices).
- **Android Universal**: `Sela_0.5.0_universal.apk` (ARM64 + ARMv7 + x86_64).
 
---
 
## Project Structure
 
```text
docs/                   Logo & documentation screenshots
src/                    Svelte 5 (Runes) desktop UI, state, and stylesheets
src-tauri/src/          Rust backend, SQLite, audio DSP, YTM auth, multi-source lossless, Discord RPC, & updater
android-native/         100% Native Android app (Jetpack Compose, Media3 ExoPlayer, Rust JNI)
cloudflare-party/       Cloudflare Worker + SQLite Durable Objects relay for Listen Together
src-tauri/icons/        App icons
tests/                  Frontend unit tests
```
 
---
 
## Data and Privacy
 
- All playlists, history, liked songs, and settings are stored locally on your device via SQLite (`sela.sqlite`).
- **YouTube Music** and **Last.fm** logins are optional. Sela never sees or stores your account password; sign-in happens directly on the official Google/Last.fm pages.
- Streaming and metadata requests contact YouTube/YouTube Music and the Lossless sources you enable; lyrics searches contact LRCLIB, LyricsPlus, Netease, and KuGou; Discord activity is only sent if Rich Presence is enabled; Listen Together room data is only stored temporarily on the relay while the room is active.
 
---
 
## License
 
This project is licensed under the **GNU General Public License v3** (see the [LICENSE](LICENSE) file). Third-party runtimes and libraries (`yt-dlp`, `libmpv`, `Node.js`, `Media3`, `NewPipeExtractor`) are subject to their respective licenses.
 
