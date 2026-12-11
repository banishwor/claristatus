# WhatsApp Rust native library (not committed)

Drop the locally built `libclaristatus_wa_spike.so` in this directory
before building the debug variant for the phone test. The `.so` is
deliberately never committed (see root `.gitignore` expectations for
spike binaries; check `git status` before committing anything here).

Build it from `spike/whatsapp-rust-harness/harness/` with cargo-ndk
targeting `aarch64-linux-android` (API 26, matching the app minSdk),
e.g.:

    cargo ndk -t arm64-v8a --platform 26 build --release

then copy the resulting `libclaristatus_wa_spike.so` here.

Without the `.so` the debug app still installs and launches; the spike
screen and the combined post dialog show a "native lib missing" state
instead of crashing, and the PC companion route keeps working. The
.so stays in src/debug so release builds never package it.
