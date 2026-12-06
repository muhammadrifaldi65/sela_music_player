import { useTranslation, t as tr, errorText } from "./i18n";
import { useEffect, useRef, useState } from "react";
import { invoke } from "@tauri-apps/api/core";
import { playTrack, playback, type Entry } from "./playback";
import { showToast } from "./toast";
export function Queue() {
  const { t: tr, locale } = useTranslation();
  const [entries, setEntries] = useState<Entry[]>([]),
    [error, setError] = useState("");
  const [state, setState] = useState(playback.state);
  const [changing, setChanging] = useState(false);
  const [savingOpen, setSavingOpen] = useState(false);
  const [saveName, setSaveName] = useState("");
  const refreshRequest = useRef(0);
  useEffect(() => {
    const update = () => setState(playback.state);
    window.addEventListener("playback-state", update);
    return () => window.removeEventListener("playback-state", update);
  }, []);
  async function refresh() {
    const request = ++refreshRequest.current;
    try {
      const next = await invoke<Entry[]>("queue_entries");
      if (request !== refreshRequest.current) return;
      setEntries(next); setError("");
    } catch (e) {
      if (request === refreshRequest.current) setError(errorText(e));
    }
  }
  useEffect(() => {
    void refresh();
    const changed = () => void refresh();
    window.addEventListener("queue-changed", changed);
    return () => {
      refreshRequest.current++;
      window.removeEventListener("queue-changed", changed);
    };
  }, []);
  async function move(from: number, to: number) {
    if (from === to) return;
    const next = [...entries];
    const [entry] = next.splice(from, 1);
    next.splice(to, 0, entry);
    try {
      await invoke("reorder_queue", { ids: next.map((e) => e.entry_id) });
      window.dispatchEvent(new Event("queue-changed"));
    } catch (e) {
      setError(errorText(e));
    }
  }
  return (
    <section className="queue-panel" aria-label={tr("Antrean")}>
      <div className="queue-panel-header">
        <h2>{tr("Antrean")}</h2>
        <div className="queue-header-actions">
          <button
            type="button"
            className="queue-shuffle-btn"
            disabled={entries.length < 2}
            onClick={async () => {
              try {
                await invoke("shuffle_queue");
                window.dispatchEvent(new Event("queue-changed"));
                showToast(tr("Antrean diacak."));
                setError("");
              } catch (e) {
                setError(errorText(e));
              }
            }}
          >
            {tr("Acak")}
          </button>
          <button
            type="button"
            className="queue-shuffle-btn"
            disabled={entries.length === 0}
            onClick={() => {
              setSaveName(tr("Antrean Sela"));
              setSavingOpen((v) => !v);
            }}
          >
            {tr("Simpan playlist")}
          </button>
          <button
            type="button"
            className="queue-shuffle-btn queue-clear-btn"
            disabled={entries.length < 2}
            onClick={async () => {
              try {
                const removed = await invoke<number>("clear_upcoming_queue");
                window.dispatchEvent(new Event("queue-changed"));
                if (removed > 0) {
                  showToast(
                    tr("{count} lagu berikutnya dihapus dari antrean.", {
                      count: removed,
                    }),
                  );
                }
                setError("");
              } catch (e) {
                setError(errorText(e));
              }
            }}
          >
            {tr("Bersihkan")}
          </button>
        </div>
      </div>
      {savingOpen && (
        <form
          className="queue-save-inline"
          onSubmit={async (event) => {
            event.preventDefault();
            const clean = saveName.trim();
            if (!clean) return;
            try {
              await invoke<number>("save_queue_as_playlist", { name: clean });
              window.dispatchEvent(new Event("library-changed"));
              showToast(
                tr("Antrean disimpan ke playlist “{name}”.", { name: clean }),
              );
              setSavingOpen(false);
              setError("");
            } catch (e) {
              setError(errorText(e));
            }
          }}
        >
          <input
            type="text"
            value={saveName}
            maxLength={120}
            required
            autoFocus
            placeholder={tr("Nama playlist baru")}
            aria-label={tr("Nama playlist baru")}
            onChange={(e) => setSaveName(e.target.value)}
          />
          <button type="submit" className="primary-button">
            {tr("Simpan")}
          </button>
          <button
            type="button"
            className="secondary-action-btn"
            onClick={() => setSavingOpen(false)}
          >
            {tr("Batal")}
          </button>
        </form>
      )}
      <label className="queue-autoplay">
        {tr("Putar otomatis")}
        <input type="checkbox" role="switch" checked={state?.autoplay ?? false} disabled={!state || changing}
          onChange={async (event) => {
            const autoplay = event.target.checked;
            setChanging(true);
            try {
              await invoke("set_playback_options", { repeat: state?.repeat ?? "off", autoplay });
              setState((value) => value ? { ...value, autoplay } : value);
              setError("");
            } catch (error) { setError(errorText(error)); }
            finally { setChanging(false); }
          }} />
      </label>
      {entries.length === 0 && <p>{tr("Tambahkan lagu dari pencarian.")}</p>}
      <ol>
        {entries.map((e, index) => (
          <li
            key={e.entry_id}
            className={state?.entryId === e.entry_id ? "queue-song is-playing" : "queue-song"}
            aria-current={state?.entryId === e.entry_id ? "true" : undefined}
            draggable
            onDragStart={(event) =>
              event.dataTransfer.setData("text/plain", String(e.entry_id))
            }
            onDragOver={(event) => event.preventDefault()}
            onDrop={(event) => {
              event.preventDefault();
              const from = entries.findIndex(
                (e) =>
                  e.entry_id ===
                  Number(event.dataTransfer.getData("text/plain")),
              );
              if (from >= 0) void move(from, index);
            }}
          >
            <span className="queue-number">{state?.entryId === e.entry_id ? "♪" : index + 1}</span>
            <img className="queue-artwork" src={`https://i.ytimg.com/vi/${encodeURIComponent(e.track.id)}/default.jpg`} alt="" loading="lazy" />
            <span className="queue-metadata"><strong>{e.track.title}</strong><span>{e.track.channel}</span></span>
            <div className="queue-song-actions">
              <button
                onClick={() =>
                  void playTrack(e.track, e.entry_id).catch((e) =>
                    setError(errorText(e)),
                  )
                }
              >
                {tr("Putar dari antrean")}
              </button>
              <button
                disabled={index === 0}
                onClick={() => void move(index, index - 1)}
              >
                {tr("Naik")}
              </button>
              <button
                disabled={index === entries.length - 1}
                onClick={() => void move(index, index + 1)}
              >
                {tr("Turun")}
              </button>
              <button
                onClick={async () => {
                  try {
                    await invoke("remove_queue_entry", { id: e.entry_id });
                    window.dispatchEvent(new Event("queue-changed"));
                  } catch (e) {
                    setError(errorText(e));
                  }
                }}
              >
                {tr("Hapus dari antrean")}
              </button>
            </div>
          </li>
        ))}
      </ol>
      {error && <p role="alert">{error}</p>}
    </section>
  );
}
