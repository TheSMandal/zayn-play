# Play Protect audit — security/play-protect-remediation

Status: audit/testing branch only. Nothing here merges to main
without the owner's explicit approval after on-phone testing.
No bypass, no obfuscation, no renaming tricks: every change is a
legitimate capability reduction or transparency improvement.

## What the warning is

On install, Play Protect shows a direct harmful / data-risk style
warning for the sideloaded APK. It stayed on v2.8.0, which was
rebuilt from the pre-remote-access v2.7.2 source with nothing new
added — so the admin provider-control channel is not the cause.
Google's developer guidance lists the harmful-app category as a
classifier decision; appeals exist, but no code change guarantees
the warning disappears for a sideloaded app.

Reference: https://developers.google.com/android/play-protect/warning-dev-guidance
Appeal form: https://support.google.com/googleplay/android-developer/contact/protectappeals

## Evidence (v2.8.4 universal APK, main)

- Package `app.netlify.zaynplay`, versionCode 2804, minSdk 26,
  targetSdk 34, compileSdk 36. Release build, not debuggable,
  R8 minify/shrink OFF (see below).
- Signing: one RSA-2048 signer, certificate SHA-256
  `2671b2dde354cb29cdbba3199596614ceed26e8c7b8c993548ca4fa2c0c75b44`,
  same key as every previous release. v2.8.4 adds APK Signature
  Scheme v3 alongside v2 (same certificate; v1 off, unnecessary
  at minSdk 26; v4 off, needs a sidecar file).
- Merged permissions (8, none dangerous/runtime-prompt):
  INTERNET, ACCESS_NETWORK_STATE, REQUEST_INSTALL_PACKAGES,
  FOREGROUND_SERVICE, FOREGROUND_SERVICE_DATA_SYNC, WAKE_LOCK
  (WorkManager), RECEIVE_BOOT_COMPLETED (WorkManager),
  DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION (AndroidX, signature).
  No SMS, accessibility, notification-listener, overlay,
  QUERY_ALL_PACKAGES, all-files, location, contacts, camera or
  microphone permission. POST_NOTIFICATIONS removed in v2.8.2.
- Exported components: MainActivity (launcher) plus library
  components guarded by BIND_JOB_SERVICE / DUMP permissions.
  No exported provider; FileProvider is not exported.
- Cleartext traffic: blocked by default at targetSdk 34 and now
  declared `usesCleartextTraffic="false"` explicitly (v2.8.4).
- Backup: allowBackup with rules excluding the encrypted account
  store and legacy preferences from cloud backup and transfer.
- Sensitive APIs in own code: none found for device IDs, IMEI,
  SIM, SMS, contacts, location, camera, microphone or installed
  package enumeration. Clipboard is read only for a user-tapped
  paste action in Settings.
- Dynamic code: exactly one place — the vendored CloudStream
  PluginManager loads user-added provider plugins (.cs3) with
  InMemoryDexClassLoader / PathClassLoader. This is the app's
  core provider mechanism; removing it removes all providers.
  No shell execution (Runtime.exec / ProcessBuilder) anywhere.
- SDKs: AndroidX, Media3, OkHttp, Conscrypt, NewPipeExtractor,
  jsoup/ksoup, Jackson, Gson, Rhino, WorkManager, Room,
  DataStore, security-crypto. No ads, analytics or tracking SDK.
- Native libraries: Media3/FFmpeg (nextlib), Conscrypt,
  DataStore counter, graphics path — 8 per ABI, standard.

## Risk-shaped capabilities (the honest list)

