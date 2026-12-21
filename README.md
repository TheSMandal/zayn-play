<p align="center">
  <img src="docs/logo.png" alt="Zayn Play logo" width="180" />
</p>

<h1 align="center">Zayn Play</h1>

<p align="center"><b>WATCH ANYWHERE. ANYTIME.</b></p>

<p align="center">
  Movies, web series, anime and live TV — in one fast, clean Android app.<br />
  Switch providers from the tabs on top, search everything at once, and just press play.
</p>

<p align="center">
  <a href="https://github.com/TheSMandal/zayn-play/actions/workflows/build-apk.yml"><img src="https://github.com/TheSMandal/zayn-play/actions/workflows/build-apk.yml/badge.svg" alt="Build status" /></a>
  <img src="https://img.shields.io/badge/version-2.11.0-00C2A8.svg" alt="Version 2.11.0" />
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
- **Themes** — grey gradient Dark mode and grey-white gradient Light mode.
- **DNS over HTTPS + GitHub Proxy** — CloudStream ISP-bypass options in Settings → General.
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

### Verifying your download

Zayn Play is distributed outside Google Play, so Android may show a
Play Protect notice on first install. Every release APK is signed
with the same certificate — verify a download before installing:

- Package: `app.netlify.zaynplay`
- Signing certificate SHA-256:
  `2671b2dde354cb29cdbba3199596614ceed26e8c7b8c993548ca4fa2c0c75b44`
- Each release page lists the SHA-256 of every APK asset.

Only install APKs from this repository's Releases page or the
official website, and check the hash matches the release notes.

## What's new in v2.11.0

- See All now opens the exact section you tapped,
  with its content shown instantly and more loading
  as you scroll.
- Provider Donate, Telegram and Discord popups no
  longer interrupt Home.
- Portrait videos always open in Fit, centred on
  screen, and swiping up or down from the middle
  moves to the next or previous episode with a
  smooth slide.
- Smart DNS Automatic now finds a working DNS by
  itself, and Smart Bypass tries another route when
  a provider does not load on Wi-Fi.
- Removed duplicate inner providers no longer
  appear.
- Stability and bug fixes throughout.

## What's new in v2.10.2

- Mirror providers play more reliably: streams that
  answer with a removed-file page or a dead host now
  recover to a working server automatically, and
  titles that truly cannot play fail quickly instead
  of retrying the same dead server.
- Home and Search titles load in bulk and appear
  almost instantly, even on large feeds.
- Providers, repositories and settings now survive
  signing out and back in exactly as you left them,
  and provider updates apply more reliably.
- Sync writes less often when nothing changed, so
  the app stays faster and quieter in the background.
- Stability and bug fixes throughout.

## What's new in v2.10.1

- Provider ON/OFF state now matches exactly everywhere:
  every profile shows the same providers, the same
  switches and the same counts, with no duplicate or
  phantom provider rows.
- Turning providers ON or OFF for another profile now
  seeds that profile correctly, and changes made while
  offline apply in full when the app comes back online.
- Deleted repositories and removed providers stay
  deleted across sync, profiles and restores.
- Stability and bug fixes throughout.

