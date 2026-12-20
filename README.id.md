<div align="center">

<p><a href="README.md">🇬🇧 English</a> &nbsp;|&nbsp; <b>🇮🇩 Bahasa Indonesia</b></p>

<img src="docs/Square284x284Logo.png" width="116" height="116" alt="Logo Sela" />

# Sela

**Pemutar Musik Modern untuk Desktop (Windows) & Android Native oleh PGM Community.**

Streaming YouTube Music, login akun YouTube Music opsional dengan algoritma & sinkronisasi otomatis, upgrade audio multi-source Lossless (**FLAC / ALAC / Internet Archive / JioSaavn 320 kbps / Audius 320 kbps / Navidrome / Jellyfin**), lirik sinkron per-kata dengan mode zoom langsung di tab Lirik, Dynamic Island, **Dengar Bareng (Listen Together)** lintas jaringan via Cloudflare Workers, **WASAPI Exclusive (Bit-Perfect)**, Equalizer & DSP, serta **Discord Rich Presence** — dibangun ringan dengan **Svelte 5 + Tauri 2 + Rust** (Desktop) dan **Jetpack Compose + Media3 ExoPlayer + Rust Core** (Android Native).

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

## Tampilan Aplikasi

<div align="center">
  <img src="docs/home.png" alt="Tampilan Beranda Sela" width="100%" />
  <p><sub><b>Beranda Personal</b> — Sapaan dinamis sesuai waktu &amp; nama akun YouTube Music, rekomendasi adaptif, serta navigasi geser yang mulus.</sub></p>
</div>

<table>
  <tr>
    <td width="50%" align="center">
      <img src="docs/fulldflt.png" alt="Now Playing Default" width="100%" /><br />
      <sub><b>Now Playing Full-Bleed</b> — Tampilan default bersih dengan latar blur dinamis yang menyatu dengan sampul lagu.</sub>
    </td>
    <td width="50%" align="center">
      <img src="docs/fullvinyl.png" alt="Now Playing Mode Vinyl" width="100%" /><br />
      <sub><b>Now Playing Mode Vinyl</b> — Tampilan alternatif piringan hitam / Vinyl Sleeve &amp; lirik sinkron yang estetik.</sub>
    </td>
  </tr>
  <tr>
    <td width="50%" align="center">
      <img src="docs/idledynmc.png" alt="Dynamic Island Compact" width="100%" /><br />
      <sub><b>Dynamic Island (Idle / Compact)</b> — Pil ringkas selalu tampil di atas layar saat memutar musik.</sub>
    </td>
    <td width="50%" align="center">
      <img src="docs/opendynmc.png" alt="Dynamic Island Expanded" width="100%" /><br />
      <sub><b>Dynamic Island (Expanded)</b> — Kontrol cepat putar/jeda, pindah lagu, dan progress bar langsung dari pulau kaca.</sub>
    </td>
  </tr>
  <tr>
    <td width="50%" align="center">
      <img src="docs/listentgthr.png" alt="Dengar Bareng / Listen Together" width="100%" /><br />
      <sub><b>Dengar Bareng (Listen Together)</b> — Sinkronisasi musik real-time lintas perangkat &amp; jaringan lengkap dengan obrolan room dan Discord Party.</sub>
    </td>
    <td width="50%" align="center">
      <img src="docs/auth.png" alt="Login Akun YouTube Music" width="100%" /><br />
      <sub><b>Integrasi Akun YouTube Music</b> — Login aman, ganti akun 1 klik, dan sinkronisasi otomatis di latar belakang.</sub>
    </td>
  </tr>
</table>

---

## Yang Baru di v0.5.0

