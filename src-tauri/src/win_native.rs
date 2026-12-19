//! Windows Native integration for Sela:
//! 1. Taskbar Hover Thumbnail Controls (`ITaskbarList3`: Previous / Play-Pause / Next)
//! 2. Prevent System Idle Sleep while playing (`PowerCreateRequest`)
//! 3. Auto-Pause when other media apps play (Windows SMTC session watcher)
//! 4. Dynamic Window Title (`Song — Artist · Sela`)

use crate::library::Track;
use std::sync::Mutex;
use tauri::{AppHandle, Manager};

static LAST_TITLE: Mutex<String> = Mutex::new(String::new());

/// Update the main window title, taskbar button state, and sleep prevention request.
/// Safe to call from any thread.
pub fn sync_playback(app: &AppHandle, track: Option<&Track>, playing: bool) {
    let title = match (track, playing) {
        (Some(t), true) => match t.channel.as_deref().map(str::trim).filter(|c| !c.is_empty()) {
            Some(ch) => format!("{} — {} · Sela", t.title, ch),
            None => format!("{} · Sela", t.title),
        },
        _ => "Sela".to_string(),
    };
    let should_update_title = {
        let mut last = LAST_TITLE.lock().unwrap_or_else(|e| e.into_inner());
        if *last == title {
            false
        } else {
            *last = title.clone();
            true
        }
    };
    if should_update_title {
        let handle = app.clone();
        let _ = app.run_on_main_thread(move || {
            if let Some(window) = handle.get_webview_window("main") {
                let _ = window.set_title(&title);
            }
        });
    }

    let allow_inhibit = app
        .try_state::<crate::settings::SettingsState>()
        .and_then(|s| s.0.lock().ok().map(|v| v.prevent_sleep))
        .unwrap_or(true);

    #[cfg(windows)]
    {
        taskbar::set_playing(app, playing);
        inhibit::set_playing(playing && allow_inhibit);
    }
    #[cfg(not(windows))]
    {
        let _ = allow_inhibit;
    }
}

/// Initialize Windows taskbar thumbnail controls and auto-pause watcher.
/// Call from `desktop::setup` on the main thread.
pub fn init(app: &AppHandle) {
    #[cfg(windows)]
    {
        taskbar::init(app);
        autopause::spawn(app.clone());
    }
    #[cfg(not(windows))]
    {
        let _ = app;
    }
}

/// Returns `true` on Windows when another application (such as Discord, Teams, Zoom,
/// or in-game voice chat) has an active microphone/voice capture session.
/// Used to prevent WASAPI Exclusive mode from locking the headset endpoint and forcing
/// voice chat output onto fallback speakers.
pub fn is_voice_capture_active() -> bool {
    #[cfg(windows)]
    {
        voice_guard::is_capture_active()
    }
    #[cfg(not(windows))]
    {
        false
    }
}

/// Refresh sleep-inhibit state when settings change.
pub fn refresh_inhibit_from_settings(app: &AppHandle, playing: bool) {
    let allow_inhibit = app
        .try_state::<crate::settings::SettingsState>()
        .and_then(|s| s.0.lock().ok().map(|v| v.prevent_sleep))
        .unwrap_or(true);
    #[cfg(windows)]
    inhibit::set_playing(playing && allow_inhibit);
    #[cfg(not(windows))]
    {
        let _ = allow_inhibit;
    }
}

#[cfg(windows)]
mod taskbar {
    use std::cell::RefCell;
    use std::sync::atomic::{AtomicU32, Ordering};
    use tauri::{AppHandle, Manager};
    use windows::core::w;
    use windows::Win32::Foundation::{HWND, LPARAM, LRESULT, WPARAM};
    use windows::Win32::Graphics::Gdi::{
        CreateBitmap, CreateDIBSection, DeleteObject, BITMAPINFO, BITMAPINFOHEADER, BI_RGB,
        DIB_RGB_COLORS, HGDIOBJ,
    };
    use windows::Win32::System::Com::{
        CoCreateInstance, CoInitializeEx, CLSCTX_ALL, COINIT_APARTMENTTHREADED,
    };
    use windows::Win32::UI::Shell::{
        DefSubclassProc, ITaskbarList3, SetWindowSubclass, TaskbarList, THBF_ENABLED, THBN_CLICKED,
        THB_FLAGS, THB_ICON, THB_TOOLTIP, THUMBBUTTON,
    };
    use windows::Win32::UI::WindowsAndMessaging::{
        CreateIconIndirect, GetSystemMetrics, IsWindowVisible, RegisterWindowMessageW, HICON,
        ICONINFO, SM_CXSMICON, SM_CYSMICON, WM_COMMAND,
    };

