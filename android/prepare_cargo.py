#!/usr/bin/env python3
"""Turn ytm-rs's Cargo.toml (in a CI checkout) into NaviMusic Android's.

The desktop manifest stays as upstream has it, so nightly merges never touch this.
Here: the library is a cdylib (libnavimusic.so) that android-activity starts, the
desktop-only windows (tao, wry, tray-icon, rfd) are left out or stubbed
(android/stubs), and eframe runs on winit's native activity.
"""
import re
import sys

path = sys.argv[1] if len(sys.argv) > 1 else "Cargo.toml"
s = open(path, encoding="utf-8").read()


def must(old, new, count=1):
    global s
    if old not in s:
        sys.exit(f"prepare_cargo: not found: {old!r}")
    s = s.replace(old, new, count)


# The package: a library only.
must("[package]\n", "[package]\nautobins = false\n")
must("[dependencies]\n", '[lib]\nname = "navimusic"\ncrate-type = ["cdylib"]\npath = "src/main.rs"\n\n[dependencies]\n')

# Desktop windows: gone (tray, login and turnstile have Android versions in src/android/).
for dep in ("tao", "tray-icon"):
    s, n = re.subn(rf"(?m)^{re.escape(dep)} = .*\n", "", s)
    if n != 1:
        sys.exit(f"prepare_cargo: {dep} line not found once")
# Named in code that still compiles here: stubs.
for dep in ("wry", "rfd"):
    s, n = re.subn(rf"(?m)^{dep} = .*\n", f'{dep} = {{ path = "android/stubs/{dep}" }}\n', s)
    if n != 1:
        sys.exit(f"prepare_cargo: {dep} line not found once")

# eframe on Android's NativeActivity instead of Wayland and X11. eframe's screen-reader
# bridge is GameActivity-only; egui keeps its accesskit API (palette.rs uses it).
s, n = re.subn(r'(?m)^(eframe = .*)"accesskit", ', r"\1", s)
if n != 1:
    sys.exit("prepare_cargo: eframe accesskit feature not found")
s, n = re.subn(r'(?m)^(eframe = .*features = \[.*?)"wayland", "x11"\]', r'\1"android-native-activity"]', s)
if n != 1:
    sys.exit("prepare_cargo: eframe features not as expected")

s += '''
# NaviMusic Android.
[target.'cfg(target_os = "android")'.dependencies]
jni = "0.21"
ndk-context = "0.1"
egui = { version = "0.37.0", features = ["accesskit"] }
winit = { version = "0.30", default-features = false, features = ["android-native-activity", "rwh_06"] }
# native-tls is OpenSSL here, built in.
openssl = { version = "0.10", features = ["vendored"] }
'''
open(path, "w", encoding="utf-8").write(s)
print("prepare_cargo: ok")