- **Streaming Multi-Source Lossless & Hi-Fi (Auto-Upgrade)** — Tetap mempertahankan algoritma rekomendasi akun YouTube Music di Beranda, sambil otomatis memeriksa & meng-upgrade audio ke kualitas terbaik di balik layar: **Server Pribadi (Navidrome / OpenSubsonic / Jellyfin)** & **Server Addon FLAC/ALAC** → **Internet Archive (FLAC 16/24-bit)** → **JioSaavn (320 kbps AAC)** → **Audius (320 kbps)**, lalu fallback instan ke **YouTube Opus**.
- **Dengar Bareng (Listen Together) Cloud via Cloudflare Workers** — Buat atau gabung room musik real-time lintas Wi-Fi, kota, maupun data seluler dari **Desktop maupun Android** menggunakan link undangan atau kode room (`SELA-XXXX`). Lengkap dengan daftar pendengar, obrolan + reaksi ikon vektor, dan integrasi **Discord Party**.
- **Android 100% Native (Jetpack Compose + Media3 ExoPlayer + Rust Core)** — Migrasi penuh dari WebView ke Android Native dengan tema **Liquid Glass**, bar navigasi kaca yang bisa digeser mulus dengan haptik, **Dynamic Island**, cache audio persisten dengan pemisahan key per sumber/codec (memperbaiki bug lagu pertama mengulang), serta optimasi scroll 120Hz.
- **Mode Zoom Lirik Langsung di Tab Lirik** — Layar lirik penuh terpisah diganti dengan tombol **perbesar** langsung di dalam tab **Lirik** Now Playing; saat di-zoom hanya tampil kartu cover + judul dengan tombol kecilkan dan lirik penuh.
- **Playlist Flat yang Rapi** — Menghapus kotak card pada setiap baris lagu di halaman playlist sehingga daftar lagu tampil sejajar dengan garis pemisah tipis yang bersih.
- **WASAPI Exclusive (Bit-Perfect DAC) & AutoMix** — Mode output eksklusif `libmpv` untuk audiophile tanpa resampling Windows Mixer, serta kurva transisi equal-power S-curve yang halus.
- **Tema Liquid Glass & Animated Album Canvas** — Tema kaca cair transparan dengan specular highlight di Desktop dan Android, ditambah dukungan sampul album bergerak (*motion artwork*) di Now Playing.

---

## Yang Baru di v0.4.x

- **Migrasi Penuh ke Svelte 5 (Runes)** — Antarmuka desktop lebih ringan, responsif, animasi GPU halus, dan bebas freeze/Not Responding di Windows.
- **Klien Akun YouTube Music Penuh** — Login lewat profil kanan atas (termasuk tombol **Ganti akun Google**), sinkronisasi otomatis Lagu Disukai & Playlist di latar belakang, Like dua arah, rekomendasi Home/FYP & Radio asli dari akun, serta **sapaan waktu dinamis** sesuai nama akun (Bahasa Indonesia & English).
- **MiniPlayer Dua Mode & Dynamic Island** — Mode **Full** (artwork + lirik sinkron live) dan **Compact** ringkas, selalu di atas jendela lain.
- **Kustomisasi Discord Rich Presence + Live Preview** — Atur teks status daftar anggota, nama aplikasi kustom, susunan baris 1–3, cover + badge Sela, tautan klik, tombol aksi, dan mode privasi langsung dengan pratinjau kartu Discord real-time.
- **Auto-Update GitHub & Kontrol Native Windows** — Tombol kontrol di preview Taskbar Windows, cegah komputer tidur saat memutar, jeda otomatis saat aplikasi lain berbunyi, dan pembaruan otomatis dari GitHub Releases.

---

## Fitur Utama

- **Streaming & Pencarian YouTube Music** — Pencarian cepat dengan saran otomatis (*autocomplete*), riwayat pencarian lokal, halaman **Channel Uploader**, dan **Quick Search (`Ctrl+K`)**.
- **Beranda Adaptif & Wilayah Server** — Mode tanpa login dilengkapi pemilih wilayah server, *Music Taste* adaptif, dan *Reset Home*; saat login YouTube Music, Beranda otomatis dipersonalisasi penuh oleh akunmu.
- **Mode Offline & Folder Musik Lokal Lossless** — Unduh lagu atau playlist penuh untuk diputar tanpa internet, serta pindai folder lokal (**FLAC, WAV, ALAC, MP3, M4A**) dengan badge **LOSSLESS** asli dan *Direct Bit-Perfect Mode*.
- **Lirik Multi-Sumber + Terjemahan & Kartu Lirik** — Pencarian paralel dari **LRCLIB, LyricsPlus (per-kata), Netease, dan KuGou**, lengkap dengan penyesuaian offset ±30 detik, **Terjemahan / Romaji**, **Mode Zoom Lirik**, dan ekspor **Kartu Lirik 1080×1350 PNG**.
- **Komentar YouTube, Layar Video Karaoke & Mode Fokus** — Baca & kirim komentar YouTube langsung dari Now Playing, video karaoke dengan **Vocal Remover**, **Transpose Nada (±6 semitone)**, **A–B Loop**, serta **Mode Fokus / Berkendara**.
- **Equalizer 6-Band, Reverb & Hi-Res Studio Engine** — Preset EQ halus (*Flat, Bass Boost, Pop, Rock, Acoustic, Vocal, Late Night*), *Slowed + Reverb*, *Nightcore*, *Studio*, normalisasi volume, kecepatan putar, crossfade / AutoMix, dan Timer Tidur (*fade-out*).
- **Koleksi, Mix Pintar, Sela Replay & Auto-Backup** — Playlist lokal & komunitas, Lagu Disukai, Mix Pintar otomatis, statistik + poster **Sela Replay**, cadangan otomatis SQLite, dan **Remote HP Wi-Fi (QR + PIN)**.
- **Integrasi & Utilitas** — **Discord Rich Presence** kustom, **Last.fm** scrobbling (kredensial Windows dilindungi DPAPI), pintasan keyboard global, tray icon, dan pembaruan otomatis dari GitHub Releases.

