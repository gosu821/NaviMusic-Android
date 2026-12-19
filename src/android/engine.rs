//! NaviMusic YTM's engine without a window: ytm-rs's network side (`Backend`) and audio
//! engine, with a play queue, driven by the Kotlin app (com.navimusic.ytm.Core).
//!
//! Kotlin sends commands as JSON (`Core.send`) and reads events as JSON (`Core.next`,
//! which waits for one). The engine lives as long as the process, apart from any activity,
//! so the window can close and open again while music plays.

use std::sync::atomic::Ordering;
use std::sync::{Mutex, OnceLock};
use std::time::Duration;

use crossbeam_channel::{Receiver, Sender, unbounded};
use jni::JNIEnv;
use jni::objects::{JClass, JObject, JString};
use jni::sys::jstring;
use serde_json::{Value, json};

use crate::audio::{AudioCmd, AudioEvent, AudioHandle};
use crate::backend::{Backend, Req, Resp};
use crate::model::{Target, Track};

struct Engine {
    backend: Backend,
    audio: AudioHandle,
    player: Mutex<Player>,
    events: (Sender<String>, Receiver<String>),
}

#[derive(Default)]
struct Player {
    queue: Vec<Track>,
    index: Option<usize>,
    generation: u64,
    /// A radio asked for to carry on past the queue's end; its answer goes after the queue.
    radio_ask: u64,
    radio_pending: bool,
    /// Keep playing similar songs when the queue runs out.
    autoplay: bool,
    /// 0 off, 1 the queue, 2 this song.
    repeat: u8,
    /// Loads asked for (album, playlist): an older answer can't replace a newer one.
    load: u64,
}

static ENGINE: OnceLock<Engine> = OnceLock::new();

fn engine() -> Option<&'static Engine> {
    ENGINE.get()
}

fn emit(v: Value) {
    if let Some(e) = engine() {
        let _ = e.events.0.send(v.to_string());
    }
}

fn toast(msg: impl Into<String>) {
    emit(json!({ "ev": "toast", "msg": msg.into() }));
}

/// Set up the folders, the logger and the engine; once per process.
fn start(files: std::path::PathBuf) {
    if ENGINE.get().is_some() {
        return;
    }
    let _ = super::FILES.set(files);
    super::init();
    crate::init_logging();
    crate::proxy::init(&crate::data_dir());
    crate::i18n::init(None);
    std::thread::spawn(|| drop(crate::sources::load(&crate::data_dir())));
    log::info!("engine: starting");

    let (audio_tx, audio_rx) = unbounded();
    let audio = crate::audio::spawn(0.9, true, crate::destination::Destination::parse(""), audio_tx, || {});
    let (resp_tx, resp_rx) = unbounded();
    let backend = match Backend::new(crate::data_dir(), resp_tx, audio.clone(), std::sync::Arc::new(|| {})) {
        Ok(b) => b,
        Err(e) => {
            log::error!("engine: backend: {e:#}");
            super::crash_note(&format!("backend: {e:#}"));
            return;
        }
    };
    let player = Player { autoplay: true, ..Default::default() };
    if ENGINE.set(Engine { backend, audio, player: Mutex::new(player), events: unbounded() }).is_err() {
        return;
    }
    std::thread::Builder::new()
        .name("engine-resp".into())
        .spawn(move || {
            for r in resp_rx {
                if let Err(p) = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| on_resp(r))) {
                    log::error!("engine: response handler panicked: {p:?}");
                }
            }
        })
        .ok();
    std::thread::Builder::new()
        .name("engine-audio".into())
        .spawn(move || {
            for ev in audio_rx {
                if let Err(p) = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| on_audio(ev))) {
                    log::error!("engine: audio handler panicked: {p:?}");
                }
            }
        })
        .ok();
    let e = engine().unwrap();
    emit(json!({ "ev": "login", "on": e.backend.is_logged_in() }));
    if e.backend.is_logged_in() {
        e.backend.request(Req::Account);
    }
}

// ---- the queue ----

