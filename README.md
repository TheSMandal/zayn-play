<p align="center">
  <img src="docs/logo.png" alt="Zayn Play logo" width="120" />
</p>

<h1 align="center">Zayn Play</h1>

<p align="center"><b>WATCH ANYWHERE. ANYTIME.</b></p>

<p align="center">
  Movies, web series, anime and live TV — in one fast, clean Android app.<br />
  Switch providers from the tabs on top, search everything at once, and just press play.
</p>

<p align="center">
  <a href="https://github.com/TheSMandal/zayn-play/actions/workflows/build-apk.yml"><img src="https://github.com/TheSMandal/zayn-play/actions/workflows/build-apk.yml/badge.svg" alt="Build status" /></a>
  <img src="https://img.shields.io/badge/version-2.3.6-00C2A8.svg" alt="Version 2.3.6" />
  <a href="https://www.gnu.org/licenses/gpl-3.0"><img src="https://img.shields.io/badge/License-GPLv3-blue.svg" alt="License: GPL v3" /></a>
  <img src="https://img.shields.io/badge/platform-Android%208.0%2B-green.svg" alt="Android 8.0+" />
</p>

<p align="center">
  <a href="https://zaynplay.netlify.app"><b>Website</b></a> &nbsp;•&nbsp;
  <a href="https://github.com/TheSMandal/zayn-play/releases/latest"><b>Download</b></a> &nbsp;•&nbsp;
  <a href="#features">Features</a> &nbsp;•&nbsp;
  <a href="#installation">Installation</a> &nbsp;•&nbsp;
  <a href="https://github.com/TheSMandal/zayn-play/issues">Report an issue</a>
</p>

---

## Download

Get the latest **Zayn Play APK** from
[**GitHub Releases**](https://github.com/TheSMandal/zayn-play/releases/latest)
or the [official website](https://zaynplay.netlify.app).

| APK | Who it is for |
|---|---|
| **Universal** | Every phone — pick this one if you are not sure |
| arm64-v8a | Most modern phones |
| armeabi-v7a | Older 32-bit phones |
| x86 / x86_64 | Emulators and Intel-based devices |

> **Requirements:** Android 8.0 or newer, about 40 MB of free space.

## Features

| Discover | Player |
|---|---|
| Provider icon tabs on Home — tap to switch the whole feed | Fullscreen landscape playback, straight to playing |
| Home search inside the selected provider | Quality, audio and subtitle options always visible |
| Search tab across all your providers at once | Gestures: seek, scrub, brightness and volume |
| Latest & trending hero, Continue Watching | Picture-in-Picture and external player support |
| Library: Watching, Plan to Watch, Completed | Downloads for offline watching |

- **Profiles** — switch, add and PIN-lock profiles; each keeps its own
  library, progress, providers and settings.
- **Cloud sync** — sign in with an email code and your settings, providers,
  library and progress follow your account.
- **Themes** — true AMOLED black Dark mode and clean white Light mode.
- **Secure DNS** — built-in encrypted DNS option in Settings → General.
- **11 languages** — English, Bengali, Hindi, Marathi, Telugu, Tamil,
  Gujarati, Urdu, Kannada, Odia and Malayalam.
- **No ads.**

## How providers work

Zayn Play itself provides **no video sources**, and no provider is built
into the app. Content comes from providers you install yourself:

1. Go to **Settings → Providers**.
2. Add a repository by shortcode or `repo.json` URL.
3. Turn the providers you want **ON**.
4. They appear as tabs on **Home** — tap a tab and start watching.

## Installation

1. Download the **universal APK** from the
   [latest release](https://github.com/TheSMandal/zayn-play/releases/latest).
2. Open the downloaded file. If Android asks, allow your browser to
   **Install unknown apps** (one-time permission).
3. Tap **Install**, then **Open**.
4. Sign in (or create an account) with your email code, add your
   providers as above, and watch.

### Updating

Zayn Play updates itself: open **Settings → Update → Check for updates**,
or accept the update popup when the app opens. Updates come only from
this repository's [Releases](https://github.com/TheSMandal/zayn-play/releases).

## What's new in v2.3.6

- Netflix and the other CNC Verse providers buffer far less
  during play: segments no longer churn through the disk cache,
  playback gets its own connection pool, and adaptive quality
  may use the lower-bitrate encode the server offers.
- This README is now short and organised (the old one had grown
  to hundreds of lines of stacked release notes).

<details>
<summary><b>Recent highlights</b></summary>

- **v2.3.5** — Provider name close under the wordmark; portrait
  videos fill the screen horizontally.
- **v2.3.4** — This README redesigned: much shorter and organised.
- **v2.3.3** — ZAYN PLAY wordmark a little bigger on Home and in the
  player watermark, with no quality loss.
- **v2.3.2** — Adding a repository is instant; MovieBoxIN is the
  MovieBox in the curated repo.
- **v2.3.1** — Buffering fixed at the root; playback resumes with the
  same buffer cushion as CloudStream.
- **v2.3.0** — CNC Verse providers (Netflix, Prime Video, Hotstar,
  Disney) fixed at the root, CloudStream-style: one server search per
  play, and the Details warm-up hands its links straight to Play.
- **v2.2.x** — AMOLED/white theme, Navbar Design 8, new logo and
  wordmark font, green active dot with the selected provider name,
  Details page loads together instantly, external player from every
  menu, and profile isolation fixes.

Full notes for every version:
[Releases](https://github.com/TheSMandal/zayn-play/releases)

</details>

## Built on CloudStream

Zayn Play uses [CloudStream](https://github.com/recloudstream/cloudstream)'s
open-source engine — providers, extensions and downloads — behind its own
design. CloudStream is licensed under GPL-3.0, and so is Zayn Play.

- **Package:** `app.netlify.zaynplay`
- **Website:** https://zaynplay.netlify.app
- **Privacy:** [PRIVACY.md](PRIVACY.md)

## Contributing & issues

Found a bug, or want a feature? Open an
[issue](https://github.com/TheSMandal/zayn-play/issues) with what happened,
what you expected, and your app version (Settings → About).
Pull requests are welcome.

## License

Zayn Play is free and open-source software under the
[**GNU General Public License v3.0**](https://www.gnu.org/licenses/gpl-3.0).
You are free to use, study, change and share it under the terms of the GPL-3.0.

---

<p align="center"><b>DESIGN BY SAMIM</b></p>

<p align="center">
  <sub>Keywords: Zayn Play, ZaynPlay, Zayn Play APK download, Android streaming app,
  movies app, web series app, anime app, live TV app, video player, ExoPlayer,
  Media3, Kotlin, Jetpack Compose.</sub>
</p>
