//! NaviMusic Android: the app's MediaSession (notification, lock screen, headset, and
//! other apps reading what plays) lives in Kotlin. This side calls `mediaMetadata` and
//! `mediaPlayback` of the app object (`com.navimusic.ytm.NaviApp`, which ndk-context
//! holds), and the session's buttons come back through `MainActivity.mediaEvent`.

use std::sync::Mutex;
use std::time::Duration;

use jni::objects::{JClass, JObject, JValue};
use jni::sys::{jint, jlong};
use jni::JNIEnv;

use crate::{MediaControlEvent, MediaMetadata, MediaPlayback, MediaPosition, PlatformConfig, SeekDirection};

#[derive(Debug)]
pub struct Error(String);

impl std::fmt::Display for Error {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> Result<(), std::fmt::Error> {
        f.write_str(&self.0)
    }
}

impl std::error::Error for Error {}

type Handler = Box<dyn Fn(MediaControlEvent) + Send>;
static HANDLER: Mutex<Option<Handler>> = Mutex::new(None);

pub struct MediaControls;

/// Call `name(sig)` on the app object, on a thread attached to the VM.
fn call(name: &str, sig: &str, args: impl FnOnce(&mut JNIEnv) -> jni::errors::Result<Vec<JObject<'static>>>, prims: &[JValue]) -> Result<(), Error> {
    let ctx = ndk_context::android_context();
    // SAFETY: the VM and activity pointers come from android-activity and live as long as the app.
    let vm = unsafe { jni::JavaVM::from_raw(ctx.vm().cast()) }.map_err(|e| Error(e.to_string()))?;
    let mut env = vm.attach_current_thread_permanently().map_err(|e| Error(e.to_string()))?;
    let act = unsafe { JObject::from_raw(ctx.context().cast()) };
    let res = (|| {
        let objs = args(&mut env)?;
        let mut vals: Vec<JValue> = objs.iter().map(JValue::Object).collect();
        vals.extend_from_slice(prims);
        env.call_method(&act, name, sig, &vals)?;
        for o in objs {
            env.delete_local_ref(o)?;
        }
        Ok::<(), jni::errors::Error>(())
    })();
    if let Err(e) = res {
        let mut ex = String::new();
        if let Ok(o) = env.exception_occurred() {
            let _ = env.exception_clear();
            if !o.is_null() {
                if let Ok(s) = env.call_method(&o, "toString", "()Ljava/lang/String;", &[]).and_then(|v| v.l()) {
                    if let Ok(s) = env.get_string(&jni::objects::JString::from(s)) {
                        ex = s.into();
                    }
                }
                let _ = env.exception_clear();
            }
        }
        log::warn!("media session: {name}: {e} {ex}");
        return Err(Error(format!("{name}: {e}")));
    }
    Ok(())
}

impl MediaControls {
    pub fn new(_config: PlatformConfig) -> Result<Self, Error> {
        log::info!("media session: on");
        Ok(Self)
    }

    pub fn attach<F>(&mut self, event_handler: F) -> Result<(), Error>
    where
        F: Fn(MediaControlEvent) + Send + 'static,
    {
        *HANDLER.lock().unwrap() = Some(Box::new(event_handler));
        Ok(())
    }

    pub fn detach(&mut self) -> Result<(), Error> {
        *HANDLER.lock().unwrap() = None;
        Ok(())
    }

    /// 0 stopped, 1 paused, 2 playing; the position in ms, or -1.
    pub fn set_playback(&mut self, playback: MediaPlayback) -> Result<(), Error> {
        let ms = |p: Option<MediaPosition>| p.map_or(-1, |p| p.0.as_millis() as jlong);
        let (state, pos) = match playback {
            MediaPlayback::Stopped => (0, -1),
            MediaPlayback::Paused { progress } => (1, ms(progress)),
            MediaPlayback::Playing { progress } => (2, ms(progress)),
        };
        call("mediaPlayback", "(IJ)V", |_| Ok(Vec::new()), &[JValue::Int(state), JValue::Long(pos)])
    }

    pub fn set_metadata(&mut self, metadata: MediaMetadata) -> Result<(), Error> {
        let dur = metadata.duration.map_or(-1, |d| d.as_millis() as jlong);
        let texts = [metadata.title, metadata.artist, metadata.album, metadata.cover_url].map(|s| s.unwrap_or_default().to_owned());
        call(
            "mediaMetadata",
            "(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;J)V",
            move |env| {
                let mut v = Vec::new();
                for t in &texts {
                    let s = env.new_string(t)?;
                    // SAFETY: a local reference, deleted after the call.
                    v.push(unsafe { JObject::from_raw(s.into_raw()) });
                }
                Ok(v)
            },
            &[JValue::Long(dur)],
        )
    }
}

/// From the MediaSession: 1 play, 2 pause, 3 toggle, 4 next, 5 previous, 6 stop,
/// 7 seek to `value` ms, 8 forward, 9 backward.
#[no_mangle]
pub extern "system" fn Java_com_navimusic_ytm_MainActivity_mediaEvent(_env: JNIEnv, _class: JClass, kind: jint, value: jlong) {
    let event = match kind {
        1 => MediaControlEvent::Play,
        2 => MediaControlEvent::Pause,
        3 => MediaControlEvent::Toggle,
        4 => MediaControlEvent::Next,
        5 => MediaControlEvent::Previous,
        6 => MediaControlEvent::Stop,
        7 => MediaControlEvent::SetPosition(MediaPosition(Duration::from_millis(value.max(0) as u64))),
        8 => MediaControlEvent::Seek(SeekDirection::Forward),
        9 => MediaControlEvent::Seek(SeekDirection::Backward),
        _ => return,
    };
    if let Some(h) = &*HANDLER.lock().unwrap() {
        h(event);
    }
}