impl Player {
    fn current(&self) -> Option<&Track> {
        self.index.and_then(|i| self.queue.get(i))
    }
}

/// Start the queue's current song from `at`.
fn play_current(e: &Engine, p: &mut Player, at: Duration) {
    let Some(track) = p.current().cloned() else { return };
    p.generation += 1;
    let generation = p.generation;
    e.audio.status.wanted_gen.store(generation, Ordering::Relaxed);
    e.audio.status.duration_ms.store(track.duration.map_or(0, |d| d as u64 * 1000), Ordering::Relaxed);
    e.audio.send(AudioCmd::Stop);
    e.audio.send(AudioCmd::Warm);
    e.backend.request(Req::Play { video_id: track.id.clone(), generation, at, report: at.is_zero(), song_of: None, song: None, ask: None });
    if at.is_zero() {
        e.backend.request(Req::Lyrics { track: track.clone(), edit: 0 });
    }
    emit(json!({ "ev": "now", "track": track, "index": p.index }));
    top_up(e, p);
}

/// Near the queue's end with autoplay on: ask for similar songs to follow.
fn top_up(e: &Engine, p: &mut Player) {
    let Some(i) = p.index else { return };
    if !p.autoplay || p.radio_pending || p.repeat != 0 || i + 2 < p.queue.len() {
        return;
    }
    let Some(seed) = p.queue.last().cloned() else { return };
    p.radio_ask += 1;
    p.radio_pending = true;
    e.backend.request(Req::Radio { seed: seed.id, song_of: None, smart: false, mix: None, ask: p.radio_ask });
}

fn send_queue(p: &Player) {
    emit(json!({ "ev": "queue", "tracks": p.queue, "index": p.index }));
}

fn advance(e: &Engine, p: &mut Player, by_user: bool) {
    let Some(i) = p.index else { return };
    if p.repeat == 2 && !by_user {
        return play_current(e, p, Duration::ZERO);
    }
    if i + 1 < p.queue.len() {
        p.index = Some(i + 1);
        play_current(e, p, Duration::ZERO);
    } else if p.repeat == 1 && !p.queue.is_empty() {
        p.index = Some(0);
        play_current(e, p, Duration::ZERO);
    } else {
        e.audio.send(AudioCmd::Stop);
        emit(json!({ "ev": "ended" }));
        top_up(e, p);
    }
}

fn back(e: &Engine, p: &mut Player) {
    let Some(i) = p.index else { return };
    if e.audio.status.position().as_secs() >= 3 || i == 0 {
        play_current(e, p, Duration::ZERO);
    } else {
        p.index = Some(i - 1);
        play_current(e, p, Duration::ZERO);
    }
}

fn tracks_of(v: &Value) -> Vec<Track> {
    serde_json::from_value(v.clone()).unwrap_or_default()
}

fn track_of(v: &Value) -> Option<Track> {
    serde_json::from_value(v.clone()).ok()
}

fn s(v: &Value, k: &str) -> String {
    v[k].as_str().unwrap_or_default().to_owned()
}

// ---- commands from Kotlin ----

