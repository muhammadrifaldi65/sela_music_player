<div align="center">

<img src="docs/Square284x284Logo.png" width="116" height="116" alt="Logo Sela" />

# Sela

**Pemutar Musik Modern untuk Desktop (Windows) & Android oleh PGM Community.**

Streaming YouTube Music, login akun YouTube Music opsional dengan algoritma & sinkronisasi otomatis, mode offline, koleksi lokal Lossless (FLAC/WAV), lirik sinkron per-kata & Layar Penuh Lirik 60fps, MiniPlayer, Equalizer 6-Band + Reverb, serta Discord Rich Presence — dibungkus dalam satu aplikasi ringan berbasis **Svelte 5 + Tauri 2 + Rust**.

<p>
  <img src="https://img.shields.io/badge/Version-v0.4.0-a8c9f5?style=flat-square&labelColor=1e2024" alt="Version v0.4.0" />
  <img src="https://img.shields.io/badge/Platform-Windows%20x64%20%7C%20Android%20ARM64-34d399?style=flat-square&labelColor=1e2024" alt="Platform" />
  <img src="https://img.shields.io/badge/Built%20With-Svelte%205%20%E2%80%A2%20Tauri%202%20%E2%80%A2%20Rust-ff3e00?style=flat-square&labelColor=1e2024" alt="Built With" />
  <img src="https://img.shields.io/badge/License-GPL--3.0-blue?style=flat-square&labelColor=1e2024" alt="License GPL-3.0" />
</p>

<p>
  <a href="https://selamusic.rifaldi.my.id/">
    <img src="https://img.shields.io/badge/Download_Sela-selamusic.rifaldi.my.id-2563eb?style=for-the-badge&logo=icloud&logoColor=white" alt="Download Sela" />
  </a>
  &nbsp;
  <a href="https://github.com/muhammadrifaldi65/sela_music_player/releases">
    <img src="https://img.shields.io/badge/GitHub_Releases-v0.4.0-181717?style=for-the-badge&logo=github&logoColor=white" alt="GitHub Releases" />
  </a>
</p>

</div>

---

## Tampilan Aplikasi

<div align="center">
  <img src="docs/home.png" alt="Tampilan Beranda Sela" width="100%" />
  <p><sub><b>Beranda Personal</b> — Sapaan dinamis sesuai waktu & nama akun YouTube Music, rekomendasi adaptif, serta navigasi geser yang mulus.</sub></p>
</div>

<table>
  <tr>
    <td width="50%" align="center">
      <img src="docs/nowplaying.png" alt="Now Playing Borderless" width="100%" /><br />
      <sub><b>Now Playing Borderless</b> — Lirik menyatu mulus ke latar blur cover lagu tanpa garis kotak.</sub>
    </td>
    <td width="50%" align="center">
      <img src="docs/fullscreenlyric.png" alt="Layar Penuh Lirik" width="100%" /><br />
      <sub><b>Layar Penuh Lirik</b> — Lirik rata tengah 60fps dengan highlight berjalan, terjemahan, & floating pill.</sub>
    </td>
  </tr>
  <tr>
    <td width="50%" align="center">
      <img src="docs/miniplayer.png" alt="MiniPlayer Sela" width="100%" /><br />
      <sub><b>MiniPlayer Always-on-Top</b> — Mode Full dengan lirik sinkron live & mode Compact ringkas.</sub>
    </td>
    <td width="50%" align="center">
      <img src="docs/auth.png" alt="Login Akun YouTube Music" width="100%" /><br />
      <sub><b>Integrasi Akun YouTube Music</b> — Login aman, ganti akun 1 klik, dan sinkronisasi otomatis.</sub>
    </td>
  </tr>
</table>

<div align="center">
  <img src="docs/eq.png" alt="Equalizer & Efek Audio Sela" width="72%" />
  <p><sub><b>Equalizer & Audio DSP</b> — Equalizer 6-Band, Reverb, Preset Slowed+Reverb / Nightcore / Studio, Pitch Transpose, Hi-Res Studio Engine, & Direct Mode.</sub></p>
</div>

---

## Yang Baru di v0.4.0

