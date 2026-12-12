# Third-Party Notices and Licensing (`android/`)

## Distribution License Separation

- **Windows CLI (`src/`, root `package.json`)**: Licensed under the **MIT License** (see root [`LICENSE`](../LICENSE)). It does not bundle `yt-dlp` or `FFmpeg` binaries.
- **Android APK (`android/`)**: Licensed and distributed under the **GNU General Public License v3.0 (GPL-3.0)** (see [`android/LICENSE`](LICENSE)). Because the Android APK bundles `youtubedl-android`, Python, `yt-dlp`, QuickJS, and FFmpeg native/binary payloads, the combined Android distribution carries GPL-3.0 obligations and **must not** be represented as MIT-only.

## Corresponding-Source Obligations

When distributing compiled APKs built from `android/` (including GitHub prereleases or release artifacts), the distribution must:
1. Include the verbatim GPL-3.0 license text (`android/LICENSE`) and this notice document.
2. Provide complete corresponding source code (or a valid written offer/accompanying source link matching the exact released commit and pinned dependency versions) for SourceSpool's Android application code, `youtubedl-android`, and the bundled GPL components (`FFmpeg`, `yt-dlp`, etc.).
3. Preserve upstream copyright notices and third-party license acknowledgments.

## Pinned Android Dependencies

| Component | Maven / Artifact Coordinate | Upstream Repository | License |
| :--- | :--- | :--- | :--- |
| `youtubedl-android` library (includes CPython, `yt-dlp`, `libqjs.so`) | `io.github.junkfood02.youtubedl-android:library:0.18.1` | https://github.com/yausername/youtubedl-android | GPL-3.0 (bundles Python/PSF, yt-dlp/Unlicense, QuickJS/MIT) |
| `youtubedl-android` FFmpeg payload | `io.github.junkfood02.youtubedl-android:ffmpeg:0.18.1` | https://github.com/yausername/youtubedl-android | GPL-3.0 (bundles FFmpeg + codecs) |
| `youtubedl-android` common utilities | `io.github.junkfood02.youtubedl-android:common:0.18.1` | https://github.com/yausername/youtubedl-android | GPL-3.0 |
| AndroidX Core KTX | `androidx.core:core-ktx:1.15.0` | https://developer.android.com/jetpack/androidx/releases/core | Apache-2.0 |
| AndroidX Activity Compose | `androidx.activity:activity-compose:1.9.3` | https://developer.android.com/jetpack/androidx/releases/activity | Apache-2.0 |
| Jetpack Compose BOM | `androidx.compose:compose-bom:2024.10.01` | https://developer.android.com/jetpack/compose/bom | Apache-2.0 |
| Kotlinx Coroutines Android | `org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0` | https://github.com/Kotlin/kotlinx.coroutines | Apache-2.0 |
| JUnit 4 (test only) | `junit:junit:4.13.2` | https://junit.org/junit4/ | EPL-1.0 |

## Resolved `youtubedl-android` Artifact Digests (Gradle Cache)

Measured on 12 December 2026 from `~/.gradle/caches/modules-2/files-2.1/io.github.junkfood02.youtubedl-android/`:

- `common-0.18.1.aar` — `5,186` bytes — SHA-256: `e0c0530bdbdf203e1598e900085d3582e27360731872872f3a67f23a9b24c0b5`
- `ffmpeg-0.18.1.aar` — `139,371,444` bytes — SHA-256: `0a87ffa6cf912b0fe76c1a99b9107f543ee2f247935fae2c71f0822eb7bc5f49`
- `library-0.18.1.aar` — `59,213,110` bytes — SHA-256: `579b5fb480892b1abc2b218c2089699d52759cc8d7ba256bf876453f0365faef`