fn command(text: &str) {
    let Some(e) = engine() else { return };
    let Ok(v) = serde_json::from_str::<Value>(text) else {
        log::warn!("engine: bad command");
        return;
    };
    let cmd = s(&v, "cmd");
    let mut p = e.player.lock().unwrap();
    match cmd.as_str() {
        "home" => e.backend.request(Req::Home(v["params"].as_str().map(str::to_owned), false)),
        "homeMore" => e.backend.request(Req::HomeMore(s(&v, "token"), false)),
        "explore" => e.backend.request(Req::Explore(Vec::new())),
        "mood" => e.backend.request(Req::Mood(s(&v, "params"))),
        "search" => e.backend.request(Req::Search(s(&v, "q"))),
        "suggest" => e.backend.request(Req::Suggest { query: s(&v, "q"), round: v["round"].as_u64().unwrap_or(0) }),
        "album" => {
            p.load += 1;
            e.backend.request_load(Req::Album { id: s(&v, "id"), load: p.load }, p.load);
        }
        "playlist" => {
            p.load += 1;
            e.backend.request_load(Req::Playlist { id: s(&v, "id"), load: p.load, stream: false }, p.load);
        }
        "artist" => e.backend.request(Req::Artist(s(&v, "id"))),
        "library" => e.backend.request(Req::Library),
        "history" => e.backend.request(Req::History),
        "account" => e.backend.request(Req::Account),
        "cookie" => e.backend.request(Req::SetCookie(s(&v, "value"))),
        "logout" => e.backend.request(Req::Logout),
        "like" => e.backend.request(Req::Like { video_id: s(&v, "id"), like: v["like"].as_bool().unwrap_or(true) }),
        "play" => {
            let tracks = tracks_of(&v["tracks"]);
            if tracks.is_empty() {
                return;
            }
            let i = (v["index"].as_u64().unwrap_or(0) as usize).min(tracks.len() - 1);
            p.queue = tracks;
            p.index = Some(i);
            p.radio_pending = false;
            p.radio_ask += 1;
            send_queue(&p);
            play_current(e, &mut p, Duration::ZERO);
        }
        "playTarget" => {
            if let Ok(target) = serde_json::from_value::<Target>(v["target"].clone()) {
                e.backend.request(Req::PlayCollection { target });
            }
        }
        "radio" => {
            let Some(t) = track_of(&v["track"]) else { return };
            p.queue = vec![t.clone()];
            p.index = Some(0);
            p.radio_ask += 1;
            p.radio_pending = true;
            e.backend.request(Req::Radio { seed: t.id.clone(), song_of: None, smart: false, mix: None, ask: p.radio_ask });
            send_queue(&p);
            play_current(e, &mut p, Duration::ZERO);
        }
        "playAt" => {
            let i = v["index"].as_u64().unwrap_or(0) as usize;
            if i < p.queue.len() {
                p.index = Some(i);
                play_current(e, &mut p, Duration::ZERO);
                send_queue(&p);
            }
        }
        "addNext" | "enqueue" => {
            let Some(t) = track_of(&v["track"]) else { return };
            let at = if cmd == "addNext" { p.index.map_or(0, |i| i + 1) } else { p.queue.len() };
            let at = at.min(p.queue.len());
            p.queue.insert(at, t);
            if p.index.is_none() {
                p.index = Some(0);
                play_current(e, &mut p, Duration::ZERO);
            }
            send_queue(&p);
            toast(if cmd == "addNext" { "Sẽ phát tiếp theo" } else { "Đã thêm vào hàng chờ" });
        }
        "remove" => {
            let i = v["index"].as_u64().unwrap_or(u64::MAX) as usize;
            if i < p.queue.len() && Some(i) != p.index {
                p.queue.remove(i);
                if let Some(c) = p.index
                    && i < c
                {
                    p.index = Some(c - 1);
                }
                send_queue(&p);
            }
        }
        "toggle" => {
            if p.index.is_none() {
                return;
            }
            let playing = e.audio.status.playing.load(Ordering::Relaxed);
            if !playing && !e.audio.status.started(p.generation) && e.audio.status.position().is_zero() {
                // Nothing loaded (ended, or failed): start the song again.
                play_current(e, &mut p, Duration::ZERO);
            } else {
                e.audio.send(if playing { AudioCmd::Pause } else { AudioCmd::Resume });
            }
        }
        "pause" => e.audio.send(AudioCmd::Pause),
        "resume" => {
            if p.index.is_some() && !e.audio.status.started(p.generation) && e.audio.status.position().is_zero() {
                play_current(e, &mut p, Duration::ZERO);
            } else {
                e.audio.send(AudioCmd::Resume);
            }
        }
        "next" => advance(e, &mut p, true),
        "prev" => back(e, &mut p),
        "seek" => e.audio.send(AudioCmd::Seek(Duration::from_millis(v["ms"].as_u64().unwrap_or(0)))),
        "volume" => e.audio.send(AudioCmd::Volume(v["value"].as_f64().unwrap_or(0.9) as f32)),
        "repeat" => {
            p.repeat = (v["mode"].as_u64().unwrap_or(0) as u8).min(2);
            emit(json!({ "ev": "modes", "repeat": p.repeat, "autoplay": p.autoplay }));
        }
        "autoplay" => {
            p.autoplay = v["on"].as_bool().unwrap_or(true);
            emit(json!({ "ev": "modes", "repeat": p.repeat, "autoplay": p.autoplay }));
            top_up(e, &mut p);
        }
        "shuffle" => {
            if let Some(i) = p.index
                && p.queue.len() > 2
            {
                let cur = p.queue.remove(i);
                let mut rest = std::mem::take(&mut p.queue);
                let mut seed = std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map_or(7, |d| d.as_nanos() as u64) | 1;
                for k in (1..rest.len()).rev() {
                    seed ^= seed << 13;
                    seed ^= seed >> 7;
                    seed ^= seed << 17;
                    rest.swap(k, (seed % (k as u64 + 1)) as usize);
                }
                rest.insert(0, cur);
                p.queue = rest;
                p.index = Some(0);
                send_queue(&p);
            }
        }
        "state" => {
            // The window opened again: everything it shows, as it stands.
            emit(json!({ "ev": "login", "on": e.backend.is_logged_in() }));
            emit(json!({ "ev": "modes", "repeat": p.repeat, "autoplay": p.autoplay }));
            send_queue(&p);
            if let Some(t) = p.current().cloned() {
                emit(json!({ "ev": "now", "track": t, "index": p.index }));
                e.backend.request(Req::Lyrics { track: t, edit: 0 });
            }
        }
        other => log::warn!("engine: unknown command {other}"),
    }
}

