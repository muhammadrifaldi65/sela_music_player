# Sela Listen Together — Cloudflare Worker Relay

Relay gratis berbasis **Cloudflare Workers + SQLite Durable Objects** agar fitur **Dengar Bareng (Listen Together)** bekerja lintas jaringan / kota / data seluler menggunakan `sela-party.rifaldi0823666.workers.dev`.

## Endpoint
- `https://sela-party.rifaldi0823666.workers.dev/join/SELA-XXXX` — Halaman undangan web (otomatis menampilkan lagu, nama host, jumlah pendengar, tombol buka di Sela, salin kode, dan download).
- `https://sela-party.rifaldi0823666.workers.dev/api/together/host?code=SELA-XXXX` — Host sinkronisasi lagu/posisi/pause.
- `https://sela-party.rifaldi0823666.workers.dev/api/together/state?code=SELA-XXXX&name=...` — Guest polling state & daftar pendengar.
- `https://sela-party.rifaldi0823666.workers.dev/api/together/chat?code=SELA-XXXX` — Chat & reaksi.
- `https://sela-party.rifaldi0823666.workers.dev/api/together/leave?code=SELA-XXXX` — Keluar / tutup room.

## Cara Deploy (Sekali Saja)
```bash
cd cloudflare-party
npm install
npx wrangler login
npm run deploy
```

Worker otomatis aktif di `https://sela-party.rifaldi0823666.workers.dev` (gratis di Cloudflare Free Plan).
