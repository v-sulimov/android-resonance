<div align="center">

# Resonance

**A modern, privacy-first Android music client for self-hosted Subsonic-compatible music servers.**

[![Release](https://img.shields.io/badge/release-1.0.0--beta2-5E35B1?style=flat-square)](https://github.com/v-sulimov/android-resonance/releases)
[![Platform](https://img.shields.io/badge/Android-7.0%2B%20(API%2024%E2%80%9337)-3DDC84?style=flat-square&logo=android&logoColor=white)](https://developer.android.com/)
[![Kotlin](https://img.shields.io/badge/Kotlin-Jetpack%20Compose%20%7C%20Material%203-7F52FF?style=flat-square&logo=kotlin&logoColor=white)](https://kotlinlang.org/)
[![License](https://img.shields.io/badge/License-MIT-blue?style=flat-square)](LICENSE)

</div>

---

## Core Philosophy

Resonance is built around three non-negotiable principles:

- **100% Free** — No subscriptions, no paywalls, no ads.
- **Open Source** — Transparent development under the [MIT License](LICENSE).
- **Absolute Privacy** — Zero telemetry, zero analytics, and zero tracking. Data flows strictly between your Android device and your own self-hosted Subsonic-compatible music server.

---

## Screenshots

<table>
  <tr>
    <td align="center" width="33%">
      <img src="assets/0.png" alt="Home screen" width="240" /><br />
      <sub><b>Home</b></sub>
    </td>
    <td align="center" width="33%">
      <img src="assets/1.png" alt="Now Playing full-screen player" width="240" /><br />
      <sub><b>Now Playing</b></sub>
    </td>
    <td align="center" width="33%">
      <img src="assets/2.png" alt="Library tab" width="240" /><br />
      <sub><b>Library</b></sub>
    </td>
  </tr>
  <tr>
    <td align="center" colspan="3">
      <table>
        <tr>
          <td align="center" width="50%">
            <img src="assets/3.png" alt="Album Details screen" width="240" /><br />
            <sub><b>Album Details</b></sub>
          </td>
          <td align="center" width="50%">
            <img src="assets/4.png" alt="Offline and Downloads screen" width="240" /><br />
            <sub><b>Offline &amp; Downloads</b></sub>
          </td>
        </tr>
      </table>
    </td>
  </tr>
</table>

---

## Getting Started
1. Download the latest APK from [Releases](https://github.com/v-sulimov/android-resonance/releases).
2. Install it on any device running **Android 7.0 (API 24) or higher**.
3. Enter your self-hosted Subsonic-compatible server URL and credentials to start listening.

### Feedback & Bug Reports
Resonance is currently in **public beta (`1.0.0-beta2`)**. Found a bug, server compatibility quirk, or have a feature suggestion? Please open an issue in **[GitHub Issues](https://github.com/v-sulimov/android-resonance/issues)**.

### Build from Source

```bash
git clone https://github.com/v-sulimov/android-resonance.git
cd android-resonance
./gradlew assembleDebug
```

The debug APK will be generated at `application/build/outputs/apk/debug/`.

---

## Tech Stack

- **Language & UI:** [Kotlin](https://kotlinlang.org/), [Jetpack Compose](https://developer.android.com/compose), [Material Design 3](https://m3.material.io/)
- **Audio Playback:** [AndroidX Media3](https://developer.android.com/media/media3) (`media3-exoplayer`, `media3-session`)
- **Subsonic Protocol Client:** [`libsubsonic`](https://github.com/v-sulimov/android-libsubsonic) (`com.vsulimov.libsubsonic`)
- **Local Persistence:** [AndroidX Room](https://developer.android.com/training/data-storage/room) with KSP schema export
- **Security:** Native Android KeyStore (`AES/GCM/NoPadding`)
- **Architecture:** Single-module MVVM with Manual Dependency Injection (`AppContainer`) and custom native multi-level cover art loader (`SubsonicImageLoader`)

---

## License

Resonance is licensed under the **MIT License**. See [LICENSE](LICENSE) for details.
