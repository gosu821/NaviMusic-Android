//! NaviMusic for Android: ytm-rs in a NativeActivity (eframe on winit's
//! android-native-activity). What only Java can do is in Kotlin (android/app):
//! the sign-in WebView, opening links, the foreground service and the MediaSession
//! (the media side is vendor/souvlaki's android platform). Rust calls the activity's
//! methods over JNI; Kotlin calls back the `Java_com_navimusic_ytm_MainActivity_*`
//! functions.

use std::path::PathBuf;
use std::sync::OnceLock;

use jni::JNIEnv;
use jni::objects::{JClass, JObject, JString, JValue};
use jni::sys::jint;
use winit::platform::android::activity::AndroidApp;

static APP: OnceLock<AndroidApp> = OnceLock::new();

/// The entry point android-activity calls on its own thread once the activity exists.
#[unsafe(no_mangle)]
fn android_main(app: AndroidApp) {
    // Once per process: eframe's event loop and the logger can't be made twice. A second
    // activity in a process whose first one is gone ends the process (MainActivity does
    // too), and Android starts it again clean.
    static STARTED: std::sync::atomic::AtomicBool = std::sync::atomic::AtomicBool::new(false);
    if STARTED.swap(true, std::sync::atomic::Ordering::SeqCst) {
        crash_note("started a second time in one process: restarting");
        std::process::exit(0);
    }
    let _ = APP.set(app);
    if let Err(e) = super::main() {
        log::error!("app ended: {e}");
        crash_note(&format!("app ended: {e}"));
    }
    // A desktop Quit ends the process; the activity has nothing to show without it.
    std::process::exit(0);
}

pub fn app() -> Option<AndroidApp> {
    APP.get().cloned()
}

/// The app's private files folder, as Kotlin gave it to `Core.start`.
static FILES: OnceLock<PathBuf> = OnceLock::new();

pub(crate) fn files_dir() -> PathBuf {
    if let Some(f) = FILES.get() {
        return f.clone();
    }
    APP.get().and_then(|a| a.internal_data_path()).unwrap_or_else(|| PathBuf::from("/data/local/tmp"))
}

pub mod engine;

/// A line for the activity to show at the next start (files/crash.txt).
pub(crate) fn crash_note(text: &str) {
    use std::io::Write;
    if let Ok(mut f) = std::fs::OpenOptions::new().create(true).append(true).open(files_dir().join("crash.txt")) {
        let _ = writeln!(f, "{text}");
    }
}

/// First thing in main: the app's private folders stand in for the home folder, and a
/// panic is written where the activity finds it.
pub fn init() {
    let base = files_dir();
    let cache = base.parent().map(|p| p.join("cache")).unwrap_or_else(|| base.join("cache"));
    let _ = std::fs::create_dir_all(&cache);
    let _ = std::fs::create_dir_all(base.join("ytm"));
    // SAFETY: no other thread of ours is running yet.
    unsafe {
        std::env::set_var("HOME", &base);
        std::env::set_var("TMPDIR", &cache);
        std::env::set_var("XDG_CACHE_HOME", &cache);
        std::env::set_var("XDG_DATA_HOME", base.join("share"));
        std::env::set_var("XDG_CONFIG_HOME", base.join("config"));
        if std::env::var_os("YTM_DATA_DIR").is_none() {
            std::env::set_var("YTM_DATA_DIR", base.join("ytm"));
        }
        // OpenSSL (native-tls) has no system CA folder here: Android's is in its own format.
        if std::env::var_os("SSL_CERT_DIR").is_none() {
            std::env::set_var("SSL_CERT_DIR", "/system/etc/security/cacerts");
        }
    }
    let default = std::panic::take_hook();
    std::panic::set_hook(Box::new(move |info| {
        let bt = std::backtrace::Backtrace::force_capture();
        crash_note(&format!("thread '{}' {info}\n{bt}", std::thread::current().name().unwrap_or("<unnamed>")));
        default(info);
    }));
}

/// Run `f` with this thread attached to the VM and the app object (NaviApp: what
/// android-activity gives native code is the Application, not the activity).
fn with_activity<R>(what: &str, f: impl FnOnce(&mut JNIEnv, &JObject) -> jni::errors::Result<R>) -> Option<R> {
    let ctx = ndk_context::android_context();
    // SAFETY: the VM and activity pointers come from android-activity and live as long as the app.
    let vm = unsafe { jni::JavaVM::from_raw(ctx.vm().cast()) }.ok()?;
    let mut env = vm.attach_current_thread_permanently().ok()?;
    let act = unsafe { JObject::from_raw(ctx.context().cast()) };
    match f(&mut env, &act) {
        Ok(r) => Some(r),
        Err(e) => {
            let ex = take_exception(&mut env);
            log::warn!("android: {what}: {e} {ex}");
            None
        }
    }
}

