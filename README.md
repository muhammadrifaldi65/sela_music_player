 # Sela 
<img width="128" height="128" alt="128x128" src="https://github.com/user-attachments/assets/f3b81716-5246-44bc-bde8-eb00ec9ef2bb" />


**Pemutar musik Desktop (Windows) & Android oleh PGM Community.**

Sela menggabungkan pencarian & streaming YouTube Music, discovery adaptif berdasarkan wilayah server & aktivitas mendengarkan, mode offline, folder musik lokal Lossless (FLAC/WAV), layar video karaoke, lirik sinkron + terjemahan, Sela Replay, sinkronisasi Wi-Fi lokal (Desktop ↔ Android), dan Discord Rich Presence dalam satu aplikasi berbasis Tauri 2. Tidak perlu akun cloud — seluruh playlist, lagu disukai, antrean, riwayat, dan cadangan otomatis disimpan lokal di perangkat menggunakan SQLite.

**Versi saat ini:** `v0.3.0` — tersedia untuk **Windows x64** (`Sela_0.3.0_x64-setup.exe`) dan **Android ARM64** (`Sela_0.3.0_arm64.apk`) melalui [GitHub Releases](https://github.com/muhammadrifaldi65/sela_music_player/releases/latest).

## Riwayat Pembaruan (Changelog)

### `v0.3.0` (Terbaru)
- **Layar Video Karaoke Besar (Desktop)** — Mode layar penuh khusus video karaoke dari hasil pencarian YouTube, lengkap dengan **Kurangi Vokal (Vocal Remover)** real-time, **Transpose Nada (±6 semitone)**, **A–B Loop**, dan shortcut fullscreen **F11**.
- **Halaman Channel Uploader** — Klik nama artis/uploader pada lagu untuk melihat profil channel beserta daftar lagu dari channel tersebut.
- **Folder Musik Lokal + Auto-Next (Desktop)** — Pindai folder FLAC, WAV, ALAC, MP3, dan M4A lokal dengan tombol **Putar semua**, **Acak & putar**, badge `LOSSLESS` asli, serta *auto-next* mulus.
- **Hi-Res Studio Engine (32-bit DSP)** — Peningkatan panggung stereo (*stereo stage*) dan kejernihan vokal/sub-bass real-time untuk streaming YouTube di Equalizer Desktop.
- **Mix Pintar & Terjemahan Lirik / Romaji** — Koleksi otomatis (*Top 25*, *Rotasi Minggu Ini*, *Mix Santai & Fokus*, *Mix Energi*) serta terjemahan lirik ID/EN + Romaji langsung di panel lirik.
- **Kartu Ringkasan *Sela Replay* (1080×1350 PNG)** — Bagikan poster statistik mendengarkan (Total Putar, Estimasi Waktu, Top 5 Lagu, Top 3 Artis) langsung ke WhatsApp/IG Story atau simpan/salin PNG.
- **Pencarian Cepat (`Ctrl+K`) & Mode Fokus / Berkendara** — Command Palette instan untuk mencari playlist, file lokal, dan aksi cepat; plus layar Mode Fokus tombol besar kontras tinggi untuk Desktop & Android.
- **Auto-Backup & Pulihkan Koleksi** — Cadangan otomatis playlist & lagu disukai tiap 24 jam (menyimpan hingga 3 snapshot) dengan 1-klik pulihkan di Desktop maupun Android.
- **Optimasi Engine & Perbaikan Android** — Adaptive polling hemat CPU/baterai, cache metadata audio, shared HTTP client, index SQLite, scrollbar modern tanpa panah Windows, serta perbaikan stabilitas autoplay offline/online & layout mini-player Android.

### `v0.2.0`
- **Desain Baru Google Stitch Dark + Mobile Pill Glass (Android)** — Tampilan gelap modern tanpa sekat, selalu terbuka maksimal di Desktop, cover playlist otomatis dari lagu teratas, serta navigasi *pill glass* khusus Android.
- **Mode Offline & Lagu yang Disukai** — Unduh lagu atau seluruh playlist untuk diputar tanpa internet, ditambah koleksi otomatis *Lagu yang Disukai* yang ikut melatih algoritma rekomendasi lokal.
- **Kualitas Audio Streaming, Mode Direct & Telemetri Codec** — Pilihan kualitas audio (*Hemat*, *Standar*, *Tertinggi Opus*), *Mode Direct Bit-Perfect*, dan indikator codec/sample rate/bitrate real-time.
- **Kartu Lirik Estetik, Timer Tidur & Crossfade** — Poster kartu lirik 1080×1350, Timer Tidur dengan *fade-out* halus, Crossfade 0–10 detik, dan Lanjutkan Sesi Terakhir (*Resume Last Session*).
- **Sinkronisasi Wi-Fi Lokal (QR + PIN) & Auto-Updater GitHub** — Pindahkan playlist & selera musik antara Desktop dan Android lewat Wi-Fi lokal tanpa akun cloud, serta cek & unduh pembaruan otomatis dari GitHub Releases.

### `v0.1.3`
- **Adaptive FYP & Pilihan Wilayah Server** — Rekomendasi *Untuk Kamu* belajar dari riwayat & feedback lagu (dominan genre favorit dengan variasi lintas genre), pilihan server wilayah (Indonesia, Amerika Serikat, Jepang, Korea, dll.), dan tombol *Reset Home*.

## Fitur Utama

- **Cari dan putar musik** — pencarian YouTube dengan streaming audio/video melalui `yt-dlp` & `libmpv` (Windows) serta `NewPipeExtractor` & `Media3 ExoPlayer` (Android); halaman Search berisi rekomendasi, pilihan suasana, dan riwayat pencarian lokal.
- **Home adaptif & wilayah server** — rekomendasi *Untuk Kamu* berbasis aktivitas mendengarkan dan *Like/Dislike*, rilisan baru, trending sesuai negara/server yang dipilih, playlist komunitas, serta tombol *Reset Home* dan *Refresh Home* tanpa mengganggu lagu yang sedang diputar.
- **Mix Pintar & Sela Replay** — racikan mix otomatis dari riwayat lokal dan halaman statistik *Sela Replay* (Minggu ini / Bulan ini / Semua waktu) lengkap dengan ekspor kartu poster 1080×1350 PNG.
- **Mode Offline & Lagu yang Disukai** — simpan lagu tunggal atau satu playlist penuh ke perangkat untuk diputar tanpa internet, dan kumpulkan lagu favorit di *Lagu yang Disukai*.
- **Folder Musik Lokal & Lossless (Desktop)** — putar file audio lokal (`FLAC`, `WAV`, `ALAC`, `AIFF`, `MP3`, `M4A`, `OPUS`) lengkap dengan *Putar semua*, *Acak*, *auto-next*, *Mode Direct Bit-Perfect*, dan telemetri codec real-time.
- **Layar Video Karaoke & Efek Audio (Desktop)** — layar video besar (F11 fullscreen), Equalizer 6-band, **Hi-Res Studio Engine**, *Vocal Remover*, *Pitch Transpose* (±6 semitone), *A–B Loop*, normalisasi volume, kecepatan putar, *Crossfade* 0–10 detik, dan *Timer Tidur*.
- **Lirik multi-penyedia + Terjemahan & Kartu Lirik** — LRCLIB, KuGou, dan LyricsPlus dicari bersamaan dengan sinkronisasi timestamp, penyesuaian timing ±30 detik, terjemahan ID/EN + Romaji, dan pembuatan Kartu Lirik 1080×1350 siap bagikan.
- **Channel Uploader, Pencarian Cepat (`Ctrl+K`) & Mode Fokus** — jelajahi lagu per channel uploader, akses instan seluruh koleksi & aksi lewat `Ctrl+K`, dan gunakan *Mode Fokus / Berkendara* bertombol besar saat di perjalanan.
- **Playlist lokal, Komunitas & Impor Eksternal** — buat, ubah nama, urutkan, deduplikasi, impor dari Spotify/YouTube Music, simpan playlist komunitas secara atomik, serta **Auto-Backup** otomatis & **Sinkronisasi Wi-Fi Lokal (QR + PIN)** antara Desktop dan Android.
- **Pemutaran latar belakang, Mini Player, Discord & Last.fm** — *Resume Last Session*, Mini Player mengambang (*Always on Top*), tombol media sistem (SMTC Windows & MediaSession Android), Discord Rich Presence, scrobbling Last.fm (kredensial dilindungi DPAPI), serta *Auto-Updater* resmi dari GitHub Releases.
<img width="1917" height="1025" alt="Screenshot 2026-10-14 225650" src="https://github.com/user-attachments/assets/73798a40-975e-4a1d-8b33-7ed52f1e97ab" />
<img width="1917" height="1028" alt="Screenshot 2026-10-14 225725" src="https://github.com/user-attachments/assets/b4a11ed3-a6b7-485d-9d07-8c9b6393c189" />
<img width="1917" height="1022" alt="image" src="https://github.com/user-attachments/assets/0e3fc84a-e5ca-4529-95c0-3a79819dc661" />
<img width="1917" height="1022" alt="image" src="https://github.com/user-attachments/assets/fe5756cc-5a6b-4cde-bf43-98968e1dfe57" />

Track antrean berikutnya disiapkan lebih awal bila tersedia; klik lagu langsung menampilkan status penyiapan. Lirik mulai disiapkan bersamaan dengan ekstraksi audio/video, tanpa menunggu panel lirik atau durasi media; hasil di-cache dan disesuaikan saat durasi tersedia. Respons penyedia tetap dapat terlambat atau terkena rate-limit. Animasi menghormati pengaturan reduced motion.

Smoke check UI: jalankan Vite, pilih lagu, tutup panel lirik, lalu jalankan `await (await import('/tests/ui-smoke.js')).checkLyricsExit()` di console browser. Check memeriksa exit, pemulihan fokus, background inert, dan overflow horizontal.

## Teknologi

| Bagian | Teknologi |
| --- | --- |
| Antarmuka | React 19, TypeScript, Vite 6 |
| Aplikasi native | Tauri 2, Rust |
| Penyimpanan lokal | SQLite melalui rusqlite |
| Audio & Video Windows | libmpv (EQ, DSP, Vocal Remover, Pitch, Direct Bit-Perfect) |
| Audio & Ekstraksi Android | Media3 ExoPlayer, NewPipeExtractor (Kotlin plugin) |
| Pencarian dan ekstraksi Desktop | yt-dlp, runtime Node.js |
| Lirik & Terjemahan | LRCLIB, KuGou, LyricsPlus |
| Aktivitas & Integrasi | Discord Rich Presence, Last.fm, Wi-Fi Local Sync, GitHub Releases Updater |

## Menjalankan di Windows

### 1. Siapkan perangkat pengembangan

- Windows x64.
- [Node.js](https://nodejs.org/) 22.18+ beserta npm, agar perintah pengujian TypeScript juga dapat dijalankan.
- [Rust stable](https://rustup.rs/) dengan toolchain MSVC.
- Visual Studio Build Tools dengan workload **Desktop development with C++** dan Windows SDK.
- Microsoft Edge WebView2 Runtime.

Lihat [prasyarat Tauri untuk Windows](https://v2.tauri.app/start/prerequisites/).

### 2. Siapkan runtime native

Binary runtime **tidak disertakan dalam repository**. Sebelum menjalankan atau membangun aplikasi, siapkan struktur berikut:

```text
landing/
├── yt-dlp.exe
├── native-runtime/
│   ├── libmpv-2.dll
│   └── node.exe
├── package.json
└── src-tauri/
```

Nama folder hasil clone boleh berbeda dari `landing`.

| File | Sumber |
| --- | --- |
| `yt-dlp.exe` | [Rilis resmi yt-dlp](https://github.com/yt-dlp/yt-dlp/releases), binary Windows x64 |
| `native-runtime/libmpv-2.dll` | Ekstrak DLL dari [mpv.net 7.1.2.0 portable x64](https://github.com/mpvnet-player/mpv.net/releases/tag/v7.1.2.0) |
| `native-runtime/node.exe` | Binary dari [distribusi resmi Node.js Windows x64](https://nodejs.org/en/download) |

`src-tauri/tauri.windows.conf.json` memetakan ketiga file tersebut sebagai resource aplikasi. Node.js pada PATH saja tidak menggantikan kebutuhan `native-runtime/node.exe`.

### 3. Instal dependensi dan jalankan

Jalankan dari root repository menggunakan PowerShell:

```powershell
npm ci
npm run tauri -- dev
```

Jika Cargo belum dikenali setelah instalasi Rust, buka terminal baru atau tambahkan ke PATH sesi:

```powershell
$env:PATH = "$env:USERPROFILE\.cargo\bin;$env:PATH"
```

`npm run dev` hanya menjalankan frontend Vite. Fitur native seperti database dan playback memerlukan aplikasi Tauri, bukan browser biasa.

## Build dan pengujian

```powershell
# Pemeriksaan TypeScript dan build frontend
npm run build

# Pengujian keputusan repeat/autoplay
npm test

# Pengujian pembagian rekomendasi genre
node --experimental-strip-types tests/genres.test.ts

# Pengujian backend Rust
cargo test --manifest-path src-tauri/Cargo.toml

# Build aplikasi dan installer Windows NSIS
npx tauri build --bundles nsis

# Build release APK Android (ARM64)
npx tauri android build --apk --target aarch64
```

Installer Windows versi `0.3.0` dihasilkan di `src-tauri/target/release/bundle/nsis/Sela_0.3.0_x64-setup.exe` pada build Windows x64, sedangkan APK Android dihasilkan di `src-tauri/gen/android/app/build/outputs/apk/universal/release/app-universal-release.apk` (dapat diunggah sebagai `Sela_0.3.0_arm64.apk`). Konfigurasi Windows otomatis menyertakan `yt-dlp`, `libmpv`, dan `Node.js`; pengguna installer tidak perlu menyalin ketiga runtime tersebut secara manual. Jangan commit installer/APK ke repository; unggah ke [GitHub Releases](https://github.com/muhammadrifaldi65/sela_music_player/releases) agar fitur **Cek pembaruan** otomatis mendeteksi versi terbaru.

## Struktur proyek

```text
src/                    Antarmuka React dan logika frontend
src-tauri/src/          Backend Rust, database, audio, dan integrasi layanan
src-tauri/android/      Plugin native Android
src-tauri/gen/android/  Proyek Android dan Gradle wrapper
src-tauri/icons/        Ikon aplikasi
tests/                  Pengujian frontend
```

## Data dan privasi

- Database `sela.sqlite` dibuat di direktori data aplikasi melalui API `app_data_dir` Tauri, bukan di folder source.
- Beberapa preferensi antarmuka/pemutaran tersimpan di localStorage WebView.
- Tidak ada akun Sela atau sinkronisasi playlist cloud. Last.fm opsional membutuhkan otorisasi akun terpisah.
- Permintaan musik dan metadata menghubungi YouTube/YouTube Music; judul/artis untuk lirik dikirim ke LRCLIB, KuGou, dan LyricsPlus. Aktivitas lagu dikirim ke Discord ketika Rich Presence aktif dan Last.fm setelah akun dihubungkan.

## Lisensi

Repository menyertakan GNU General Public License v3 pada `LICENSE`. Dependency dan runtime pihak ketiga tetap mengikuti lisensinya masing-masing; periksa ketentuan yt-dlp, mpv/libmpv, Node.js, dan dependency Android sebelum redistribusi.
