# Sela Listen Together — Cloudflare Worker Relay

Relay gratis berbasis **Cloudflare Workers + SQLite Durable Objects** agar fitur **Dengar Bareng (Listen Together)** bekerja lintas jaringan / kota / data seluler menggunakan domain **`selamusic.rifaldi.my.id`**.

## Endpoint
- `https://selamusic.rifaldi.my.id/join/SELA-XXXX` — Halaman undangan web (otomatis menampilkan lagu, nama host, jumlah pendengar, tombol buka di Sela, salin kode, dan download).
- `https://party.selamusic.rifaldi.my.id/api/together/host?code=SELA-XXXX` — Host sinkronisasi lagu/posisi/pause.
- `https://party.selamusic.rifaldi.my.id/api/together/state?code=SELA-XXXX&name=...` — Guest polling state & daftar pendengar.
- `https://party.selamusic.rifaldi.my.id/api/together/chat?code=SELA-XXXX` — Chat & reaksi.
- `https://party.selamusic.rifaldi.my.id/api/together/leave?code=SELA-XXXX` — Keluar / tutup room.

## Cara Deploy (Sekali Saja)
```bash
cd cloudflare-party
npm install
npx wrangler login
npm run deploy
```

Pastikan domain `rifaldi.my.id` sudah aktif di Cloudflare DNS. Wrangler akan otomatis membuat subdomain `party.selamusic.rifaldi.my.id` dan route `selamusic.rifaldi.my.id/join/*`.
