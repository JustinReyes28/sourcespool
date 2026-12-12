# Phase 6 — Milestone 6.1 Engine Spike Evidence

Date: 12 December 2026. Plan reference: [`PLAN-06-Android-Support.md`](../PLAN-06-Android-Support.md). Structured audit output: [`android-milestone-6.1-audit.json`](android-milestone-6.1-audit.json).

**Status: Pending Physical `arm64-v8a` Device Verification** — All build, GPL-3.0 licensing, unit-test, JS runtime / EJS, 16 KB ELF page-size alignment (`247 / 247` ELF binaries aligned), `DT_NEEDED` dynamic-linker, and symlink checks pass with **zero static blockers** under `audit-apk.py --strict`. Milestone 6.1 will close once verified on a physical `arm64-v8a` Android 10+ phone (no device is attached to this cloud VM).

---

## 1. Toolchain & Dependency Inventory

- **JVM / Build**: OpenJDK `21.0.13`, Gradle `8.8` (committed wrapper under `android/`), Android Gradle Plugin `8.6.1`, Kotlin `2.0.21`, Jetpack Compose BOM `2024.10.01`, Android NDK `27.3.13750724` (used to compile `libwebp 1.6.0` native patches)
- **Android SDK**: `compileSdk = 35`, `buildToolsVersion = "35.0.0"`, `minSdk = 29` (Android 10), `targetSdk = 35`, ABI filter `arm64-v8a` only
- **Engine**:
  - `io.github.junkfood02.youtubedl-android:library:0.18.1` (`59,213,110` bytes, SHA-256 `579b5fb480892b1abc2b218c2089699d52759cc8d7ba256bf876453f0365faef`)
  - `io.github.junkfood02.youtubedl-android:ffmpeg:0.18.1` (`139,371,444` bytes upstream, SHA-256 `0a87ffa6cf912b0fe76c1a99b9107f543ee2f247935fae2c71f0822eb7bc5f49`) — patched at build time by `:app:patchFfmpegAar` (`android/app/build/patched-deps/ffmpeg-0.18.1-16kb.aar`, `35,871,094` bytes)
  - `io.github.junkfood02.youtubedl-android:common:0.18.1` (`5,186` bytes, SHA-256 `e0c0530bdbdf203e1598e900085d3582e27360731872872f3a67f23a9b24c0b5`)
  - `libwebp 1.6.0` (`BSD-3-Clause`, tarball SHA-256 `93a852c2b3efafee3723efd4636de855b46f9fe1efddd607e1f42f60fc8f2136`), compiled for `arm64-v8a` with `-Wl,-z,max-page-size=16384` via [`android/scripts/build-libwebp-16kb.py`](../android/scripts/build-libwebp-16kb.py)

---

## 2. Licensing Decision

- The Windows CLI (`src/`, root [`LICENSE`](../LICENSE)) remains **MIT**.
- The Android distribution (`android/`) is licensed under **GNU GPL v3.0** ([`android/LICENSE`](../android/LICENSE), [`android/THIRD-PARTY-NOTICES.md`](../android/THIRD-PARTY-NOTICES.md)) due to `youtubedl-android` and its bundled GPL-3.0 FFmpeg build. Any distributed APK must accompany its GPL-3.0 license, third-party notices, and corresponding source code.

---

## 3. Build, Unit Tests & Measured APK Size

Command run inside `android/`:
```bash
ANDROID_HOME=/opt/android-sdk ./gradlew --no-daemon clean testDebugUnitTest assembleDebug
```

- **Unit tests (`testDebugUnitTest`)**: **13 / 13 passed** (`0` failures, `0` skipped):
  - `FileHasherTest`: 2 tests
  - `ProcessTreeKillerTest`: 3 tests
  - `UrlValidatorTest`: 3 tests
  - `YtDlpCommandBuilderTest`: 5 tests
