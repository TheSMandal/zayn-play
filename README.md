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
  <a href="https://github.com/TheSMandal/zayn-play/releases/latest"><img src="https://img.shields.io/badge/version-2.11.7-00C2A8.svg" alt="Version 2.11.7" /></a>
  <a href="https://www.gnu.org/licenses/gpl-3.0"><img src="https://img.shields.io/badge/License-GPLv3-blue.svg" alt="License: GPL v3" /></a>
  <img src="https://img.shields.io/badge/platform-Android%208.0%2B-green.svg" alt="Android 8.0+" />
  <img src="https://img.shields.io/badge/languages-11-7C4DFF.svg" alt="11 languages" />
</p>

<p align="center">
  <a href="https://zaynplay.netlify.app"><b>Website</b></a> &nbsp;•&nbsp;
  <a href="https://github.com/TheSMandal/zayn-play/releases/latest"><b>Download</b></a> &nbsp;•&nbsp;
  <a href="#features">Features</a> &nbsp;•&nbsp;
  <a href="#installation">Installation</a> &nbsp;•&nbsp;
  <a href="#whats-new">What's new</a> &nbsp;•&nbsp;
  <a href="#developer">Developer</a> &nbsp;•&nbsp;
  <a href="https://github.com/TheSMandal/zayn-play/issues">Report an issue</a>
</p>

---

<table align="center">
  <tr>
    <td align="center"><b>v2.11.7</b><br /><sub>Latest version</sub></td>
    <td align="center"><b>11 Languages</b><br /><sub>Full app language</sub></td>
    <td align="center"><b>Android 8.0+</b><br /><sub>Phone &amp; tablet</sub></td>
    <td align="center"><b>GPLv3</b><br /><sub>Open source</sub></td>
  </tr>
</table>

## 📥 Download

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

## ✨ Features

| 🔎 Discover | ▶️ Player |
|---|---|
| Provider icon tabs on Home — tap to switch the whole feed | Fullscreen landscape playback, straight to playing |
| Home search inside the selected provider | Quality, audio and subtitle options always visible |
| Search tab across all your providers at once | Gestures: seek, scrub, brightness and volume |
| Latest &amp; trending hero, Continue Watching | Picture-in-Picture and external player support |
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

## 🧩 How providers work

Zayn Play itself provides **no video sources**, and no provider is built
into the app. Content comes from providers you install yourself:

1. Go to **Settings → Providers**.
2. Add a **CloudStream repo** by shortcode or `repo.json` URL.
3. Turn the providers you want **ON**.
4. They appear as tabs on **Home** — tap a tab and start watching.

## 🚀 Installation

1. Download the **universal APK** from the
   [latest release](https://github.com/TheSMandal/zayn-play/releases/latest).
2. Open the downloaded file. If Android asks, allow your browser to
   **Install unknown apps** (one-time permission).
3. Tap **Install**, then **Open**.
4. Sign in (or create an account) with your email code, add your
   providers as above, and watch.

### 🔄 Updating

Zayn Play updates itself: open **Settings → Update → Check for updates**,
or accept the update popup when the app opens. Updates come only from
this repository's [Releases](https://github.com/TheSMandal/zayn-play/releases).

### 🔐 Verifying your download

Zayn Play is distributed outside Google Play, so Android may show a
Play Protect notice on first install. Every release APK is signed
with the same certificate — verify a download before installing:

- Package: `app.netlify.zaynplay`
- Signing certificate SHA-256:
  `2671b2dde354cb29cdbba3199596614ceed26e8c7b8c993548ca4fa2c0c75b44`
- Each release page lists the SHA-256 of every APK asset.

Only install APKs from this repository's Releases page or the
official website, and check the hash matches the release notes.

## 🆕 What's new

### v2.11.7

- Repositories and providers now check for updates in the
  background every time the app opens.
- Provider rows now show language, version, size and description.
- Stability and bug fixes throughout.

### v2.11.6

- Back now reliably returns to the previous page instead of
  leaving the app.
- Stability and bug fixes throughout.

### v2.11.5

- Back now reliably returns to the previous page instead of
  leaving the app.
- Stability and bug fixes throughout.

### v2.11.4

- Downloads now always pick a downloadable server; protected
  (DRM) servers stay in-app only.
- Subtitles keep their headers on every path, and play starts
  with your preferred audio language more reliably.
- Error messages now follow your chosen language.
- Profile PINs slow down repeated wrong guesses.
- Background loading stays within its limit, and plugin,
  feed and download sizes are safely bounded.
- Stability and bug fixes throughout.

### v2.11.3

- Search results now always show the correct provider
  name and icon, even when two providers share a name.
- A provider you turned OFF now stays OFF.
- Continue Watching and resume now point to the episode
  you watched most recently.
- Trending See All shows only the trending section.
- Opening the server list can no longer crash when two
  servers share the same address.
- Stability and bug fixes throughout.

Full history is available on the
[Releases page](https://github.com/TheSMandal/zayn-play/releases).

---

## 👨‍💻 Developer

<table>
  <tr>
    <td align="center" width="220">
      <img src="docs/developer.jpg" alt="Samim Mandal" width="180" /><br />
      <b>Samim Mandal</b><br />
      <sub>Developer &amp; Designer</sub>
    </td>
    <td>
      <b>DESIGN BY SAMIM</b><br /><br />
      <i>Proud to be Indian — blessed to be born in India.</i><br /><br />
      🌐 <a href="https://zaynplay.netlify.app">zaynplay.netlify.app</a><br />
      ✉️ <a href="mailto:ZaynPlayOfficial@gmail.com">ZaynPlayOfficial@gmail.com</a><br />
      💬 Telegram: <a href="https://t.me/ZaynPlaySupport">@ZaynPlaySupport</a><br />
      📘 Facebook: <a href="https://www.facebook.com/TheSamimMandal">@TheSamimMandal</a><br />
      📷 Instagram: <a href="https://www.instagram.com/TheSamimMandal">@TheSamimMandal</a><br />
      𝕏 X: <a href="https://x.com/TheSamimMandal">@TheSamimMandal</a><br />
      🧵 Threads: <a href="https://www.threads.net/@TheSamimMandal">@TheSamimMandal</a>
    </td>
  </tr>
</table>

## 📄 License

Zayn Play is free and open-source software, licensed under the
[GNU General Public License v3.0](https://www.gnu.org/licenses/gpl-3.0).

---

<p align="center">
  <b>Zayn Play</b> — WATCH ANYWHERE. ANYTIME.<br />
  <sub>Made with ❤️ in India · DESIGN BY SAMIM</sub>
</p>