---

## Teknologi

| Bagian | Teknologi |
| --- | --- |
| Antarmuka Desktop | Svelte 5 (Runes), TypeScript, Vite 6 |
| Aplikasi Native Desktop | Tauri 2, Rust |
| Antarmuka & Native Android | Kotlin, Jetpack Compose, Material 3, Media3 ExoPlayer, Rust Core (JNI) |
| Relay Listen Together | Cloudflare Workers + SQLite Durable Objects |
| Penyimpanan Lokal | SQLite (`rusqlite`, WAL mode) |
| Audio & Video Desktop | `libmpv` (EQ 6-Band, Reverb, Vocal Remover, Pitch, WASAPI Exclusive, Direct Mode) |
| Ekstraksi Desktop & Android | `yt-dlp`, Node.js runtime, NewPipeExtractor, Innertube |
| Lirik & Terjemahan | LRCLIB, LyricsPlus, Netease Cloud Music, KuGou |
| Integrasi Native | Windows SMTC & Taskbar Controls, Discord Rich Presence, Last.fm, Remote HP Wi-Fi, GitHub Releases Updater |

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

# Build installer Windows NSIS (v0.5.0)
npx tauri build

# Build library native Rust untuk Android (ARMv7 & x86_64 + ARM64)
cd src-tauri
cargo ndk -t arm64-v8a -t armeabi-v7a -t x86_64 -o ..\android-native\app\src\main\jniLibs build --release --lib

# Build release APK Android (ARM64, ARMv7, dan Universal)
cd ..\android-native
.\gradlew.bat :app:assembleRelease
```

Hasil build `v0.5.0` dikumpulkan di `releases/v0.5.0/`:
- **Windows x64**: `Sela_0.5.0_x64-setup.exe` (sudah membundel `yt-dlp`, `libmpv`, dan `node.exe` secara otomatis).
- **Android ARM64**: `Sela_0.5.0_arm64-v8a.apk` (rekomendasi untuk HP modern).
- **Android ARMv7**: `Sela_0.5.0_armeabi-v7a.apk` (untuk perangkat ARM 32-bit).
- **Android Universal**: `Sela_0.5.0_universal.apk` (ARM64 + ARMv7 + x86_64).

---

## Struktur Proyek

```text
docs/                   Logo & tangkapan layar dokumentasi
src/                    Antarmuka Desktop Svelte 5 (Runes), state, dan stylesheet
src-tauri/src/          Backend Rust, SQLite, audio DSP, YTM auth, multi-source lossless, Discord RPC, & updater
android-native/         Aplikasi Android 100% Native (Jetpack Compose, Media3 ExoPlayer, Rust JNI)
cloudflare-party/       Cloudflare Worker + SQLite Durable Objects relay untuk Dengar Bareng
src-tauri/icons/        Ikon aplikasi
tests/                  Pengujian unit frontend
```

---

## Data dan Privasi

- Seluruh playlist, riwayat, lagu disukai, dan pengaturan disimpan lokal di perangkat melalui SQLite (`sela.sqlite`).
- Login akun **YouTube Music** maupun **Last.fm** bersifat opsional. Sela tidak pernah melihat atau menyimpan kata sandi akunmu — proses masuk dilakukan langsung pada halaman resmi Google/Last.fm.
- Permintaan streaming dan metadata menghubungi YouTube/YouTube Music serta sumber Lossless yang kamu aktifkan; pencarian lirik menghubungi LRCLIB, LyricsPlus, Netease, dan KuGou; aktivitas Discord hanya dikirim bila Rich Presence diaktifkan; data room Dengar Bareng hanya disimpan sementara di relay selama room aktif.

---

## Lisensi

Proyek ini berlisensi **GNU General Public License v3** (lihat berkas [LICENSE](LICENSE)). Runtime dan pustaka pihak ketiga (`yt-dlp`, `libmpv`, `Node.js`, `Media3`, `NewPipeExtractor`) tunduk pada lisensinya masing-masing.
