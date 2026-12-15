# CapCraft integration (feat/capcraft)

Status: on `feat/capcraft` (PR #35), merge gated on Friday's clearance
of the licence-assets + session-recovery fix. Build proof is the
`build-capcraft-apk.yml` workflow; no local build was run for this branch.

## What this branch does

- **Licence: AGPL-3.0-or-later for the whole combined work.** `LICENSE` is the
  upstream AGPL text verbatim; `NOTICE` keeps Banishwor's copyright plus the
  CapCraft/Concat notices verbatim; `THIRD_PARTY_NOTICES.md` is upstream's
  plus ClariStatus additions (Media3, OkHttp, whatsapp-rust, Baileys,
  Electron/Express). README licence section + badges updated. This is
  effectively irrevocable for any release that ships CapCraft code, and AGPL
  section 13 (network use) reaches any hosted companion serving a modified
  version — see `NOTICE`.
- **Imported folder**: `capcraft/` contains banishwor/capcraft-android @
  `d06b7e685f31b2cb87316899eae3a2e51104f517`, imported 2026-12-15 (step 2;
  no longer a git submodule). Based on upstream
  bearcraft-studios/capcraft-android main `31b4109`, 2026-11-04.
  See `capcraft/PROVENANCE.md` for source, licence and update procedure.
- **Library module**: `android/settings.gradle.kts` includes `:capcraft` with
  projectDir `../capcraft/src/crates/capcraft-android/android/app`;
  `android/app` depends on `project(":capcraft")`.
  The fork carries the library conversion directly (library plugin,
  projectDir-based crate paths, app version/signing removed, consumer
  proguard rules, library manifest with no launcher/share filters,
  `exported=false`, `launchMode=singleTop` so activity-result delivery
  works) plus the export handoff below — no patches are applied at build
  time.
- **Editor entry**: a "CapCraft Editor" pill next to Trim/Edit in the convert
  flow (`PureStatusEditorCard`). It launches CapCraft's `MainActivity`
  explicitly with `ACTION_SEND`, `EXTRA_STREAM` = selected video Uri,
  `FLAG_GRANT_READ_URI_PERMISSION`, and extra
  `claristatus_handoff=true`.
- **Result handling**: with the handoff extra, CapCraft presets export to
  1440 short side / 50 Mbps (user can still change it in the sheet),
  suppresses GIF/photo export, and returns `RESULT_OK` with the exported
  cache file's path as the `claristatus_export_path` String extra instead
  of publishing to Movies/CapCraft. `MainViewModel.onCapCraftExported()`
  copies that file to
  a cache intermediate and swaps the pipeline source exactly like the Media3
  edit step (`applyEdit`), preserving the original for remove/re-edit.
  **Encode is untouched**: conversion still goes through
  `TargetConfigResolver` — 1152x1920 @ 3.2 Mbps, cap 3.5 Mbps. Cancelling or
  failing in the editor leaves the selection unchanged; quick convert + post
  never depends on the editor. Note the CapCraft export is a lossy
  intermediate; the 1440 / 50 Mbps handoff preset keeps the final
  exact-spec encode from being degraded. 1440 is the output short side
  and the engine upscales when the source canvas is smaller.
- **Application class**: plain `Application`. The fork deleted
  `CapCraftApplication`; engine init is the `CapCraftEngine` singleton,
  started lazily on first editor open, so the quick path pays nothing.
- **versionCode 3 -> 4** (versionName unchanged).

## Toolchain upgrade + breakage assessment

Matched to CapCraft: **AGP 9.2.1, Kotlin 2.3.21, Gradle 9.5.1** (wrapper
properties + jar + `gradlew` taken from upstream), **compileSdk 37**,
**minSdk 29**, targetSdk stays 36, NDK 29.0.14206865. A version catalog
(`android/gradle/libs.versions.toml`, mirrored from upstream) now exists
because the CapCraft module references `libs.*`; ClariStatus deps bumped to
the same matrix (Compose BOM 2026.09.00, core-ktx 1.17.0, lifecycle 2.9.4,
activity-compose 1.11.0, coroutines 1.10.2).

Known/expected breakage, in rough order:

1. **minSdk 26 -> 29**: Android 8/9 devices can no longer install. This is
   CapCraft's floor (`cargo-ndk --platform 29`), not a choice. README badge
   updated to Android 10+.
2. **arm64-v8a only** (release abiFilters added; debug already was): 32-bit
   and x86 devices/emulators cannot install/run this build. The emulator UI
   walk (x86_64) will not work against this branch as-is.
3. **APK size +~110 MiB** (Rust engine, static FFmpeg, wgpu, whisper.cpp,
   sherpa-onnx/ONNX Runtime, fonts) and new merged permissions:
   RECORD_AUDIO, READ_MEDIA_VIDEO/IMAGES/AUDIO/VISUAL_USER_SELECTED,
   READ_EXTERNAL_STORAGE (maxSdk 32), FOREGROUND_SERVICE_DATA_SYNC.
4. **AGP 9 / Kotlin 2.3**: `kotlinOptions` DSL removed (migrated to
   `kotlin { compilerOptions }`); no `BuildConfig` usage found. Media3 stays
   1.5.0 — unverified against compileSdk 37/AGP 9, first CI run may demand a
   bump. Compose/material-icons-extended comes from the new BOM; icon or API
   removals would surface as compile errors in CI.
5. **Resource merging**: the fork deletes CapCraft's `app_name` and launcher
   icons; `file_paths` still collides and the app module wins, which is
   what we want (ClariStatus `file_paths` already covers cache `.`).
   CapCraft's `Theme.CapCraft` is applied on its activity, and its
   FileProvider authority `${applicationId}.files` follows the host.
6. **Build cost**: every variant (debug included) runs cargo-ndk release
   Rust + UniFFI bindgen + icon generation; FFmpeg builds from source
   (CI-cached), sherpa-onnx is fetched. CI timeout is 120 min, matching
   upstream. Local builds need Rust, cargo-ndk 4.1.2, cmake, libclang,
   NDK 29, JDK 21, and `capcraft/src/scripts/{ffmpeg,sherpa}-mobile.sh` +
   `mobile-env.sh` (see workflow).
7. **whatsapp-rust .so** still only exists in `src/debug/jniLibs`, so the
   combined convert+post+editor APK is the debug (`.combined`) build signed
   with the persistent keystore, as before. A release build would lack the
   WhatsApp .so until it is wired into `src/main/jniLibs` or CI copies it
   there.

## CI: build-capcraft-apk.yml

Manual dispatch only (no push trigger, nothing published). Adapts CapCraft's
`release.yml` (ubuntu-24.04, JDK 21, cmake/libclang, rustup toolchain from
`capcraft/src`, cargo-ndk 4.1.2, NDK 29, FFmpeg cache, sherpa fetch,
rust-cache, `mobile-env.sh`) plus the whatsapp-rust spike .so build (pinned
`cb80dfc`, API 29 clang) and the persistent signer
(`CLARISTATUS_KEYSTORE_*` secrets, same as build-spike-apk.yml). Verify
steps assert: imported CapCraft provenance, AGPL licence present, package
`com.claristatus.app.combined`, versionCode 4, minSdk 29, native libs
(`libcapcraft_android.so`, `libclaristatus_wa_spike.so`, sherpa/onnx),
licence assets in the APK, merged permissions, signer certificate SHA-256,
APK size/sha256. Artifact retained 7 days.

## Checklist before merge (phone + CI)

- [ ] CI green end to end (first run is the real toolchain verdict).
- [ ] Install over the current combined build (same persistent signer).
- [ ] Quick convert + post still works without opening the editor.
- [ ] CapCraft Editor opens with the selected video as a new project.
- [ ] Edit -> Export returns to ClariStatus with the edited video selected;
      convert produces 1152x1920 @ ~3.2 Mbps (cap 3.5) and posts.
- [ ] Cancel/back out of the editor: original selection untouched.
- [x] Editor export quality preset in handoff (1440 short side / 50 Mbps).
- [ ] Licence decision confirmed by Bani before any distribution.
