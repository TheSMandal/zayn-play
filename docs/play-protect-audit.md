# Play Protect audit — security/play-protect-audit

Status: audit/testing branch only, based on main v2.8.4. Nothing
here merges to main without the owner's explicit approval after
on-phone testing. No bypass, no obfuscation, no renaming tricks:
every change is a legitimate capability reduction or transparency
improvement. The in-app update is kept, as ordered.

## Proven root cause (owner's phone, 2026-12-19)

- Main v2.8.4, which declares `REQUEST_INSTALL_PACKAGES` for the
  in-app updater: Play Protect scan -> "Harmful app blocked".
- A testing APK identical in the relevant respects but without
  that permission (update handed to the browser): scan -> "This
  app looks safe". A second no-permission variant (Downloads-flow
  update) also scanned without the harmful verdict, but its
  update UX was rejected by the owner.

So on this device the harmful classification is driven by the
install-packages capability shape (sideloaded app that can
download and install APKs), not by the provider plugin loading,
the admin provider-control channel, or the signing key — those
were present in both the blocked and the safe scans. Keeping the
in-app update means keeping `REQUEST_INSTALL_PACKAGES`, so this
branch is expected to still trigger the warning until Google
re-reviews the app (appeal below) or distribution changes. That
is stated plainly: this branch does not claim to remove the
warning while the permission stays.

Reference: https://developers.google.com/android/play-protect/warning-dev-guidance
Appeal form: https://support.google.com/googleplay/android-developer/contact/protectappeals

## Why FileProvider ACTION_VIEW without the permission is not a way out

On Android 8+ installs are authorised per source app. An app
that does not declare `REQUEST_INSTALL_PACKAGES` cannot be
granted "install unknown apps", and firing an `ACTION_VIEW`
installer intent for an APK through a FileProvider URI is
blocked by the system installer (it fails / is refused for that
source) instead of showing an install prompt. The permission is
exactly the declaration that makes the per-source grant
possible, so "keep in-app install, drop the permission" is not
a viable combination.

System-mediated alternatives (not adopted in this branch, which
keeps the in-app update as ordered), with honest limits:

- Browser handoff: the app opens the official GitHub release
  asset URL; the browser downloads and owns the install prompt.
  Proven "looks safe" on the owner's phone, but extra taps and
  the browser needs its own install-unknown-apps grant.
- DownloadManager + notification tap: the system downloads the
  APK and the user taps the system notification to install.
  The installing source is then the system/Downloads, not this
  app. Limits: notification permission/visibility, the file
  lands in Downloads (UX the owner already rejected), and the
  app loses its pre-install hash/certificate verification gate.
- Share/open-with Files: hand the downloaded APK to a file
  manager to install. Same verification loss, extra steps, and
  behaviour varies by file manager.

## Audit evidence (main v2.8.4 universal APK)

- Package `app.netlify.zaynplay`, versionCode 2804, minSdk 26,
  targetSdk 34, compileSdk 36. Release build, not debuggable,
  R8 minify/shrink OFF (provider plugins link against host
  class/member names; R8 would break them, and obfuscation is
  not a remediation).
- Signing: one RSA-2048 signer, certificate SHA-256
  `2671b2dde354cb29cdbba3199596614ceed26e8c7b8c993548ca4fa2c0c75b44`,
  the same key as every previous release; APK Signature Scheme
  v2 + v3 (v1 off, unnecessary at minSdk 26; v4 off, needs a
  sidecar file).
- Merged permissions (8, none dangerous/runtime-prompt):
  INTERNET, ACCESS_NETWORK_STATE, REQUEST_INSTALL_PACKAGES,
  FOREGROUND_SERVICE, FOREGROUND_SERVICE_DATA_SYNC, WAKE_LOCK
  (WorkManager), RECEIVE_BOOT_COMPLETED (WorkManager),
  DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION (AndroidX, signature).
- Exported components: MainActivity (launcher) plus library
  components guarded by BIND_JOB_SERVICE / DUMP permissions.
  FileProvider and the download service are not exported.
- Cleartext traffic: blocked (`usesCleartextTraffic="false"`,
  now also an explicit network security config, system CAs only).
- Backup: allowBackup with rules excluding the encrypted account
  store and legacy preferences from cloud backup and transfer.
  Library/history database and ordinary settings preferences are
  still included — owner decision, noted as a remaining item.
- Sensitive APIs in own code: none for device IDs, IMEI, SIM,
  SMS, contacts, location, camera, microphone or installed
  package enumeration. Clipboard is read only for a user-tapped
  paste action in Settings. No shell execution anywhere.
- Dynamic code: one place — the vendored CloudStream
  PluginManager loads user-added provider plugins (.cs3) with
  InMemoryDexClassLoader / PathClassLoader. Core provider
  mechanism; removing it removes all providers. Downloads are
  HTTPS-only (this branch) and hash-checked against the repo
  manifest when a hash is present.
- TLS: first-party traffic (account API, GitHub update, repo
  manifests, plugin downloads) uses a verifying client. A
  separate trust-all client (`insecureApp`, upstream CloudStream
  plugin ABI) exists for provider plugins that must reach sites
  with broken certificates, and the captcha WebView proceeds on
  SSL errors; both are plugin/provider-compatibility surfaces,
  documented here rather than hidden. Removing them would break
  providers that depend on them.
