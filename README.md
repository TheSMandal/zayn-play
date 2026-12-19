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
  <img src="https://img.shields.io/badge/version-2.9.6-00C2A8.svg" alt="Version 2.9.6" />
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

## What's new in v2.9.6

- Fixed pages suddenly jumping to Search while
  scrolling: a background account sync now refreshes
  data in place and never changes the page you are on.
- Providers Refresh and Update are now clearly
  separate: Refresh reloads the provider list (new
  providers appear, removed ones disappear), Update
  downloads newer versions of your ON plugins. Each
  has its own colour, progress and result.
- Full 11-language interface: English, Bengali, Hindi,
  Marathi, Telugu, Tamil, Gujarati, Urdu, Kannada, Odia
  and Malayalam — every screen, dialog and message shows
  only in the language you pick.
- Stability and bug fixes throughout.

## What's new in v2.9.5

- Poster titles now load automatically across the whole
  feed at once — no need to open a title first. Every
  blank name is fetched in bulk, painted as it arrives,
  and retried quickly until the real title lands.
- Neighbouring providers pre-load all of their titles in
  idle time, so switching providers paints names at once.
- Providers again shows separate Refresh and Update
  buttons next to Test all repos.
- Back from the player now returns to the exact page
  playback started from.
- Stability and bug fixes throughout.

## What's new in v2.9.4

- Poster titles now load instantly and first: visible
  cards race the shared title cache and a direct lookup,
  with the full details route as fallback, and blank
  titles keep retrying until the real name arrives.
- Opening a title now updates its card and every copy
  of it immediately when you go back.
- Neighbouring providers pre-load their first titles in
  idle time, so switching providers paints names at once.
- Providers now has a visible Refresh button, and
  repositories also refresh automatically when the app
  or Providers opens — removed providers disappear and
  your ON choices and order stay as you set them.
- Stability and bug fixes throughout.