1. Sideload distribution outside Google Play — no store
   reputation. Cannot change without Play publishing (paid,
   policy risk for this app category; owner's decision).
2. `REQUEST_INSTALL_PACKAGES` + in-app self-update download and
   installer handoff — the classic dropper shape, even though
   here it only installs this app's own verified update.
3. Runtime loading of provider plugin code the user added.
4. Server-driven provider configuration changes applied silently
   (owner admin control) — polling a first-party HTTPS endpoint
   with the account's own session; no device data collected
   beyond account sync the user signed into.

Items 3 and 4 are core, owner-ordered features. Item 2 is the
only one that can be removed without breaking providers.

## This branch (testing variant)

- Removes `REQUEST_INSTALL_PACKAGES` from the manifest.
- Update flow hands the official GitHub release asset URL to the
  user's browser (https + github.com host check); the browser
  downloads the APK and owns the install prompt. The app contains
  no self-install code path: installer intent, unknown-sources
  settings handoff and the in-app update download/install
  machinery are removed from the flow.
- versionName `2.8.4-audit`, versionCode 2804 (same as main
  v2.8.4, so it reinstalls over it and back).
- Everything else identical to main v2.8.4, including providers,
  plugin loading, signing key and permissions otherwise.

Trade-off the owner must accept before any merge: updates take
extra taps (browser download, then install from the browser,
which needs its own install-unknown-apps grant), in-app download
progress/verification of the update APK is gone, and the warning
may still appear because items 1, 3 and 4 remain.

## Deliberately not done

- R8 obfuscation/minify: provider plugins link against host
  class/member names; R8 would strip host-unreferenced plugin
  API and break providers. Obfuscation can also look more, not
  less, suspicious to heuristics.
- Removing dynamic plugin loading: breaks every provider.
- targetSdk 34 -> 35/36 in this branch: not the warning cause
  (the too-old warning needs target more than 2 API levels below
  the device; 34 on Android 16/API 36 is exactly 2), and the
  migration changes edge-to-edge and foreground-service rules —
  needs its own round with on-phone testing.
- Removing WAKE_LOCK / RECEIVE_BOOT_COMPLETED: both come from
  WorkManager and keep the periodic auto-backup scheduled across
  reboot; removing them silently degrades backup reliability.
- Renaming endpoints/classes/strings to look less like remote
  control: that is evasion, not remediation. Not done.

## Appeal preparation (owner submits)

Form: https://support.google.com/googleplay/android-developer/contact/protectappeals
It asks for: email, developer name, package name, SHA-256 hash of
the APK as uploaded to VirusTotal, and supporting information
(max 1000 chars). Decisions are final and no response is sent.

Ready values:
- Package: `app.netlify.zaynplay`
- Developer: Samim Mandal (Zayn Play)
- Signing certificate SHA-256:
  `2671b2dde354cb29cdbba3199596614ceed26e8c7b8c993548ca4fa2c0c75b44`
- Source: https://github.com/TheSMandal/zayn-play (GPL-3.0)
- Release: https://github.com/TheSMandal/zayn-play/releases/tag/v2.8.4
- APK SHA-256: use the universal asset hash from the release page
  (also upload that exact file to VirusTotal first, as the form
  asks for the hash of the uploaded file).

Suggested supporting text (under 1000 chars):

> Zayn Play (app.netlify.zaynplay) is an open-source (GPL-3.0)
> streaming app distributed from our GitHub releases. On install,
> Play Protect shows a harmful-app warning. We audited the APK:
> no SMS/accessibility/notification-listener/overlay/location/
> contacts permissions, no ads or analytics SDKs, no shell
> execution, cleartext traffic disabled, standard APK/ZIP
> headers, one consistent release signing key. The app loads
> provider plugins that the user explicitly adds by repository
> URL (CloudStream-compatible .cs3 extensions) and can update
> itself from its official GitHub release after SHA-256 and
> signing-certificate verification. We believe the harmful
> classification is a false positive and request a re-review.

## Test plan for the owner

1. Install the audit APK over v2.8.4; note whether the Play
   Protect warning changes (same / softer / gone).
2. Open the app: providers, Home, playback unchanged.
3. Settings -> Update -> check, tap update: browser should open
   the GitHub download; install from the browser works.
4. Report the exact warning text either way. Merge to main only
   on the owner's word after this test.