- **Migrasi Penuh ke Svelte 5 (Runes)** — Antarmuka lebih ringan, responsif, animasi GPU halus, dan perbaikan total bug freeze/Not Responding di Windows.
- **Klien Akun YouTube Music Penuh (Desktop & Android)** — Login lewat profil kanan atas (termasuk tombol **Ganti akun Google**), sinkronisasi otomatis Lagu Disukai & Playlist di latar belakang, Like dua arah, rekomendasi Home/FYP & Radio asli dari akun, serta **sapaan waktu dinamis** sesuai nama akun (Bahasa Indonesia & English).
- **Now Playing Borderless & Layar Penuh Lirik 60fps** — Tampilan lirik tanpa kotak/garis yang menyatu ke latar cover, mode **Layar Penuh Lirik** ala Apple Music/Limusic dengan sapuan highlight berjalan, dukungan lirik **per-kata** (LyricsPlus + Netease + LRCLIB + KuGou), serta topbar LCD bergaya Apple Music.
- **Android Tabbed Now Playing & Pemutaran Latar Belakang Gapless** — Now Playing Android kini memiliki tab khusus **Pemutar | Lirik | Antrean** (tanpa perlu scroll ke bawah banner), dan mesin Android dirombak memakai **Gapless ExoPlayer Playlist Queueing** (`addMediaItem`) agar transisi ke lagu ke-2 dst. tetap lancar saat layar HP dimatikan.
- **MiniPlayer Dua Mode** — Mode **Full** (artwork + lirik sinkron live) dan mode **Compact** ringkas, selalu di atas jendela lain.
- **Kustomisasi Discord Rich Presence + Live Preview** — Atur teks status daftar anggota, nama aplikasi kustom, susunan baris 1–3, cover + badge Sela, tautan klik, tombol aksi, dan mode privasi langsung dengan pratinjau kartu Discord real-time di Pengaturan.
- **Fitur Native Windows & Kontrol Audio Baru** — Tombol kontrol di preview Taskbar Windows, cegah komputer tidur saat memutar, jeda otomatis saat aplikasi lain berbunyi, saran pencarian cepat, blokir lagu/artis, Reverb & preset nuansa instan, serta **Auto-Update GitHub pintar** yang mendeteksi versi dari tag, judul rilis, maupun nama file installer.

---

## Fitur Utama

- **Streaming & Pencarian YouTube Music** — Pencarian cepat lengkap dengan saran otomatis (*autocomplete*), riwayat pencarian lokal, halaman **Channel Uploader**, serta **Quick Search (`Ctrl+K`)**.
- **Beranda Adaptif & Wilayah Server** — Mode tanpa login dilengkapi pemilih wilayah server, *Music Taste* adaptif, dan *Reset Home*; saat login YouTube Music, Beranda otomatis dipersonalisasi penuh oleh akunmu.
- **Mode Offline & Folder Musik Lokal Lossless** — Unduh lagu atau playlist penuh untuk diputar tanpa internet, serta pindai folder lokal (**FLAC, WAV, ALAC, MP3, M4A**) dengan badge **LOSSLESS** asli dan *Direct Bit-Perfect Mode*.
- **Lirik Multi-Sumber + Terjemahan & Kartu Lirik** — Pencarian paralel dari **LRCLIB, LyricsPlus (per-kata), Netease, dan KuGou**, lengkap dengan penyesuaian offset ±30 detik, **Terjemahan / Romaji**, **Layar Penuh Lirik**, dan ekspor **Kartu Lirik 1080×1350 PNG**.
- **Layar Video Karaoke & Mode Fokus** — Video layar penuh dengan **Kurangi Vokal (Vocal Remover)**, **Transpose Nada (±6 semitone)**, **A–B Loop**, serta **Mode Fokus / Berkendara** tombol besar kontras tinggi.
- **Equalizer 6-Band, Reverb & Hi-Res Studio Engine** — Preset EQ yang bisa digeser mulus (*Flat, Bass Boost, Pop, Rock, Acoustic, Vocal, Late Night*), *Slowed + Reverb*, *Nightcore*, *Studio*, normalisasi volume, kecepatan putar, crossfade 0–10 detik, dan Timer Tidur (*fade-out*).
- **Koleksi, Mix Pintar, Sela Replay & Auto-Backup** — Playlist lokal & komunitas, Lagu Disukai, Mix Pintar otomatis, statistik + poster **Sela Replay**, cadangan otomatis SQLite, dan **Sinkronisasi Wi-Fi Lokal (QR + PIN)** antara Desktop ↔ Android.
- **Integrasi & Utilitas** — **Discord Rich Presence** kustom, **Last.fm** scrobbling (kredensial Windows dilindungi DPAPI), pintasan keyboard global, tray icon, dan pembaruan otomatis dari GitHub Releases.

---

## Teknologi

