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
  <img src="https://img.shields.io/badge/version-2.8.7-00C2A8.svg" alt="Version 2.8.7" />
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

## What's new in v2.8.7

- Performance, stability and security improvements.
- Bug fixes.

## What's new in v2.8.6

- Scheduled maintenance, bug fixes and improvements.

### v2.8.5

- Scheduled maintenance, bug fixes and improvements.

### v2.8.4

- Scheduled maintenance, bug fixes and improvements.



### v2.7.0

- New grey theme across the whole app: Dark mode is a
  grey-to-black gradient and Light mode a white-to-grey
  gradient, on every screen.
- New Cinzel wordmark for ZAYN PLAY on Home and as the
  player watermark (the old Baloo font is removed).
- Bigger preview TV logo everywhere — app icon, Home,
  splash, login, signup, update screens and this README —
  and bigger buttons across the app.
- Balanced spacing between the wordmark and the provider
  name under it on Home.

<details>
<summary><b>Recent highlights</b></summary>

- **v2.6.6** — Faster content, poster and details loading; larger caches.
- **v2.6.5** — External ASS/SSA and TTML subtitles, subtitle
  language first, 200% volume/brightness swipes, live edge start.
- **v2.6.4** — Fast play and removed-provider cleanup.


- Fast play: your selected quality (for example 1080p) is
  searched for first and playback starts as soon as it is
  found; if it is not available, playback starts from the
  best lower servers instead — no skip button needed. The remaining
  servers keep loading in the background while the video
  plays and appear in the Sources list as they arrive; if
  the playing server fails, recovery can use them too.
- Manual server list, explicit server picks and downloads
  still collect the full list exactly as before.
- Providers removed from a repository now disappear from
  the Providers list and Home after the repository refreshes,
  and older account snapshots cannot bring them back.
- The Zayn Play UI, theme, login and profiles are unchanged.

- **v2.6.3** — MLSBD captcha works; faster Home feed and
  play start; DNS answers cached.

- MLSBD works with its own captcha solver: its host now
  passes through untouched (like the mirror hosts), and
  the MLSBD plugin loads with the real screen context so
  its captcha dialog can actually show. No other plugin
  is affected.
- Faster Home feed: more sections load in parallel
  (the per-host request cap is unchanged), and title
  healing now stops immediately when a feed or playback
  starts instead of competing with it.
- Faster play start: direct-file and mirror providers
  start after a 3-second quiet period instead of 8, a
  single direct link can start playback after that same
  quiet period, and the opening count finishes its final
  sweep in about 0.3 seconds once the video is ready.
- Faster networking: DNS answers are cached for
  5 minutes on the main client (as posters already
  were), the DNS-over-HTTPS bootstrap uses short
  timeouts and no longer inherits the Cloudflare
  interceptor, and the HTTP cache returns to the
  upstream 50 MiB size. Your saved DNS choice is
  unchanged.
- **v2.6.2** — StreamPlay and similar providers load
  again; slow providers such as MLSBD and CineFreak
  finish their Home feed; 4K / direct-file providers
  play again.
- **v2.6.1** — Slow providers get their full time budget;
  server collection waits for working mirrors; SonyLIV/DRM
  playback follows the upstream shape; signed links are
  never fetched before play.
- **v2.6.0** — Direct-file providers play again: Cloudflare
  is the default DNS over HTTPS once more; saved DNS choices
  are never changed.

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