// ---- answers from the backend ----

fn cards(c: &[crate::model::Card]) -> Value {
    serde_json::to_value(c).unwrap_or(Value::Null)
}

fn on_resp(r: Resp) {
    let Some(e) = engine() else { return };
    match r {
        Resp::Home(page) | Resp::HomeMore(page) => {
            let chips: Vec<Value> = page.chips.iter().map(|c| json!({ "title": c.title, "params": c.params, "selected": c.selected })).collect();
            emit(json!({ "ev": "home", "chips": chips, "shelves": page.shelves, "more": page.continuation }));
        }
        Resp::Explore(x) => emit(json!({
            "ev": "explore",
            "newAlbums": cards(&x.new_albums),
            "charts": cards(&x.charts),
            "top": x.top,
            "moods": x.moods.iter().map(|g| json!({ "title": g.title, "moods": g.moods.iter().map(|m| json!({ "title": m.title, "params": m.params, "color": m.color })).collect::<Vec<_>>() })).collect::<Vec<_>>(),
        })),
        Resp::Mood(page) => emit(json!({ "ev": "mood", "title": page.title, "shelves": page.shelves })),
        Resp::Search(r) => emit(json!({
            "ev": "search",
            "query": r.query,
            "top": r.top,
            "tracks": r.tracks,
            "videos": r.videos,
            "albums": cards(&r.albums),
            "artists": cards(&r.artists),
            "playlists": cards(&r.playlists),
            "community": cards(&r.community),
        })),
        Resp::Suggest { query, round, terms, hits } => emit(json!({
            "ev": "suggest", "query": query, "round": round,
            "terms": terms.iter().map(|t| t.text.clone()).collect::<Vec<_>>(),
            "hits": cards(&hits),
        })),
        Resp::Collection { load, c, .. } => {
            if load != e.player.lock().unwrap().load {
                return;
            }
            emit(json!({
                "ev": "collection", "id": c.id, "album": c.is_album, "title": c.title, "subtitle": c.subtitle,
                "artists": c.artists, "description": c.description, "thumbs": c.thumbs, "tracks": c.tracks,
                "count": c.count, "mix": c.mix,
            }));
        }
        Resp::CollectionMore { id, tracks, more, .. } => emit(json!({ "ev": "collectionMore", "id": id, "tracks": tracks, "more": more })),
        Resp::Artist(a) => emit(json!({
            "ev": "artist", "id": a.id, "name": a.name, "banner": a.banner, "subscribers": a.subscribers,
            "audience": a.monthly_audience, "description": a.description, "top": a.top, "mix": a.mix,
            "releases": a.releases.iter().map(|r| json!({ "title": r.title, "cards": cards(&r.cards) })).collect::<Vec<_>>(),
            "videos": cards(&a.videos), "playlists": cards(&a.playlists), "similar": cards(&a.similar),
        })),
        Resp::Library(l) => emit(json!({
            "ev": "library", "playlists": cards(&l.playlists), "albums": cards(&l.albums), "artists": cards(&l.artists),
        })),
        Resp::History(tracks) => emit(json!({ "ev": "history", "tracks": tracks })),
        Resp::Account { name, photo } => emit(json!({ "ev": "account", "name": name, "photo": photo })),
        Resp::LoggedIn(on) => {
            emit(json!({ "ev": "login", "on": on }));
            if on {
                e.backend.request(Req::Account);
            }
        }
        Resp::Lyrics { video_id, lyrics, .. } => {
            // ytm-rs's default source order (word-synced first), as a fresh install has it.
            use crate::lyrics::{Provider, Sync};
            let order: Vec<(Provider, bool)> = Provider::ALL.iter().map(|p| (*p, !p.is_netease())).collect();
            let chosen = crate::lyrics::choose(&order, &std::collections::HashMap::new(), &video_id, &lyrics)
                .and_then(|p| lyrics.get(p))
                .or_else(|| lyrics.sources.first());
            let Some(l) = chosen else {
                emit(json!({ "ev": "lyrics", "id": video_id, "lines": [], "sync": "None" }));
                return;
            };
            let sync = match l.sync {
                Sync::Word => "Word",
                Sync::Line => "Line",
                Sync::None => "None",
            };
            let lines: Vec<Value> = l
                .lines
                .iter()
                .map(|x| {
                    let parts: Vec<Value> = x.parts.iter().map(|w| json!({ "t": w.start, "d": w.dur, "text": w.text, "bg": w.bg })).collect();
                    json!({ "t": x.start, "d": x.dur, "text": x.text, "parts": parts, "inst": x.instrumental, "agent": x.agent })
                })
                .collect();
            emit(json!({
                "ev": "lyrics", "id": video_id, "lines": lines, "sync": sync,
                "source": l.provider.key(), "writers": l.songwriters,
            }));
        }
        Resp::Radio { tracks, ask, .. } => {
            let mut p = e.player.lock().unwrap();
            if ask != p.radio_ask {
                return;
            }
            p.radio_pending = false;
            let have: std::collections::HashSet<String> = p.queue.iter().map(|t| t.id.clone()).collect();
            let fresh: Vec<Track> = tracks.into_iter().filter(|t| !have.contains(&t.id)).collect();
            let ended = p.index.is_some_and(|i| i + 1 >= p.queue.len()) && !e.audio.status.playing.load(Ordering::Relaxed);
            p.queue.extend(fresh);
            send_queue(&p);
            // The queue had run out before the songs came: go on with them.
            if ended && p.index.is_some_and(|i| i + 1 < p.queue.len()) && !e.audio.status.started(p.generation) {
                let i = p.index.unwrap();
                p.index = Some(i + 1);
                play_current(e, &mut p, Duration::ZERO);
            }
        }
        Resp::RadioFailed { ask } => {
            let mut p = e.player.lock().unwrap();
            if ask == p.radio_ask {
                p.radio_pending = false;
            }
        }
        Resp::PlayQueue { tracks, title, .. } => {
            if tracks.is_empty() {
                return toast("Không có bài nào để phát");
            }
            let mut p = e.player.lock().unwrap();
            p.queue = tracks;
            p.index = Some(0);
            p.radio_ask += 1;
            p.radio_pending = false;
            send_queue(&p);
            play_current(e, &mut p, Duration::ZERO);
            log::info!("engine: playing {title}");
        }
        Resp::PlayError { generation, msg, .. } => {
            let mut p = e.player.lock().unwrap();
            if generation != p.generation {
                return;
            }
            toast(format!("Không phát được: {msg}"));
            advance(e, &mut p, true);
        }
        Resp::Liked { video_id, like, .. } => emit(json!({ "ev": "liked", "id": video_id, "like": like })),
        Resp::Error(msg) => toast(msg),
        Resp::Offline => toast("Không có mạng"),
        Resp::LoadFailed { failed, .. } => {
            log::warn!("engine: a page didn't load");
            drop(failed);
            emit(json!({ "ev": "loadFailed" }));
        }
        _ => {}
    }
}

