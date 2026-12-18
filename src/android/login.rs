//! Android: "Sign in with Google" / "Sign in to Spotify" in the activity's WebView
//! (android/app: SignInActivity), which hands back the session cookies.

use std::path::PathBuf;
use std::sync::Mutex;

#[derive(Clone, Copy)]
pub enum Site {
    Google,
    Spotify,
}

impl Site {
    fn start(self) -> &'static str {
        match self {
            Site::Google => "https://accounts.google.com/ServiceLogin?service=youtube&continue=https%3A%2F%2Fmusic.youtube.com%2F",
            Site::Spotify => "https://accounts.spotify.com/en/login?continue=https%3A%2F%2Fopen.spotify.com%2F",
        }
    }

    fn home(self) -> &'static str {
        match self {
            Site::Google => "https://music.youtube.com/",
            Site::Spotify => "https://open.spotify.com/",
        }
    }

    fn session_cookie(self) -> &'static str {
        match self {
            Site::Google => "SAPISID",
            Site::Spotify => "sp_dc",
        }
    }
}

pub enum Outcome {
    Cookie(String),
    Cancelled,
    Failed(String),
}

pub const FLAG: &str = "--login";
pub const SPOTIFY_FLAG: &str = "--login-spotify";

type Done = Box<dyn FnOnce(Outcome) + Send>;
static DONE: Mutex<Option<(Site, Done)>> = Mutex::new(None);

pub fn spawn(site: Site, _profile_dir: PathBuf, done: impl FnOnce(Outcome) + Send + 'static) {
    if let Some((_, old)) = DONE.lock().unwrap().replace((site, Box::new(done))) {
        old(Outcome::Cancelled);
    }
    if !crate::android::call("startLogin", &[site.start(), site.home(), site.session_cookie()])
        && let Some((_, done)) = DONE.lock().unwrap().take()
    {
        done(Outcome::Failed("could not open the sign-in page".into()));
    }
}

/// From the WebView: 0 with the cookies, 1 cancelled, 2 failed.
pub fn finished(kind: i32, value: String) {
    let Some((site, done)) = DONE.lock().unwrap().take() else { return };
    done(match kind {
        0 => match site {
            Site::Google => Outcome::Cookie(value),
            // Spotify wants just sp_dc's value.
            Site::Spotify => value
                .split(';')
                .filter_map(|kv| kv.trim().split_once('='))
                .find(|(k, _)| *k == "sp_dc")
                .map(|(_, v)| Outcome::Cookie(v.to_owned()))
                .unwrap_or_else(|| Outcome::Failed("no sp_dc cookie".into())),
        },
        1 => Outcome::Cancelled,
        _ => Outcome::Failed(value),
    });
}

pub fn child_main(_site: Site, _profile_dir: PathBuf) {}

/// Signing out: the WebView's cookies go too, so the next sign-in starts afresh.
pub fn forget(_profile_dir: &std::path::Path) {
    crate::android::call("clearCookies", &[]);
}