    const ID_PREV: u32 = 1;
    const ID_PLAY_PAUSE: u32 = 2;
    const ID_NEXT: u32 = 3;
    const SUBCLASS_ID: usize = 0x53_45_4C_41;

    static BUTTON_CREATED: AtomicU32 = AtomicU32::new(0);

    struct Bar {
        app: AppHandle,
        hwnd: HWND,
        icons: [HICON; 4],
        list: Option<ITaskbarList3>,
        playing: bool,
    }

    thread_local! {
        static BAR: RefCell<Option<Bar>> = const { RefCell::new(None) };
    }

    pub fn init(app: &AppHandle) {
        let Some(hwnd) = app.get_webview_window("main").and_then(|w| w.hwnd().ok()) else {
            return;
        };
        let Some(icons) = make_icons() else {
            return;
        };
        BUTTON_CREATED.store(
            unsafe { RegisterWindowMessageW(w!("TaskbarButtonCreated")) },
            Ordering::Relaxed,
        );
        BAR.with(|b| {
            *b.borrow_mut() = Some(Bar {
                app: app.clone(),
                hwnd,
                icons,
                list: None,
                playing: false,
            });
        });
        unsafe {
            let _ = SetWindowSubclass(hwnd, Some(subclass_proc), SUBCLASS_ID, 0);
        }
        if unsafe { IsWindowVisible(hwnd) }.as_bool() {
            attach();
        }
    }

    pub fn set_playing(app: &AppHandle, playing: bool) {
        let _ = app.run_on_main_thread(move || {
            let Some((list, hwnd, icons)) = BAR.with(|b| {
                let mut bar = b.borrow_mut();
                let bar = bar.as_mut()?;
                if bar.playing == playing {
                    return None;
                }
                bar.playing = playing;
                Some((bar.list.clone()?, bar.hwnd, bar.icons))
            }) else {
                return;
            };
            let _ = unsafe { list.ThumbBarUpdateButtons(hwnd, &buttons(&icons, playing)) };
        });
    }

    fn attach() {
        let Some((hwnd, icons, playing)) =
            BAR.with(|b| b.borrow().as_ref().map(|x| (x.hwnd, x.icons, x.playing)))
        else {
            return;
        };
        let _ = unsafe { CoInitializeEx(None, COINIT_APARTMENTTHREADED) };
        let Ok(list): windows::core::Result<ITaskbarList3> =
            (unsafe { CoCreateInstance(&TaskbarList, None, CLSCTX_ALL) })
        else {
            return;
        };
        unsafe {
            if list.HrInit().is_err() {
                return;
            }
            let btns = buttons(&icons, playing);
            if list.ThumbBarAddButtons(hwnd, &btns).is_err()
                && list.ThumbBarUpdateButtons(hwnd, &btns).is_err()
            {
                return;
            }
        }
        BAR.with(|b| {
            if let Some(bar) = b.borrow_mut().as_mut() {
                bar.list = Some(list);
            }
        });
    }