fn on_audio(ev: AudioEvent) {
    let Some(e) = engine() else { return };
    match ev {
        AudioEvent::Started { generation } => emit(json!({ "ev": "started", "gen": generation })),
        AudioEvent::Finished { generation } => {
            let mut p = e.player.lock().unwrap();
            if generation == p.generation {
                advance(e, &mut p, false);
            }
        }
        AudioEvent::Interrupted { generation, at, .. } => {
            let mut p = e.player.lock().unwrap();
            if generation == p.generation {
                log::info!("engine: stream broke off at {at:?}; reopening");
                play_current(e, &mut p, at);
            }
        }
        AudioEvent::Error(msg) => toast(msg),
        _ => {}
    }
}

// ---- JNI ----

/// `Core.start(filesDir, app)`: the engine, once per process. `app` is the Application,
/// kept as the context Rust calls back on (NaviApp's methods).
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_navimusic_ytm_Core_start(mut env: JNIEnv, _class: JClass, files: JString, app: JObject) {
    let files: String = env.get_string(&files).map(Into::into).unwrap_or_default();
    if let (Ok(vm), Ok(global)) = (env.get_java_vm(), env.new_global_ref(&app)) {
        static CTX: OnceLock<jni::objects::GlobalRef> = OnceLock::new();
        if CTX.get().is_none() {
            let raw = global.as_obj().as_raw();
            let _ = CTX.set(global);
            // SAFETY: the VM lives as long as the process, and the global reference is held
            // in CTX for as long, so both pointers stay valid.
            unsafe { ndk_context::initialize_android_context(vm.get_java_vm_pointer().cast(), raw.cast()) };
        }
    }
    let r = std::panic::catch_unwind(move || start(files.into()));
    if r.is_err() {
        super::crash_note("engine start panicked");
    }
}