/// The pending Java exception as text (its toString), cleared.
fn take_exception(env: &mut JNIEnv) -> String {
    let Ok(ex) = env.exception_occurred() else { return String::new() };
    let _ = env.exception_clear();
    if ex.is_null() {
        return String::new();
    }
    let text = env
        .call_method(&ex, "toString", "()Ljava/lang/String;", &[])
        .and_then(|v| v.l())
        .and_then(|o| env.get_string(&JString::from(o)).map(String::from));
    let _ = env.exception_clear();
    text.unwrap_or_default()
}

/// Call `fun name(a: String, b: String, ...)` of NaviApp.
pub fn call(name: &str, args: &[&str]) -> bool {
    with_activity(name, |env, act| {
        let mut sig = String::from("(");
        let mut held = Vec::new();
        for a in args {
            sig.push_str("Ljava/lang/String;");
            held.push(env.new_string(a)?);
        }
        sig.push_str(")V");
        let vals: Vec<JValue> = held.iter().map(|s| JValue::Object(s)).collect();
        env.call_method(act, name, &sig, &vals)?;
        Ok(())
    })
    .is_some()
}

/// Open a link in the browser (or the app it belongs to).
pub fn open_url(target: &std::ffi::OsStr) -> std::io::Result<()> {
    if call("openUrl", &[&target.to_string_lossy()]) { Ok(()) } else { Err(std::io::Error::other("the activity couldn't open it")) }
}

/// The NaviMusic screen (ESP32, maps, notifications), from NaviMusic Bridge.
pub fn open_bridge() {
    call("openBridge", &[]);
}

/// Show or hide the on-screen keyboard.
pub fn keyboard(show: bool) {
    call(if show { "showKeyboard" } else { "hideKeyboard" }, &[]);
}

/// The sign-in WebView finished: 0 cookies (the Cookie header), 1 cancelled, 2 failed (why).
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_navimusic_ytm_MainActivity_loginDone(mut env: JNIEnv, _class: JClass, kind: jint, value: JString) {
    let value: String = env.get_string(&value).map(Into::into).unwrap_or_default();
    crate::login::finished(kind, value);
}

/// Held for a frame's `ui`: when it ends, the on-screen keyboard is shown while a text
/// field has focus and hidden when none has.
pub struct FrameEnd(pub egui::Context);

impl Drop for FrameEnd {
    fn drop(&mut self) {
        use std::sync::atomic::{AtomicBool, Ordering};
        static SHOWN: AtomicBool = AtomicBool::new(false);
        let want = self.0.egui_wants_keyboard_input();
        if SHOWN.swap(want, Ordering::Relaxed) != want {
            keyboard(want);
        }
    }
}

/// What the system bars, the display cutout and the on-screen keyboard cover, in pixels:
/// left, top, right, bottom.
static INSETS: [std::sync::atomic::AtomicI32; 4] = [const { std::sync::atomic::AtomicI32::new(0) }; 4];

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_navimusic_ytm_MainActivity_insets(_env: JNIEnv, _class: JClass, l: jint, t: jint, r: jint, b: jint) {
    use std::sync::atomic::Ordering;
    for (slot, v) in INSETS.iter().zip([l, t, r, b]) {
        slot.store(v, Ordering::Relaxed);
    }
    wake();
}

/// Each frame's input: the app's area stops short of what the system covers. eframe hands
/// the app a root `Ui` over the whole viewport (safe-area insets only shrink
/// `content_rect`), so the viewport itself is made the uncovered part; what lies outside
/// it is the clear colour.
pub fn raw_input(ctx: &egui::Context, raw: &mut egui::RawInput) {
    use std::sync::atomic::Ordering;
    let _ = CTX.set(ctx.clone());
    raw.events.append(&mut IME.lock().unwrap());
    // A phone held upright is about 400 pt wide, and ytm-rs is laid out for 760 and up:
    // the first time, zoomed out to fit more (Settings › Zoom changes it).
    static ZOOM: std::sync::Once = std::sync::Once::new();
    ZOOM.call_once(|| {
        if first_time("zoom") {
            ctx.set_zoom_factor(0.85);
        }
    });
    let ppp = ctx.pixels_per_point().max(0.1);
    let [l, t, r, b] = [0, 1, 2, 3].map(|i| INSETS[i].load(Ordering::Relaxed).max(0) as f32 / ppp);
    // The window's size from winit (its rect starts at 0, 0); kept for a frame that brings none.
    static FULL: std::sync::Mutex<Option<egui::Vec2>> = std::sync::Mutex::new(None);
    let size = {
        let mut full = FULL.lock().unwrap();
        if let Some(r) = raw.screen_rect {
            *full = Some(r.max.to_vec2());
        }
        match *full {
            Some(s) => s,
            None => return,
        }
    };
    if size.x - l - r > 100.0 && size.y - t - b > 100.0 {
        raw.screen_rect = Some(egui::Rect::from_min_max(egui::pos2(l, t), egui::pos2(size.x - r, size.y - b)));
    }
}

