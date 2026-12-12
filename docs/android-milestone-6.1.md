# Phase 6 — Milestone 6.1 Engine Spike Evidence

Date: 12 December 2026. Plan reference: [`PLAN-06-Android-Support.md`](../PLAN-06-Android-Support.md). Structured audit output: [`android-milestone-6.1-audit.json`](android-milestone-6.1-audit.json).

**Status: INCOMPLETE** — The Gradle project, unit-tested engine helpers, GPL-3.0 isolation, and `arm64-v8a` debug APK build are implemented and audited, **but Milestone 6.1 remains blocked** on:
1. Five 4 KB-aligned (`0x1000`) WebP shared libraries inside upstream `youtubedl-android:ffmpeg:0.18.1` (`libffmpeg.zip.so`), which `libavcodec.so.61` links at runtime (failing Android 15/16 16 KB page-size devices).
2. Missing physical `arm64-v8a` Android 10+ device verification (no phone is attached to this build environment).

---

## 1. Toolchain & Dependency Inventory

- **JVM / Build**: OpenJDK `21.0.13`, Gradle `8.8` (with committed wrapper under `android/`), Android Gradle Plugin `8.6.1`, Kotlin `2.0.21`, Jetpack Compose BOM `2024.10.01`
- **Android SDK**: `compileSdk = 35`, `buildToolsVersion = "35.0.0"`, `minSdk = 29` (Android 10), `targetSdk = 35`, ABI filter `arm64-v8a` only
- **Engine**:
  - `io.github.junkfood02.youtubedl-android:library:0.18.1` (`59,213,110` bytes, SHA-256 `579b5fb480892b1abc2b218c2089699d52759cc8d7ba256bf876453f0365faef`)
  - `io.github.junkfood02.youtubedl-android:ffmpeg:0.18.1` (`139,371,444` bytes, SHA-256 `0a87ffa6cf912b0fe76c1a99b9107f543ee2f247935fae2c71f0822eb7bc5f49`)
  - `io.github.junkfood02.youtubedl-android:common:0.18.1` (`5,186` bytes, SHA-256 `e0c0530bdbdf203e1598e900085d3582e27360731872872f3a67f23a9b24c0b5`)

---

## 2. Licensing Decision

- The Windows CLI (`src/`, root [`LICENSE`](../LICENSE)) remains **MIT**.
- The Android distribution (`android/`) is licensed under **GNU GPL v3.0** ([`android/LICENSE`](../android/LICENSE), [`android/THIRD-PARTY-NOTICES.md`](../android/THIRD-PARTY-NOTICES.md)) due to `youtubedl-android` and its bundled GPL-3.0 FFmpeg build. Any distributed APK must accompany its GPL-3.0 license, third-party notices, and corresponding source code.

---

## 3. Build, Unit Tests & Measured APK Size

Command run inside `android/`:
```bash
ANDROID_HOME=/opt/android-sdk ./gradlew --no-daemon testDebugUnitTest assembleDebug
```

- **Unit tests (`testDebugUnitTest`)**: **13 / 13 passed** (`0` failures, `0` skipped):
  - `FileHasherTest`: 2 tests
  - `ProcessTreeKillerTest`: 3 tests
  - `UrlValidatorTest`: 3 tests
  - `YtDlpCommandBuilderTest`: 5 tests
- **Built APK (`android/app/build/outputs/apk/debug/app-debug.apk`)**:
  - Total APK size: **`79,774,009` bytes** (~`79.8 MB`, within the `50–150 MB` Milestone 6.1 allowance)
  - SHA-256: `f547d9b41850dec5e91b686bda346464b0146141dfa2b477cd2bc0b8df27808e` (also recorded in [`android-milestone-6.1-audit.json`](android-milestone-6.1-audit.json))
  - ABIs present: `arm64-v8a` only
  - Uncompressed `lib/arm64-v8a/` payload: **`51,412,203` bytes**
    - `libffmpeg.zip.so`: `35,624,931` bytes
    - `libpython.zip.so`: `14,305,904` bytes
    - `libqjs.so`: `916,104` bytes
    - `libffmpeg.so`: `317,120` bytes
    - `libffprobe.so`: `233,664` bytes
    - `libandroidx.graphics.path.so`: `10,096` bytes
    - `libpython.so`: `4,384` bytes

---

## 4. Native ELF, JavaScript Runtime & EJS Audit Findings

Audited via `python3 android/scripts/audit-apk.py android/app/build/outputs/apk/debug/app-debug.apk --json-out docs/android-milestone-6.1-audit.json` across **257 ELF binaries** (top-level `lib/arm64-v8a/` plus extracted `libpython.zip.so` and `libffmpeg.zip.so`):

