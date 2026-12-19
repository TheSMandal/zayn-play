# Security policy — Zayn Play

Zayn Play (`app.netlify.zaynplay`) is an open-source (GPL-3.0)
streaming app distributed from this repository's GitHub releases.
It is not distributed through Google Play.

## Permissions

The app declares five permissions; two more arrive from AndroidX
WorkManager, plus one signature-level AndroidX permission:

- `INTERNET`, `ACCESS_NETWORK_STATE` — streaming and connectivity checks.
- `REQUEST_INSTALL_PACKAGES` — in-app update only (see below).
- `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_DATA_SYNC` — user-started downloads.
- `WAKE_LOCK`, `RECEIVE_BOOT_COMPLETED` — WorkManager scheduled backup.

No SMS, accessibility, notification-listener, overlay,
all-files access, location, contacts, camera or microphone
permission is requested. Cleartext traffic is disabled
(`usesCleartextTraffic="false"` plus an explicit network security
config trusting only system CA anchors).

## In-app update

Updates are checked against this repository's GitHub releases API.
Before the system installer is ever opened, the downloaded APK
must pass all of: download only from official GitHub release hosts
over HTTPS; SHA-256 match against the release metadata (fail
closed when no hash is published); package name match;
versionCode match and newer than installed; signing-certificate
match against the installed app's own certificate. Any failure
deletes the file. The app never installs any other package.

## Provider plugins

Providers are not bundled. The user explicitly adds a repository
URL; the repository manifest and the provider plugins (`.cs3`,
CloudStream-compatible) are downloaded over HTTPS only, verified
against the SHA-256 hash in the manifest when present, and loaded
at runtime. A plugin is code the user chose to add; only add
repositories you trust.

## Account data

Sign-in is email OTP against the project's own HTTPS API. Session
tokens are stored in encrypted storage (AndroidX security-crypto,
AES-256) and excluded from Android cloud backup and device
transfer. There are no advertising, analytics or tracking SDKs.

## Reporting

Please report security issues through this repository's GitHub
issues, without including personal data or credentials.