/// `Core.send(json)`: a command.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_navimusic_ytm_Core_send(mut env: JNIEnv, _class: JClass, text: JString) {
    let text: String = env.get_string(&text).map(Into::into).unwrap_or_default();
    if let Err(p) = std::panic::catch_unwind(|| command(&text)) {
        log::error!("engine: command panicked: {p:?}");
    }
}

/// `Core.next()`: the next event, waiting up to a second; "" when none came.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_navimusic_ytm_Core_next(#[allow(unused_mut)] mut env: JNIEnv, _class: JClass) -> jstring {
    let text = engine().and_then(|e| e.events.1.recv_timeout(Duration::from_secs(1)).ok()).unwrap_or_default();
    env.new_string(text).map(|s| s.into_raw()).unwrap_or(std::ptr::null_mut())
}

/// `Core.status()`: where playback is, for the seek bar and the media session.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_navimusic_ytm_Core_status(#[allow(unused_mut)] mut env: JNIEnv, _class: JClass) -> jstring {
    let text = engine()
        .map(|e| {
            let st = &e.audio.status;
            let generation = e.player.lock().map(|p| p.generation).unwrap_or(0);
            json!({
                "pos": st.position_smooth().as_millis() as u64,
                "dur": st.duration().map_or(0, |d| d.as_millis() as u64),
                "playing": st.playing.load(Ordering::Relaxed),
                "lat": st.lyric_latency().as_millis() as u64,
                "loading": generation > 0 && !st.started(generation) && st.playing.load(Ordering::Relaxed) == false && st.position().is_zero(),
            })
            .to_string()
        })
        .unwrap_or_default();
    env.new_string(text).map(|s| s.into_raw()).unwrap_or(std::ptr::null_mut())
}
