# Zayn Play — update manifest (v2.9.0)

## Why

The updater used to read release metadata from the unauthenticated
GitHub REST API (`api.github.com/.../releases`). That quota is
60 requests/hour/IP; the 5-minute update-popup watcher plus
manual/resume checks burned it, errors were never cached, HTTP
status/headers were discarded, and a watcher error cleared the
pending update popup. Result: update checks failed with
rate-limit errors and new versions could stay invisible.

The REST API is gone from the updater entirely. Metadata now
comes from, in order:

1. **Release asset `update.json`** (primary):
   `https://github.com/TheSMandal/zayn-play/releases/latest/download/update.json`
   Strict schema validation (below); any deviation is an invalid
   manifest, never partially trusted.
2. **Atom fallback** (only on manifest 404 / invalid / network /
   rate-limit): the `releases/latest` redirect (no-follow) names
   the tag; `releases.atom` must contain that exact tag's entry,
   whose body carries `versionCode:` and the per-ABI
   `SHA-256 <abi>:` / `APK SHA-256:` lines. The asset URL is
   constructed pinned to the release, size comes from a HEAD
   request, and a missing hash fails closed
   (`missing_apk_hash` — the update is not offered).
3. **Worker mirror** (only if both GitHub routes fail):
   `https://zayn-play-api.zaynplayofficial.workers.dev/app/update.json`
   Same strict schema. The Worker fetches the GitHub manifest
   server-side, validates it, keeps a last-good copy in D1
   (replaced only by an equal-or-newer versionCode), serves it
   with ETag/`Cache-Control: public, max-age=300`, and answers an
   honest 502 when upstream fails and no last-good exists.

Download verification is unchanged: size, SHA-256, package,
versionCode and signing-certificate checks all still gate the
installer, and the APK may only come from the official GitHub
release hosts.

## update.json schema (schemaVersion 1)

```json
{
  "schemaVersion": 1,
  "packageName": "app.netlify.zaynplay",
  "tag": "v2.9.0",
  "version": "2.9.0",
  "versionCode": 2900,
  "changelog": "English release notes…",
  "assets": [
    {
      "abi": "arm64-v8a",
      "name": "ZaynPlay-2.9.0-arm64-v8a.apk",
      "url": "https://github.com/TheSMandal/zayn-play/releases/download/v2.9.0/ZaynPlay-2.9.0-arm64-v8a.apk",
      "size": 27800000,
      "sha256": "<64 hex chars>"
    }
  ]
}
```

Rules the app enforces exactly:

- `packageName` is `app.netlify.zaynplay`; `tag` is `v<version>`;
  `versionCode` equals the project convention
  `major*1000 + minor*100 + patch`.
- `changelog` is present, a string, at most 20,000 chars.
- `assets` has exactly five entries — `arm64-v8a`, `armeabi-v7a`,
  `x86_64`, `x86`, `universal` — each named
  `ZaynPlay-<version>-<abi>.apk`, each `url` exactly the pinned
  GitHub release download URL for that name, `size` positive and
  sane, `sha256` 64 hex chars.
- The device ABI is selected in `Build.SUPPORTED_ABIS` order,
  universal as fallback. The output record shape the UI consumes
  is unchanged, plus a `source` field
  (`manifest` / `atom` / `worker`).

## Check behaviour

- Transport: cloned `app.baseClient` (same DNS/DoH) with
  CloudflareKiller stripped, HTTP cache disabled, explicit
  User-Agent/Accept, bounded timeouts, status/headers honoured,
  redirects followed manually only to pinned GitHub/Worker hosts.
- ETag per URL: `If-None-Match` revalidation; a 304 reuses the
  persisted last-good record and recomputes `updateAvailable`
  against the installed versionCode.
- Persisted device-local state (own SharedPreferences file
  `zayn_update_meta`, never settings sync): last-good record,
  `checkedAt`, `highestSeenVc` (anti-rollback: an older answer
  from any route never hides a newer seen update), `retryAt`,
  `failCount`.
- Success cache 5 minutes for non-manual checks. A manual check
  bypasses the success cache but respects a rate-limit
  `retryAt` (403/429, honouring `Retry-After`) and returns it;
  the Update screen shows the honest retry time in
  Bengali/English. Network/5xx failures back off exponentially
  (1 min doubling, capped at 1 h). Errors are never reported as
  "up to date".
- Watcher: a failed check keeps the pending popup and its
  snooze; only a successful no-update answer clears it, and the
  `updNotify` setting is re-read before showing or clearing.
  Popup timing (launch + 5-minute watcher + 1-hour snooze) is
  unchanged.

## Release process (every release from v2.9.0)

1. Build the five CI APKs as usual (four ABI splits + universal),
   renamed `ZaynPlay-<version>-<abi>.apk`.
2. Write the English changelog to a file (same text as the
   release notes, including the `versionCode:` and per-ABI
   `SHA-256 <abi>:` / `APK SHA-256:` metadata lines the atom
   fallback reads).
3. Generate the manifest from the exact APK files:

   ```sh
   node scripts/generate-update-manifest.js \
     --version 2.9.0 --version-code 2900 \
     --changelog-file release-notes.md \
     --out update.json \
     ZaynPlay-2.9.0-arm64-v8a.apk \
     ZaynPlay-2.9.0-armeabi-v7a.apk \
     ZaynPlay-2.9.0-x86_64.apk \
     ZaynPlay-2.9.0-x86.apk \
     ZaynPlay-2.9.0-universal.apk
   ```

4. Create the release as a **draft**, upload the five APKs **and
   `update.json`** (six assets), then publish. Never publish
   first and add `update.json` after — in between, every app's
   primary route 404s into the fallback.
5. After publishing, verify:
   - `releases/latest/download/update.json` serves the new
     manifest (version/versionCode match the tag);
   - each asset URL in it downloads the exact file (size/SHA-256
     match);
   - the Worker mirror
     `https://zayn-play-api.zaynplayofficial.workers.dev/app/update.json`
     serves the same version (it refreshes from GitHub on read).
6. **Never replace release assets after publishing.** A replaced
   APK invalidates the published SHA-256 in `update.json` (and
   the atom metadata lines) and every download then fails
   verification. If an asset is wrong, publish a new version.

The Worker mirror deploys from `main` only (`cloud/worker.js`);
until this change is merged and deployed, the mirror route does
not exist in production and the app simply falls through it to
an honest error after the GitHub routes.
