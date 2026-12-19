export interface Env {
  ROOM: DurableObjectNamespace;
}

interface ChatMessage {
  sender: string;
  text: string;
  tsMs: number;
}

interface RoomSnapshot {
  roomCode: string;
  hostName: string;
  hostSecret: string;
  track: Record<string, unknown> | null;
  position: number;
  duration: number | null;
  paused: boolean;
  updatedAtMs: number;
  listeners: Record<string, number>;
  messages: ChatMessage[];
}

const LISTENER_TTL_MS = 22_000;
const ROOM_IDLE_CLEANUP_MS = 6 * 60 * 60 * 1000;
const MAX_MESSAGES = 30;
const PUBLIC_ORIGIN = "https://sela-party.rifaldi0823666.workers.dev";
const SITE_ORIGIN = "https://selamusic.rifaldi.my.id";

const CORS_HEADERS: Record<string, string> = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Methods": "GET, POST, OPTIONS",
  "Access-Control-Allow-Headers": "Content-Type",
  "Cache-Control": "no-store",
};

function jsonResp(data: unknown, status = 200): Response {
  return new Response(JSON.stringify(data), {
    status,
    headers: {
      "Content-Type": "application/json; charset=utf-8",
      ...CORS_HEADERS,
    },
  });
}

function escapeHtml(raw: string): string {
  return raw
    .replace(/&/g, "&amp;")
    .replace(/</g, "&lt;")
    .replace(/>/g, "&gt;")
    .replace(/"/g, "&quot;")
    .replace(/'/g, "&#39;");
}

function sanitizeCode(raw: string | null | undefined): string {
  return (raw ?? "").trim().toUpperCase().replace(/[^A-Z0-9-]/g, "").slice(0, 16);
}

function sanitizeName(raw: string | null | undefined, fallback: string): string {
  const clean = (raw ?? "").trim().slice(0, 32);
  return clean || fallback;
}

export default {
  async fetch(request: Request, env: Env): Promise<Response> {
    const url = new URL(request.url);
    const path = url.pathname;

    if (request.method === "OPTIONS") {
      return new Response(null, { status: 204, headers: CORS_HEADERS });
    }

    if (path === "/" || path === "/health") {
      return jsonResp({ ok: true, service: "sela-listen-together", domain: PUBLIC_ORIGIN });
    }

    // Public web join landing page: https://sela-party.rifaldi0823666.workers.dev/join/SELA-XXXX
    const joinMatch = path.match(/^\/join\/([A-Za-z0-9-]+)\/?$/);
    if (joinMatch) {
      const code = sanitizeCode(joinMatch[1]);
      if (!code) {
        return Response.redirect(SITE_ORIGIN, 302);
      }
      const id = env.ROOM.idFromName(code);
      const stub = env.ROOM.get(id);
      const previewRes = await stub.fetch(
        new Request(`https://room.internal/api/together/preview?code=${encodeURIComponent(code)}`)
      );
      const preview = previewRes.ok
        ? ((await previewRes.json()) as {
            active: boolean;
            hostName?: string;
            listenerCount?: number;
            title?: string;
            artist?: string;
            artworkUrl?: string;
          })
        : { active: false };
      return new Response(renderJoinPage(code, preview), {
        status: 200,
        headers: {
          "Content-Type": "text/html; charset=utf-8",
          "Cache-Control": "no-store",
        },
      });
    }

    // Relay API routes: /api/together/*
    if (path.startsWith("/api/together/")) {
      const code = sanitizeCode(url.searchParams.get("code"));
      if (!code) {
        return jsonResp({ error: "Kode room wajib diisi." }, 400);
      }
      const id = env.ROOM.idFromName(code);
      const stub = env.ROOM.get(id);
      return stub.fetch(request);
    }

    return jsonResp({ error: "Not found" }, 404);
  },
};

export class RoomDO implements DurableObject {
  private room: RoomSnapshot | null = null;
  private loaded = false;

  constructor(private readonly state: DurableObjectState) {}

  private async ensureLoaded(): Promise<void> {
    if (this.loaded) return;
    this.room = (await this.state.storage.get<RoomSnapshot>("room")) ?? null;
    this.loaded = true;
  }

  private async save(): Promise<void> {
    if (this.room) {
      await this.state.storage.put("room", this.room);
      await this.state.storage.setAlarm(Date.now() + ROOM_IDLE_CLEANUP_MS);
    } else {
      await this.state.storage.delete("room");
    }
  }

  private pruneListeners(now: number): string[] {
    if (!this.room) return [];
    const alive: string[] = [`${this.room.hostName} (Host)`];
    for (const [name, lastSeen] of Object.entries(this.room.listeners)) {
      if (now - lastSeen < LISTENER_TTL_MS) {
        alive.push(name);
      } else {
        delete this.room.listeners[name];
      }
    }
    return alive;
  }

  async alarm(): Promise<void> {
    await this.ensureLoaded();
    if (!this.room) return;
    if (Date.now() - this.room.updatedAtMs > ROOM_IDLE_CLEANUP_MS) {
      this.room = null;
      await this.state.storage.deleteAll();
    }
  }

  async fetch(request: Request): Promise<Response> {
    await this.ensureLoaded();
    const url = new URL(request.url);
    const path = url.pathname;
    const code = sanitizeCode(url.searchParams.get("code"));
    const now = Date.now();

    if (request.method === "OPTIONS") {
      return new Response(null, { status: 204, headers: CORS_HEADERS });
    }

    // Read-only metadata preview for /join/:code HTML card
    if (path === "/api/together/preview") {
      if (!this.room || now - this.room.updatedAtMs > ROOM_IDLE_CLEANUP_MS) {
        return jsonResp({ active: false });
      }
      const listeners = this.pruneListeners(now);
      const track = this.room.track ?? {};
      return jsonResp({
        active: true,
        hostName: this.room.hostName,
        listenerCount: listeners.length,
        title: typeof track.title === "string" ? track.title : "",
        artist: typeof track.channel === "string" ? track.channel : "",
        artworkUrl:
          typeof track.artworkUrl === "string"
            ? track.artworkUrl
            : typeof track.thumb === "string"
              ? track.thumb
              : "",
      });
    }

    // Host creates or pushes playback snapshot
    if (request.method === "POST" && path === "/api/together/host") {
      const body = (await request.json().catch(() => ({}))) as {
        hostName?: string;
        hostSecret?: string;
        track?: Record<string, unknown> | null;
        position?: number;
        duration?: number | null;
        paused?: boolean;
      };
      const secret = (body.hostSecret ?? "").trim().slice(0, 64);
      if (!secret) {
        return jsonResp({ error: "hostSecret wajib diisi." }, 400);
      }

      if (!this.room || this.room.hostSecret !== secret) {
        if (this.room && now - this.room.updatedAtMs < 60_000) {
          return jsonResp({ error: "Kode room sedang dipakai host lain." }, 409);
        }
        this.room = {
          roomCode: code,
          hostName: sanitizeName(body.hostName, "Host Sela"),
          hostSecret: secret,
          track: body.track ?? null,
          position: typeof body.position === "number" ? body.position : 0,
          duration: typeof body.duration === "number" ? body.duration : null,
          paused: Boolean(body.paused ?? true),
          updatedAtMs: now,
          listeners: {},
          messages: [],
        };
      } else {
        if (typeof body.hostName === "string" && body.hostName.trim()) {
          this.room.hostName = sanitizeName(body.hostName, this.room.hostName);
        }
        if (body.track !== undefined) this.room.track = body.track;
        if (typeof body.position === "number") this.room.position = body.position;
        if (body.duration !== undefined) this.room.duration = body.duration;
        if (typeof body.paused === "boolean") this.room.paused = body.paused;
        this.room.updatedAtMs = now;
      }

      const listeners = this.pruneListeners(now);
      await this.save();

      return jsonResp({
        roomCode: this.room.roomCode,
        address: PUBLIC_ORIGIN,
        shareUrl: `${PUBLIC_ORIGIN}/join/${this.room.roomCode}`,
        hostName: this.room.hostName,
        listeners,
        messages: this.room.messages,
        track: this.room.track,
        position: this.room.position,
        duration: this.room.duration,
        paused: this.room.paused,
        updatedAtMs: this.room.updatedAtMs,
      });
    }

    // Guest joins / polls current room state
    if (request.method === "GET" && path === "/api/together/state") {
      if (!this.room || now - this.room.updatedAtMs > ROOM_IDLE_CLEANUP_MS) {
        return jsonResp({ error: "Room tidak ditemukan atau sudah berakhir." }, 404);
      }
      const guestName = sanitizeName(url.searchParams.get("name"), "");
      if (guestName && guestName !== this.room.hostName) {
        this.room.listeners[guestName] = now;
      }
      const listeners = this.pruneListeners(now);
      await this.save();

      return jsonResp({
        roomCode: this.room.roomCode,
        address: PUBLIC_ORIGIN,
        shareUrl: `${PUBLIC_ORIGIN}/join/${this.room.roomCode}`,
        hostName: this.room.hostName,
        listeners,
        messages: this.room.messages,
        track: this.room.track,
        position: this.room.position,
        duration: this.room.duration,
        paused: this.room.paused,
        updatedAtMs: this.room.updatedAtMs,
      });
    }

    // Post chat message or quick reaction
    if (request.method === "POST" && path === "/api/together/chat") {
      if (!this.room) {
        return jsonResp({ error: "Room tidak ditemukan." }, 404);
      }
      const body = (await request.json().catch(() => ({}))) as {
        sender?: string;
        text?: string;
      };
      const sender = sanitizeName(body.sender, "Tamu");
      const text = (body.text ?? "").trim().slice(0, 180);
      if (text) {
        this.room.messages.push({ sender, text, tsMs: now });
        if (this.room.messages.length > MAX_MESSAGES) {
          this.room.messages.splice(0, this.room.messages.length - MAX_MESSAGES);
        }
        await this.save();
      }
      return jsonResp({ ok: true });
    }

    // Host closes room or guest leaves cleanly
    if (request.method === "POST" && path === "/api/together/leave") {
      if (!this.room) {
        return jsonResp({ ok: true });
      }
      const body = (await request.json().catch(() => ({}))) as {
        hostSecret?: string;
        name?: string;
      };
      if (body.hostSecret && body.hostSecret === this.room.hostSecret) {
        this.room = null;
        await this.state.storage.deleteAll();
      } else if (body.name) {
        delete this.room.listeners[sanitizeName(body.name, "")];
        await this.save();
      }
      return jsonResp({ ok: true });
    }

    return jsonResp({ error: "Not found" }, 404);
  }
}

function renderJoinPage(
  code: string,
  preview: {
    active: boolean;
    hostName?: string;
    listenerCount?: number;
    title?: string;
    artist?: string;
    artworkUrl?: string;
  }
): string {
  const safeCode = escapeHtml(code);
  const deepLink = `sela-together://sela-party.rifaldi0823666.workers.dev/${encodeURIComponent(code)}`;
  const safeHost = escapeHtml(preview.hostName || "Host Sela");
  const safeTitle = escapeHtml(preview.title || "Sesi Listen Together");
  const safeArtist = escapeHtml(preview.artist || "");
  const count = preview.listenerCount ?? 1;
  const art =
    preview.artworkUrl && /^https?:\/\//i.test(preview.artworkUrl)
      ? `<img class="art" src="${escapeHtml(preview.artworkUrl)}" alt="" />`
      : `<div class="art art-empty">♪</div>`;

  const statusHtml = preview.active
    ? `<span class="badge live">● LIVE · ${count} pendengar</span>`
    : `<span class="badge">Room belum aktif / berakhir</span>`;

  const subText = preview.active
    ? safeArtist
      ? `${safeArtist} · Host: ${safeHost}`
      : `Host: ${safeHost}`
    : `Buka aplikasi Sela untuk bergabung dengan kode ${safeCode}.`;

  return `<!doctype html>
<html lang="id">
<head>
<meta charset="utf-8"/>
<meta name="viewport" content="width=device-width,initial-scale=1"/>
<title>${safeTitle} — Sela Listen Together</title>
<meta property="og:title" content="${safeTitle} — Sela Listen Together"/>
<meta property="og:description" content="Gabung room ${safeCode} bareng ${safeHost} di Sela Music Player."/>
<style>
  :root{--bg:#0b0d12;--card:rgba(20,23,31,.82);--txt:#f4f6fb;--muted:#98a2b3;--acc:#a8c9f5;}
  *{box-sizing:border-box}
  body{margin:0;min-height:100vh;background:radial-gradient(circle at 20% 0%,rgba(168,201,245,.18),transparent 52%),radial-gradient(circle at 90% 100%,rgba(123,156,255,.14),transparent 48%),var(--bg);color:var(--txt);font-family:system-ui,-apple-system,Segoe UI,Roboto,sans-serif;display:flex;align-items:center;justify-content:center;padding:24px}
  .card{width:100%;max-width:420px;background:var(--card);border:1px solid rgba(255,255,255,.12);border-radius:26px;padding:24px;backdrop-filter:blur(22px);box-shadow:0 24px 60px rgba(0,0,0,.55);display:flex;flex-direction:column;gap:16px;text-align:center}
  .brand{display:flex;align-items:center;justify-content:center;gap:8px;font-weight:700;font-size:15px;letter-spacing:-.01em;color:var(--muted)}
  .badge{align-self:center;font-size:11.5px;font-weight:700;padding:5px 12px;border-radius:999px;background:rgba(255,255,255,.08);color:var(--muted);border:1px solid rgba(255,255,255,.12)}
  .badge.live{background:rgba(110,231,183,.14);color:#6ee7b7;border-color:rgba(110,231,183,.32)}
  .art{width:180px;height:180px;border-radius:20px;object-fit:cover;margin:4px auto;background:#12151d;box-shadow:0 16px 38px rgba(0,0,0,.45)}
  .art-empty{display:grid;place-items:center;font-size:54px;color:var(--acc)}
  h1{margin:0;font-size:21px;line-height:1.25;letter-spacing:-.02em}
  p{margin:0;font-size:13.5px;color:var(--muted)}
  .code{font-family:ui-monospace,SFMono-Regular,Consolas,monospace;font-size:18px;font-weight:800;letter-spacing:.12em;padding:12px;border-radius:14px;background:rgba(255,255,255,.06);border:1px solid rgba(255,255,255,.1)}
  .btn{display:flex;align-items:center;justify-content:center;text-decoration:none;border:0;border-radius:999px;padding:13px 18px;font-size:14px;font-weight:700;cursor:pointer;transition:transform .12s ease}
  .btn:active{transform:scale(.97)}
  .btn.primary{background:var(--acc);color:#09192b}
  .btn.secondary{background:rgba(255,255,255,.08);color:var(--txt);border:1px solid rgba(255,255,255,.14)}
  .row{display:flex;gap:10px}
  .row .btn{flex:1;padding:11px 14px;font-size:13px}
</style>
</head>
<body>
  <div class="card">
    <div class="brand">Sela Music · Listen Together</div>
    ${statusHtml}
    ${art}
    <div>
      <h1>${safeTitle}</h1>
      <p>${subText}</p>
    </div>
    <div class="code">${safeCode}</div>
    <a class="btn primary" href="${deepLink}">Buka di Aplikasi Sela</a>
    <div class="row">
      <button class="btn secondary" onclick="copyCode()">Salin Kode</button>
      <a class="btn secondary" href="${SITE_ORIGIN}">Download Sela</a>
    </div>
  </div>
  <script>
    function copyCode(){
      navigator.clipboard?.writeText(${JSON.stringify(code)});
      const b = document.querySelector('.row button');
      if(b){ b.textContent = 'Tersalin!'; setTimeout(() => b.textContent = 'Salin Kode', 1800); }
    }
  </script>
</body>
</html>`;
}