- **Built APK (`android/app/build/outputs/apk/debug/app-debug.apk`)**:
  - Total APK size: **`79,983,389` bytes** (~`80.0 MB`, within the `50–150 MB` Milestone 6.1 allowance)
  - SHA-256: `22b998603de0e84a63157bcfc17ff5ab13e1062a9b6ad7303a2f1529db978033` (recorded in [`android-milestone-6.1-audit.json`](android-milestone-6.1-audit.json))
  - ABIs present: `arm64-v8a` only
  - Uncompressed `lib/arm64-v8a/` payload: **`51,621,907` bytes**
    - `libffmpeg.zip.so`: `35,834,635` bytes (patched)
    - `libpython.zip.so`: `14,305,904` bytes
    - `libqjs.so`: `916,104` bytes
    - `libffmpeg.so`: `317,120` bytes
    - `libffprobe.so`: `233,664` bytes
    - `libandroidx.graphics.path.so`: `10,096` bytes
    - `libpython.so`: `4,384` bytes

---

## 4. Strict Native ELF, JavaScript Runtime & EJS Audit Results

Audited via `python3 android/scripts/audit-apk.py android/app/build/outputs/apk/debug/app-debug.apk --json-out docs/android-milestone-6.1-audit.json --strict` (exit code `0`) across **247 ELF binaries** (top-level `lib/arm64-v8a/` plus extracted `libpython.zip.so` and patched `libffmpeg.zip.so`):

### 4.1 16 KB ELF Page-Size Alignment (`0x4000`) — Resolved
- Initially, upstream `ffmpeg:0.18.1` shipped 5 `0x1000`-aligned WebP libraries (`libsharpyuv.so`, `libwebp.so`, `libwebpdecoder.so`, `libwebpdemux.so`, `libwebpmux.so`) linked by `libavcodec.so.61.19.101`.
- Rebuilding those 5 shared libraries from `libwebp 1.6.0` with Android NDK `27.3.13750724` (`-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON`, `-Wl,-z,max-page-size=16384`, unversioned `SONAME`s, all 15 `libavcodec` WebP symbols verified) and patching `libffmpeg.zip.so` at Gradle build time via [`android/scripts/patch-ffmpeg-aar.py`](../android/scripts/patch-ffmpeg-aar.py) brings alignment to **`247 / 247` passing (`16KB-FAIL = 0`)**.

### 4.2 Dynamic-Linker (`DT_NEEDED`) & Symlink Integrity — Resolved
- **`missingNeededCount = 0`**:
  - Copied `usr/lib/libc++_shared.so` (16 KB-aligned, `0x4000`) from `libpython.zip.so` into `libffmpeg.zip.so`, making the FFmpeg payload self-contained for `librubberband.so` and C++ codec dependencies (resolving upstream Issue #369).
  - Removed 9 proven-unused orphan libraries (`libgnutls-dane.so`, `libharfbuzz-cairo.so`, and 7 `libv4l*` libraries/plugins) whose `DT_NEEDED` dependencies (`libunbound.so`, `libcairo.so.2`, `libandroid-execinfo.so`, `libjpeg.so.8`) are absent from upstream `youtubedl-android`.
- **Nested Symlinks Preserved**: `libffmpeg.zip.so` preserves `53` Unix symlinks (including `usr/lib/libavcodec.so.61`), and `libpython.zip.so` preserves `49` Unix symlinks.

### 4.3 JavaScript Runtime & `yt-dlp-ejs`
- **QuickJS (`libqjs.so`)**: **Present** (`916,104` bytes) and **passes 16 KB alignment** (`0x4000`). `youtubedl-android 0.18.1` passes `--js-runtimes quickjs:<path>` automatically.
- **Bundled `yt-dlp` zipapp (`res/raw/ytdlp`, `3,170,726` bytes)**: version **`2025.11.12`**, **`hasEjsSupport = true`** (contains `yt_dlp_ejs/__init__.py`, `yt_dlp_ejs/yt/solver/core.min.js`, `yt_dlp_ejs/yt/solver/lib.min.js`, and `yt_dlp/extractor/youtube/jsc/_builtin/ejs.py`).

---

## 5. Remaining Step to Close Milestone 6.1

- **Physical `arm64-v8a` phone verification**: Download `app-debug.apk` from the PR / `Android engine spike checks` CI artifact (or build locally), install it on a physical Android 10+ `arm64-v8a` phone, run **Initialize Engine**, **Run Local Loopback Proof** (`127.0.0.1`), and **Inspect / Download & Hash / Cancel** (including separate audio/video stream merge and staging cleanup), and record the tested device model and Android API level here.
