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
  <img src="https://img.shields.io/badge/version-2.9.0-00C2A8.svg" alt="Version 2.9.0" />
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

## What's new in v2.9.0

- Update checks are far more reliable: the app now reads a
  small signed-off update file from the release itself, with
  automatic backup routes, so a busy update server can no
  longer hide a new version or block the update popup.
- If an update check is rate-limited, the app now says
  honestly when to try again instead of failing silently.
- Repository providers load more reliably: if one route to
  a repository is blocked, the app automatically tries the
  other route, and a repository page can no longer stay on
  "Loading providers" forever — it now shows a clear error
  with a Try again button.
- Repositories keep your original link: the address you
  added (or that sync restored) is what you see and edit,
  and repository name, photo and providers fill in behind
  it instead of staying blank.
- DNS now defaults to Automatic for new installs, picking
  the fastest healthy resolver per site. If you already
  chose a DNS yourself, your choice is kept exactly.
- Stability and bug fixes throughout.

## What's new in v2.8.9

- Titles and posters arrive together on every provider,
  including Netflix, Prime Video, Hotstar, Disney, Marvel,
  Star Wars and Pixar sub-providers — no more missing names.
- Faster, more stable playback with quicker recovery when a
  server fails.
- Download quality can now be changed for movies, episodes
  and whole seasons, with every real resolution listed.
- Provider Test is faster and more honest, with clear
  pass/partial/fail results.
- New Automatic DNS option in Settings, plus instant
  loading and stability improvements throughout.

## What's new in v2.8.8

- Much faster, instant loading everywhere: Home content,
  posters and titles, provider switching, Details, server
  search and the Download options all appear sooner.
- Posters and titles now load together reliably on every
  provider, including multi-provider packs and their
  sub-providers, without waiting or scrolling away.
- Providers and sub-providers update automatically in the
  background when you are not watching, so fixes arrive
  without manual updates; your ON/OFF choices are kept.
- Adding a repository by shortcode or link is faster and
  more reliable, with clearer messages if something is wrong.
- MovieLinkBD loading verified and improved.
- Theme: Dark and Light modes polished; the app can follow
  your phone's automatic Dark/Light setting.
- Downloads are more reliable: interrupted downloads resume
  safely, and sign-in with email code is more dependable.
- Smaller, lighter app with the same design and features,
  plus stability and bug fixes throughout.
