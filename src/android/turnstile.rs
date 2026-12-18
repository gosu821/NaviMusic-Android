//! Android: no lyrics verification window; Better Lyrics is reached through ytm-rs's proxy.

use std::path::PathBuf;

pub const FLAG: &str = "--turnstile";

pub fn obtain(_profile_dir: PathBuf) -> anyhow::Result<String> {
    anyhow::bail!("the lyrics verification window isn't available on Android")
}

pub fn child_main(_profile_dir: PathBuf) {}
