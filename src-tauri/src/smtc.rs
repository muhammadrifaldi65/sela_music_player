use crate::library::Track;
use std::sync::Mutex;

#[cfg(windows)]
mod platform {
    use super::*;
    use tauri::AppHandle;
    use windows::{
        core::{factory, HSTRING},
        Foundation::{TypedEventHandler, Uri},
        Media::{
            MediaPlaybackStatus, MediaPlaybackType, SystemMediaTransportControls,
            SystemMediaTransportControlsButton,
            SystemMediaTransportControlsButtonPressedEventArgs,
        },
        Storage::Streams::RandomAccessStreamReference,
        Win32::{Foundation::HWND, System::WinRT::ISystemMediaTransportControlsInterop},
    };

    pub struct SmtcInner {
        controls: SystemMediaTransportControls,
        last_track_id: Option<String>,
        last_paused: Option<bool>,
    }

    pub struct SmtcState(Mutex<Option<SmtcInner>>);

    impl SmtcState {
        pub fn new(hwnd: isize, app: AppHandle) -> Self {
            let inner = (|| -> windows::core::Result<SmtcInner> {
                let interop: ISystemMediaTransportControlsInterop =
                    factory::<SystemMediaTransportControls, ISystemMediaTransportControlsInterop>()?;
                let controls: SystemMediaTransportControls = unsafe {
                    interop.GetForWindow(HWND(hwnd as *mut std::ffi::c_void))?
                };
                controls.SetIsEnabled(true)?;
                controls.SetIsPlayEnabled(true)?;
                controls.SetIsPauseEnabled(true)?;
                controls.SetIsNextEnabled(true)?;
                controls.SetIsPreviousEnabled(true)?;
                controls.SetPlaybackStatus(MediaPlaybackStatus::Stopped)?;

                let app_handle = app.clone();
                let handler = TypedEventHandler::<
                    SystemMediaTransportControls,
                    SystemMediaTransportControlsButtonPressedEventArgs,
                >::new(move |_sender, args| {
                    if let Some(args) = args.as_ref() {
                        if let Ok(button) = args.Button() {
                            match button {
                                SystemMediaTransportControlsButton::Play => {
                                    let _ = crate::desktop::set_paused_sync(false, app_handle.clone());
                                }
                                SystemMediaTransportControlsButton::Pause => {
                                    let _ = crate::desktop::set_paused_sync(true, app_handle.clone());
                                }
                                SystemMediaTransportControlsButton::Next => {
                                    crate::desktop::hotkey(&app_handle, 1);
                                }
                                SystemMediaTransportControlsButton::Previous => {
                                    crate::desktop::hotkey(&app_handle, 2);
                                }
                                _ => {}
                            }
                        }
                    }
                    Ok(())
                });
                let _ = controls.ButtonPressed(&handler);
                Ok(SmtcInner {
                    controls,
                    last_track_id: None,
                    last_paused: None,
                })
            })();
            if let Err(error) = &inner {
                eprintln!("SMTC init skipped: {error}");
            }
            Self(Mutex::new(inner.ok()))
        }

        pub fn update(&self, track: Option<&Track>, paused: bool) {
            let Ok(mut slot) = self.0.lock() else {
                return;
            };
            let Some(inner) = slot.as_mut() else {
                return;
            };
            let next_id = track.map(|t| t.id.clone());
            if inner.last_track_id == next_id && inner.last_paused == Some(paused) {
                return;
            }
            let status = match track {
                None => MediaPlaybackStatus::Stopped,
                Some(_) if paused => MediaPlaybackStatus::Paused,
                Some(_) => MediaPlaybackStatus::Playing,
            };
            let _ = inner.controls.SetPlaybackStatus(status);
            if inner.last_track_id != next_id {
                if let Ok(updater) = inner.controls.DisplayUpdater() {
                    if let Some(track) = track {
                        let _ = updater.SetType(MediaPlaybackType::Music);
                        if let Ok(props) = updater.MusicProperties() {
                            let _ = props.SetTitle(&HSTRING::from(track.title.as_str()));
                            let artist = track.channel.as_deref().unwrap_or("Sela");
                            let _ = props.SetArtist(&HSTRING::from(artist));
                        }
                        let art_url = format!("https://i.ytimg.com/vi/{}/hqdefault.jpg", track.id);
                        if let Ok(uri) = Uri::CreateUri(&HSTRING::from(art_url)) {
                            if let Ok(thumb) = RandomAccessStreamReference::CreateFromUri(&uri) {
                                let _ = updater.SetThumbnail(&thumb);
                            }
                        }
                        let _ = updater.Update();
                    } else {
                        let _ = updater.ClearAll();
                        let _ = updater.Update();
                    }
                }
            }
            inner.last_track_id = next_id;
            inner.last_paused = Some(paused);
        }
    }
}

#[cfg(not(windows))]
mod platform {
    use super::*;
    use tauri::AppHandle;

    pub struct SmtcState(Mutex<()>);

    impl SmtcState {
        pub fn new(_hwnd: isize, _app: AppHandle) -> Self {
            Self(Mutex::new(()))
        }
        pub fn update(&self, _track: Option<&Track>, _paused: bool) {}
    }
}

pub use platform::SmtcState;