### 4.1 JavaScript Runtime & `yt-dlp-ejs`
- **QuickJS (`libqjs.so`)**: **Present** (`916,104` bytes) and **passes 16 KB alignment** (`0x4000`). `youtubedl-android 0.18.1` passes `--js-runtimes quickjs:<path>` automatically.
- **Bundled `yt-dlp` zipapp (`res/raw/ytdlp`, `3,170,726` bytes)**: version **`2025.11.12`**, **`hasEjsSupport = true`** (contains `yt_dlp_ejs/__init__.py`, `yt_dlp_ejs/yt/solver/core.min.js`, `yt_dlp_ejs/yt/solver/lib.min.js`, and `yt_dlp/extractor/youtube/jsc/_builtin/ejs.py`).

### 4.2 16 KB ELF Page-Size Alignment Audit (`0x4000`)
- **Passed**: `252 / 257` ELF binaries pass `Align >= 0x4000` and `(vaddr % 0x4000) == (offset % 0x4000)`, including `libpython.so`, `libffmpeg.so`, `libffprobe.so`, `libqjs.so`, CPython libraries, and core `libav*` libraries.
- **Failed (`0x1000` / 4 KB alignment)**: **5 ELF binaries**, all inside `libffmpeg.zip.so`:
  1. `usr/lib/libsharpyuv.so` (`minAlign=0x1000`)
  2. `usr/lib/libwebp.so` (`minAlign=0x1000`)
  3. `usr/lib/libwebpdecoder.so` (`minAlign=0x1000`)
  4. `usr/lib/libwebpdemux.so` (`minAlign=0x1000`)
  5. `usr/lib/libwebpmux.so` (`minAlign=0x1000`)
- `libavcodec.so.61.19.101` declares `NEEDED [libwebp.so]` and `[libwebpmux.so]`, so loading FFmpeg on a 16 KB page-size `arm64-v8a` device will fail dynamic linking until those 5 WebP shared libraries are rebuilt with `-Wl,-z,max-page-size=16384`.

### 4.3 Dynamic-Linker (`DT_NEEDED`) Audit
- **`libc++_shared.so` note (upstream Issue #369)**: `libffmpeg.zip.so`'s `usr/lib/librubberband.so` requires `libc++_shared.so`, and `ffmpeg:0.18.1` omits it; however, `library:0.18.1`'s `libpython.zip.so` includes `usr/lib/libc++_shared.so`. Because `YoutubeDL.execute()` prepends `python/usr/lib` to `LD_LIBRARY_PATH`, FFmpeg invocations through `YoutubeDL` resolve `libc++_shared.so`, whereas standalone FFmpeg execution without `python/usr/lib` on `LD_LIBRARY_PATH` would fail.
- **Missing auxiliary `DT_NEEDED` libraries in `libffmpeg.zip.so` (9 binaries)**:
  - `usr/lib/libgnutls-dane.so` -> missing `libunbound.so`
  - `usr/lib/libharfbuzz-cairo.so` -> missing `libcairo.so.2`
  - `usr/lib/libv4l/plugins/libv4l-mplane.so`, `usr/lib/libv4l/v4l1compat.so`, `usr/lib/libv4l/v4l2convert.so`, `usr/lib/libv4l1.so`, `usr/lib/libv4l2.so`, `usr/lib/libv4l2rds.so` -> missing `libandroid-execinfo.so`
  - `usr/lib/libv4lconvert.so` -> missing `libjpeg.so.8`, `libandroid-execinfo.so`
  *(None of `libffmpeg.so`, `libffprobe.so`, `libav*`, `libpostproc*`, or `libsw*` directly declare `NEEDED` on those 9 auxiliary libraries, though packaging a clean FFmpeg build without broken auxiliary libs is recommended.)*

---

## 5. Remaining Remediation to Complete Milestone 6.1

1. **Resolve 16 KB alignment & clean FFmpeg payload**: Replace or rebuild the 5 `libwebp*` / `libsharpyuv` shared libraries with `-Wl,-z,max-page-size=16384` (and consider bundling `libc++_shared.so` cleanly / stripping broken `libv4l`/`libgnutls-dane`/`libharfbuzz-cairo` artifacts) or adopt a verified 16 KB-clean FFmpeg AAR/build so `audit-apk.py --strict` passes with zero 16 KB alignment failures.
2. **Physical `arm64-v8a` phone verification**: Install the APK on a real Android 10+ `arm64-v8a` device (and verify 4 KB and 16 KB page-size behavior), run **Initialize Engine**, **Run Local Loopback Proof** (`127.0.0.1`), and **Inspect / Download & Hash / Cancel** (including separate audio/video stream merge and staging cleanup), and record the exact device model, Android API level, and observed behavior here.