    unsafe extern "system" fn subclass_proc(
        hwnd: HWND,
        umsg: u32,
        wparam: WPARAM,
        lparam: LPARAM,
        _id: usize,
        _data: usize,
    ) -> LRESULT {
        std::panic::catch_unwind(|| {
            let created = BUTTON_CREATED.load(Ordering::Relaxed);
            if created != 0 && umsg == created {
                attach();
            } else if umsg == WM_COMMAND && ((wparam.0 >> 16) as u32 & 0xffff) == THBN_CLICKED {
                let action = match (wparam.0 & 0xffff) as u32 {
                    ID_PREV => Some(2usize),
                    ID_PLAY_PAUSE => Some(0usize),
                    ID_NEXT => Some(1usize),
                    _ => None,
                };
                if let Some(action) = action {
                    let app = BAR.with(|b| b.borrow().as_ref().map(|bar| bar.app.clone()));
                    if let Some(app) = app {
                        // Dispatch off the Win32 subclass proc so it never stalls the message loop.
                        tauri::async_runtime::spawn_blocking(move || {
                            crate::desktop::hotkey(&app, action);
                        });
                    }
                    return LRESULT(0);
                }
            }
            unsafe { DefSubclassProc(hwnd, umsg, wparam, lparam) }
        })
        .unwrap_or(LRESULT(0))
    }

    fn buttons(icons: &[HICON; 4], playing: bool) -> [THUMBBUTTON; 3] {
        let (mid, tip) = if playing {
            (icons[2], "Pause")
        } else {
            (icons[1], "Play")
        };
        [
            button(ID_PREV, icons[0], "Previous"),
            button(ID_PLAY_PAUSE, mid, tip),
            button(ID_NEXT, icons[3], "Next"),
        ]
    }

    fn button(id: u32, icon: HICON, tip: &str) -> THUMBBUTTON {
        let mut b = THUMBBUTTON {
            dwMask: THB_ICON | THB_TOOLTIP | THB_FLAGS,
            iId: id,
            hIcon: icon,
            dwFlags: THBF_ENABLED,
            ..Default::default()
        };
        for (slot, c) in b.szTip.iter_mut().zip(tip.encode_utf16()) {
            *slot = c;
        }
        b
    }

    type Glyph = fn(f32, f32) -> bool;

    fn play_glyph(x: f32, y: f32) -> bool {
        (0.28..=0.76).contains(&x) && (y - 0.5).abs() <= 0.32 * (0.76 - x) / 0.48
    }

    fn pause_glyph(x: f32, y: f32) -> bool {
        (0.20..=0.80).contains(&y)
            && ((0.28..=0.43).contains(&x) || (0.57..=0.72).contains(&x))
    }

    fn next_glyph(x: f32, y: f32) -> bool {
        ((0.20..=0.62).contains(&x) && (y - 0.5).abs() <= 0.32 * (0.62 - x) / 0.42)
            || ((0.68..=0.80).contains(&x) && (0.20..=0.80).contains(&y))
    }

    fn prev_glyph(x: f32, y: f32) -> bool {
        next_glyph(1.0 - x, y)
    }

    fn make_icons() -> Option<[HICON; 4]> {
        let w = unsafe { GetSystemMetrics(SM_CXSMICON) }.max(16);
        let h = unsafe { GetSystemMetrics(SM_CYSMICON) }.max(16);
        let glyphs: [Glyph; 4] = [prev_glyph, play_glyph, pause_glyph, next_glyph];
        let mut out = [HICON::default(); 4];
        for (slot, glyph) in out.iter_mut().zip(glyphs) {
            *slot = make_icon(w, h, glyph)?;
        }
        Some(out)
    }

    fn make_icon(w: i32, h: i32, glyph: Glyph) -> Option<HICON> {
        const SS: i32 = 4;
        let mut pixels = vec![0u32; (w * h) as usize];
        for py in 0..h {
            for px in 0..w {
                let mut hits = 0;
                for sy in 0..SS {
                    for sx in 0..SS {
                        let x = (px as f32 + (sx as f32 + 0.5) / SS as f32) / w as f32;
                        let y = (py as f32 + (sy as f32 + 0.5) / SS as f32) / h as f32;
                        hits += glyph(x, y) as i32;
                    }
                }
                let a = (hits * 255 / (SS * SS)) as u32;
                pixels[(py * w + px) as usize] = (a << 24) | (a << 16) | (a << 8) | a;
            }
        }
        icon_from_bgra(&pixels, w, h)
    }