- SDKs: AndroidX, Media3, OkHttp, Conscrypt, NewPipeExtractor,
  jsoup/ksoup, Jackson, Gson, Rhino, WorkManager, Room,
  DataStore, security-crypto. No ads, analytics or tracking SDK.
  Several versions are pinned by the frozen Kotlin 1.9.24
  toolchain (documented in app/build.gradle.kts); upgrading them
  is a toolchain round of its own, not done here on a guess.
- Native libraries: 8 per ABI — Media3/FFmpeg (nextlib:
  avcodec, avutil, swresample, swscale, media3ext), Conscrypt,
  DataStore counter, graphics path. Standard, from Maven.

## Changes on this branch (confirmed issues only)

1. HTTPS-only code downloads: repo manifest/plugin-list fetches
   and `.cs3` plugin downloads refuse non-HTTPS URLs. Before, a
   plain-http repo/plugin URL would be fetched as-is, so a
   network attacker could rewrite the manifest (and its hashes)
   or serve arbitrary plugin code where no hash was present.
2. Updater download allowlist: the update APK may only be
   fetched over HTTPS from github.com /
   objects.githubusercontent.com /
   release-assets.githubusercontent.com, and an APK asset with
   no published SHA-256 (neither asset digest nor APK hash line)
   is now refused (fail closed, like ZIP assets already were).
   Existing SHA-256 + certificate + package + version checks
   are unchanged. In-app update UX is unchanged.
3. Captcha WebView hardening: file access, content access,
   file-URL origin access and mixed content explicitly off
   (WebView defaults file/content access ON). JS, DOM storage
   and cookies stay — the challenge flow needs them.
4. Explicit network security config (cleartext off, system CA
   anchors only) — the targetSdk 34 defaults, made auditable.
5. SECURITY.md transparency document (permissions, updater
   verification, plugin model, account data).
6. Testing version label `2.8.4-audit`, versionCode 2804
   unchanged, so it reinstalls over v2.8.4 and back.

No UI, branding, provider, playback or admin behaviour changes.
Permissions before/after: identical (the in-app update and its
permission are kept by order).

## Deliberately not done

- Removing `REQUEST_INSTALL_PACKAGES` / the in-app update:
  proven to clear the harmful verdict, but the owner ordered
  the in-app update kept. The browser/Downloads variants exist
  on their own branches for comparison.
- Removing dynamic plugin loading or the trust-all plugin
  client / WebView SSL proceed: breaks providers; also proven
  not to be the verdict driver on the owner's phone.
- R8 obfuscation/minify: breaks plugin host linking; evasion
  optics, not remediation.
- targetSdk 34 -> 35/36: not the warning cause (34 on
  Android 16/API 36 is exactly two levels below); migration
  changes edge-to-edge and foreground-service rules and needs
  its own round with on-phone testing.
- Dependency upgrades under the frozen toolchain: unproven
  without a toolchain round; no guessing.
- Renaming endpoints/classes/strings to look less like remote
  control: evasion, not remediation. Not done.

## Appeal preparation (owner submits himself)

Form: https://support.google.com/googleplay/android-developer/contact/protectappeals
It asks for: email, developer name, package name, SHA-256 hash
of the APK as uploaded to VirusTotal, and supporting
information (max 1000 chars). Decisions are final and no
response is sent, per Google's guidance.

Ready values:

- Package: `app.netlify.zaynplay`
- Developer: Samim Mandal (Zayn Play)
- Signing certificate SHA-256:
  `2671b2dde354cb29cdbba3199596614ceed26e8c7b8c993548ca4fa2c0c75b44`
- Source: https://github.com/TheSMandal/zayn-play (GPL-3.0)
- Release: https://github.com/TheSMandal/zayn-play/releases/tag/v2.8.4
- APK SHA-256: upload the exact universal release APK to
  VirusTotal first and use that file's SHA-256, as the form asks.

Suggested supporting text (under 1000 chars):

> Zayn Play (app.netlify.zaynplay) is an open-source (GPL-3.0)
> streaming app distributed from our GitHub releases. On install,
> Play Protect blocks it as harmful. We audited the APK: no
> SMS/accessibility/notification-listener/overlay/location/
> contacts permissions, no ads or analytics SDKs, no shell
> execution, cleartext traffic disabled, one consistent release
> signing key. The same build without the install-packages
> permission scans as safe. That permission is used only for
> self-update from our official GitHub release, after SHA-256
> and signing-certificate verification; the app never installs
> other packages. Provider plugins are loaded only from
> repositories the user explicitly adds over HTTPS. We believe
> the harmful classification is a false positive and request a
> re-review.

## Owner test plan

1. Install the audit testing APK over v2.8.4; note the exact
   Play Protect verdict (expected: still blocked while the
   in-app update permission is kept — report the exact text).
2. Providers, Home and playback unchanged; repo add/refresh and
   provider ON/OFF still work (HTTPS repos unaffected).
3. Settings -> Update check still works; no update loop.
4. Submit the appeal with the values above if he chooses.
   Merge to main only on the owner's word after testing.