| Bagian | Teknologi |
| --- | --- |
| Antarmuka | Svelte 5 (Runes), TypeScript, Vite 6 |
| Aplikasi Native | Tauri 2, Rust |
| Penyimpanan Lokal | SQLite (`rusqlite`, WAL mode) |
| Audio & Video Desktop | `libmpv` (EQ 6-Band, Reverb, Vocal Remover, Pitch, Hi-Res DSP, Direct Mode) |
| Audio & Ekstraksi Android | Media3 ExoPlayer (Gapless Queue + Foreground Service), NewPipeExtractor (Kotlin) |
| Ekstraksi Desktop | `yt-dlp`, runtime Node.js |
| Lirik & Terjemahan | LRCLIB, LyricsPlus, Netease Cloud Music, KuGou |
| Integrasi Native | Windows SMTC & Taskbar Controls, Discord Rich Presence, Last.fm, Wi-Fi Local Sync, GitHub Releases Updater |

---

## Menjalankan di Windows (Pengembangan)

### 1. Prasyarat

- Windows x64
- [Node.js](https://nodejs.org/) 22.18+ beserta `npm`
- [Rust stable](https://rustup.rs/) dengan toolchain MSVC
- Visual Studio Build Tools (**Desktop development with C++** & Windows SDK)
- Microsoft Edge WebView2 Runtime

### 2. Siapkan Runtime Native

Binary runtime **tidak disertakan di repository**. Letakkan file berikut sebelum menjalankan atau mem-build aplikasi:

```text
landing/
├── yt-dlp.exe
├── native-runtime/
│   ├── libmpv-2.dll
│   └── node.exe
├── package.json
└── src-tauri/
```

| File | Sumber |
| --- | --- |
| `yt-dlp.exe` | [Rilis resmi yt-dlp](https://github.com/yt-dlp/yt-dlp/releases) (Windows x64) |
| `native-runtime/libmpv-2.dll` | Ekstrak DLL dari [mpv.net portable x64](https://github.com/mpvnet-player/mpv.net/releases) |
| `native-runtime/node.exe` | Binary [Node.js Windows x64](https://nodejs.org/en/download) |

### 3. Instal & Jalankan

```powershell
npm ci
npm run tauri -- dev
```

---

## Build dan Pengujian

```powershell
# Pemeriksaan Svelte/TypeScript dan build frontend
npm run build

# Pengujian unit frontend
npm test

# Pengujian backend Rust
cargo test --manifest-path src-tauri/Cargo.toml --lib

# Build installer Windows NSIS (v0.4.0)
npm run tauri -- build --bundles nsis

# Build release APK Android (ARM64)
npm run tauri -- android build --apk --target aarch64
```

Hasil build `v0.4.0`:
- **Windows**: `src-tauri/target/release/bundle/nsis/Sela_0.4.0_x64-setup.exe` (sudah membundel `yt-dlp`, `libmpv`, dan `node.exe` secara otomatis).
- **Android**: `src-tauri/gen/android/app/build/outputs/apk/universal/release/app-universal-release.apk`.

---

## Struktur Proyek

```text
docs/                   Logo & tangkapan layar dokumentasi
src/                    Antarmuka Svelte 5 (Runes), state, dan stylesheet
src-tauri/src/          Backend Rust, SQLite, audio DSP, YTM auth, Discord RPC, & updater
src-tauri/android/      Plugin native Android (Media3 ExoPlayer & WebView YTM login)
src-tauri/gen/android/  Proyek Android & Gradle wrapper
src-tauri/icons/        Ikon aplikasi
tests/                  Pengujian frontend
```

---

## Data dan Privasi

- Seluruh playlist, riwayat, lagu disukai, dan pengaturan disimpan lokal di perangkat melalui SQLite (`sela.sqlite` di `app_data_dir`).
- Login akun **YouTube Music** maupun **Last.fm** bersifat opsional. Sela tidak pernah melihat atau menyimpan kata sandi akunmu — proses masuk dilakukan langsung pada halaman resmi Google/Last.fm.
- Permintaan streaming dan metadata menghubungi YouTube/YouTube Music; pencarian lirik menghubungi LRCLIB, LyricsPlus, Netease, dan KuGou; aktivitas Discord hanya dikirim bila Rich Presence diaktifkan.

---

## Lisensi

Proyek ini berlisensi **GNU General Public License v3** (lihat berkas [LICENSE](LICENSE)). Runtime dan pustaka pihak ketiga (`yt-dlp`, `libmpv`, `Node.js`, `Media3`, `NewPipeExtractor`) tunduk pada lisensinya masing-masing.