static CTX: OnceLock<egui::Context> = OnceLock::new();

fn wake() {
    if let Some(c) = CTX.get() {
        c.request_repaint();
    }
}

/// What the on-screen keyboard typed (ImeView in Kotlin), for the next frame's input:
/// composing text (Vietnamese Telex, Chinese, …) shows as egui's preedit until committed.
static IME: std::sync::Mutex<Vec<egui::Event>> = std::sync::Mutex::new(Vec::new());

/// 1 composing `text`, 2 commit `text`, 3 composing finished, 4 delete `n` characters
/// before the cursor (`m` after: in `text` as a number), 5 key `n` (an Android keycode).
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_navimusic_ytm_MainActivity_ime(mut env: JNIEnv, _class: JClass, kind: jint, text: JString, n: jint) {
    use egui::{Event, ImeEvent, Key, Modifiers};
    static COMPOSING: std::sync::Mutex<String> = std::sync::Mutex::new(String::new());
    let text: String = env.get_string(&text).map(Into::into).unwrap_or_default();
    let mut q = IME.lock().unwrap();
    let mut composing = COMPOSING.lock().unwrap();
    let key = |q: &mut Vec<Event>, key: Key| {
        for pressed in [true, false] {
            q.push(Event::Key { key, physical_key: None, pressed, repeat: false, modifiers: Modifiers::NONE });
        }
    };
    match kind {
        1 => {
            *composing = text.clone();
            let len = text.chars().count();
            q.push(Event::Ime(ImeEvent::Preedit { text, active_range_chars: Some(len..len) }));
        }
        2 => {
            composing.clear();
            q.push(Event::Ime(ImeEvent::Commit(text)));
        }
        3 => {
            if !composing.is_empty() {
                q.push(Event::Ime(ImeEvent::Commit(std::mem::take(&mut *composing))));
            }
        }
        4 => {
            let after = text.parse().unwrap_or(0);
            q.push(Event::Ime(ImeEvent::DeleteSurrounding { before_chars: n.max(0) as usize, after_chars: after }));
        }
        5 => match n {
            67 => key(&mut q, Key::Backspace),
            112 => key(&mut q, Key::Delete),
            66 | 160 => key(&mut q, Key::Enter),
            61 => key(&mut q, Key::Tab),
            21 => key(&mut q, Key::ArrowLeft),
            22 => key(&mut q, Key::ArrowRight),
            _ => {}
        },
        _ => {}
    }
    drop(q);
    wake();
}

/// True the first time it's asked for `what` on this phone (a marker file in the data
/// folder): for defaults that suit a phone, which the listener may change afterwards.
pub fn first_time(what: &str) -> bool {
    let marker = crate::data_dir().join(format!("android-{what}.done"));
    if marker.exists() {
        return false;
    }
    let _ = std::fs::write(&marker, b"");
    true
}

/// The OTA state the Kotlin side keeps in files/update-status.txt.
#[derive(Clone, Default)]
pub struct UpdateInfo {
    pub current: String,
    pub latest: String,
    pub available: bool,
    pub busy: bool,
    pub progress: String,
    pub error: String,
    pub has_token: bool,
    pub notes: String,
}

pub fn update_info() -> UpdateInfo {
    let text = std::fs::read_to_string(files_dir().join("update-status.txt")).unwrap_or_default();
    let mut l = text.lines().map(str::to_owned);
    let mut next = || l.next().unwrap_or_default();
    UpdateInfo {
        current: next(),
        latest: next(),
        available: next() == "1",
        busy: next() == "1",
        progress: next(),
        error: next(),
        has_token: next() == "1",
        notes: next(),
    }
}

pub fn update_check() {
    call("updateCheck", &[]);
}

pub fn update_install() {
    call("updateInstall", &[]);
}

pub fn update_token(token: &str) {
    call("updateToken", &[token]);
}