    fn icon_from_bgra(pixels: &[u32], w: i32, h: i32) -> Option<HICON> {
        if pixels.len() != (w as usize) * (h as usize) {
            return None;
        }
        let mut bmi = BITMAPINFO::default();
        bmi.bmiHeader.biSize = std::mem::size_of::<BITMAPINFOHEADER>() as u32;
        bmi.bmiHeader.biWidth = w;
        bmi.bmiHeader.biHeight = -h;
        bmi.bmiHeader.biPlanes = 1;
        bmi.bmiHeader.biBitCount = 32;
        bmi.bmiHeader.biCompression = BI_RGB.0;

        unsafe {
            let mut bits = std::ptr::null_mut();
            let color = CreateDIBSection(None, &bmi, DIB_RGB_COLORS, &mut bits, None, 0).ok()?;
            std::ptr::copy_nonoverlapping(pixels.as_ptr(), bits.cast::<u32>(), pixels.len());
            let mask_bytes = vec![0u8; (((w + 15) / 16) * 2 * h) as usize];
            let mask = CreateBitmap(w, h, 1, 1, Some(mask_bytes.as_ptr().cast()));
            let info = ICONINFO {
                fIcon: true.into(),
                xHotspot: 0,
                yHotspot: 0,
                hbmMask: mask,
                hbmColor: color,
            };
            let icon = CreateIconIndirect(&info).ok();
            let _ = DeleteObject(HGDIOBJ(color.0));
            let _ = DeleteObject(HGDIOBJ(mask.0));
            icon
        }
    }
}

#[cfg(windows)]
mod inhibit {
    use std::sync::Mutex;
    use windows::core::{w, PWSTR};
    use windows::Win32::Foundation::HANDLE;
    use windows::Win32::System::Power::{
        PowerClearRequest, PowerCreateRequest, PowerRequestExecutionRequired,
        PowerRequestSystemRequired, PowerSetRequest, POWER_REQUEST_TYPE,
    };
    use windows::Win32::System::Threading::{
        POWER_REQUEST_CONTEXT_SIMPLE_STRING, REASON_CONTEXT, REASON_CONTEXT_0,
    };

    const KINDS: [POWER_REQUEST_TYPE; 2] =
        [PowerRequestSystemRequired, PowerRequestExecutionRequired];

    struct Request(HANDLE);
    unsafe impl Send for Request {}

    static STATE: Mutex<Option<(Request, bool)>> = Mutex::new(None);

    pub fn set_playing(playing: bool) {
        let mut state = STATE.lock().unwrap_or_else(|e| e.into_inner());
        if state.is_none() && playing {
            if let Ok(h) = create() {
                *state = Some((Request(h), false));
            }
        }
        let Some((req, held)) = state.as_mut() else {
            return;
        };
        if *held == playing {
            return;
        }
        *held = playing;
        for kind in KINDS {
            unsafe {
                let _ = if playing {
                    PowerSetRequest(req.0, kind)
                } else {
                    PowerClearRequest(req.0, kind)
                };
            }
        }
    }

    fn create() -> windows::core::Result<HANDLE> {
        let reason = REASON_CONTEXT {
            Version: 0,
            Flags: POWER_REQUEST_CONTEXT_SIMPLE_STRING,
            Reason: REASON_CONTEXT_0 {
                SimpleReasonString: PWSTR(w!("Sela playing music").as_ptr().cast_mut()),
            },
        };
        unsafe { PowerCreateRequest(&reason) }
    }
}

#[cfg(windows)]
mod autopause {
    use std::time::{Duration, Instant};
    use tauri::{AppHandle, Manager};
    use windows::Media::Control::{
        GlobalSystemMediaTransportControlsSessionManager as SessionManager,
        GlobalSystemMediaTransportControlsSessionPlaybackStatus as SessionStatus,
    };
    use windows::Win32::System::Com::{CoInitializeEx, COINIT_MULTITHREADED};

    const POLL: Duration = Duration::from_secs(1);

    pub fn spawn(app: AppHandle) {
        let _ = std::thread::Builder::new()
            .name("sela-autopause".into())
            .spawn(move || run(app));
    }

    fn enabled(app: &AppHandle) -> bool {
        app.try_state::<crate::settings::SettingsState>()
            .and_then(|s| s.0.lock().ok().map(|v| v.auto_pause_other_apps))
            .unwrap_or(false)
    }

    fn is_own_session(id: &str) -> bool {
        let lower = id.to_ascii_lowercase();
        lower.contains("sela")
    }

    fn other_app_playing(manager: &SessionManager) -> bool {
        let Ok(sessions) = manager.GetSessions() else {
            return false;
        };
        for session in sessions {
            let Ok(id) = session.SourceAppUserModelId() else {
                continue;
            };
            if is_own_session(&id.to_string()) {
                continue;
            }
            let playing = session
                .GetPlaybackInfo()
                .and_then(|info| info.PlaybackStatus())
                .map(|status| status == SessionStatus::Playing)
                .unwrap_or(false);
            if playing {
                return true;
            }
        }
        false
    }

    fn run(app: AppHandle) {
        while !enabled(&app) {
            std::thread::sleep(POLL);
        }
        let _ = unsafe { CoInitializeEx(None, COINIT_MULTITHREADED) };
        let Ok(manager) = SessionManager::RequestAsync().and_then(|op| op.join()) else {
            return;
        };

        let mut auto_paused = false;
        let mut quiet_since: Option<Instant> = None;

        loop {
            std::thread::sleep(POLL);
            if !enabled(&app) {
                auto_paused = false;
                quiet_since = None;
                continue;
            }
            let external_playing = other_app_playing(&manager);
            if external_playing {
                quiet_since = None;
                if !auto_paused && crate::desktop::is_currently_playing(&app) {
                    if crate::desktop::set_paused_sync(true, app.clone()).is_ok() {
                        auto_paused = true;
                    }
                }
            } else if auto_paused {
                // If user manually resumed while external was silent or started playing again, clear flag
                if crate::desktop::is_currently_playing(&app) {
                    auto_paused = false;
                    quiet_since = None;
                    continue;
                }
                let since = *quiet_since.get_or_insert_with(Instant::now);
                if since.elapsed() >= Duration::from_millis(1200) {
                    let _ = crate::desktop::set_paused_sync(false, app.clone());
                    auto_paused = false;
                    quiet_since = None;
                }
            }
        }
    }
}

#[cfg(windows)]
mod voice_guard {
    use windows::Win32::Media::Audio::{
        eCapture, eCommunications, eConsole, AudioSessionStateActive, IAudioSessionManager2,
        IMMDeviceEnumerator, MMDeviceEnumerator,
    };
    use windows::Win32::System::Com::{
        CoCreateInstance, CoInitializeEx, CLSCTX_ALL, COINIT_MULTITHREADED,
    };

    pub fn is_capture_active() -> bool {
        unsafe {
            let _ = CoInitializeEx(None, COINIT_MULTITHREADED);
            let Ok(enumerator): windows::core::Result<IMMDeviceEnumerator> =
                CoCreateInstance(&MMDeviceEnumerator, None, CLSCTX_ALL)
            else {
                return false;
            };
            for role in [eCommunications, eConsole] {
                let Ok(device) = enumerator.GetDefaultAudioEndpoint(eCapture, role) else {
                    continue;
                };
                let Ok(mgr): windows::core::Result<IAudioSessionManager2> =
                    device.Activate(CLSCTX_ALL, None)
                else {
                    continue;
                };
                let Ok(sessions) = mgr.GetSessionEnumerator() else {
                    continue;
                };
                let count = sessions.GetCount().unwrap_or(0);
                for idx in 0..count {
                    let Ok(ctrl) = sessions.GetSession(idx) else {
                        continue;
                    };
                    if let Ok(state) = ctrl.GetState() {
                        if state == AudioSessionStateActive {
                            return true;
                        }
                    }
                }
            }
            false
        }
    }
}
