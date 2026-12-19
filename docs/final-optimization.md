# Zayn Play — Final Optimization & Stability Pass (TEST branch)

Branch: `engineering/final-optimization-pass` from
`engineering/ultimate-safe-optimization` tip `797d0052`.
Main (`d5fd7624`, v2.8.7/2807) untouched. No merge, no release.
TEST APK versionName `2.8.7-final-test`, versionCode 2807
(installs over v2.8.7 and the ultimate TEST APK, and back).
UI/branding/player/watermark/login/settings/backup unchanged.
No device/emulator in the build VM: on-phone proof pending.
No benchmark numbers invented; device benchmarks BLOCKED here.

Baseline universal APK 53,327,494 B. Ultimate TEST universal
52,336,590 B. Final TEST sizes/SHA-256/CI run: see delivery report
(`final-optimization-report.md` delivered with the APKs).

## Fixes implemented (SAFE, proven root cause each)

1. Direct-file download resume: a `206` response with a missing or
   unparseable `Content-Range` was appended to the partial file
   without proof the body starts at the resume offset — two
   different byte ranges could be spliced into one corrupt file.
   Now treated exactly like a mismatched start: restart from zero
   once, then fail. (`ZaynDownloads.kt`)
2. HLS segment download: the `.part` file is always written from
   scratch, but a suffix `206` body was renamed into place as a
   complete segment (truncated, corrupt). Now a `206` is accepted
   only when `Content-Range` starts at 0; anything else is a
   retryable I/O failure. The stream also aborts as soon as it
   outgrows its declared length instead of after filling storage.
   (`ZaynDownloads.kt`)
3. Updater download: the body was streamed unbounded and only
   size-checked after the loop, so a wrong/endless body could fill
   storage first; and a plain I/O failure left the partial APK/ZIP
   in cacheDir (only cancellation deleted it). Now the stream
   aborts past the release asset's declared size and the failure
   path deletes the partial. Verified-APK paths return, never
   throw, so a verified APK is never deleted here.
   (`ZaynUpdater.kt`)
4. Cinzel Bold font (46,124 B) removed: both wordmark surfaces
   (Home, player watermark) request `FontWeight.Black`; the Bold
   family entry was never selected for rendering. Black alone
   renders identically. (`ZaynDesign.kt`, `res/font/`)

## Classification of audited areas

| Area | Class | Finding / reason |
|---|---|---|
| Compose recompositions / lazy-attach hosts | CONDITIONAL | Real waste suspected, but navigation/toast/admin-instant-apply timing needs a phone round; no change without device proof. |
| Background polling / hidden collection | SAFE as-is | Ban poll (15 s) and update watcher (5 min) already start in `onResume` and stop in `onPause`; single-flight guards present. No change needed. |
| Cloudflare duplicate handling | CONDITIONAL | Failed solve still ends in one bare replay (original response already closed). Holding the original response open across a 25–60 s solve risks a stale body on return; request-scoping is a medium-risk refactor. Needs phone logs with a CF-protected provider. |
| HTTP client lifecycle/cache | CONDITIONAL | Shared process-wide http_cache already; base-client rebuild per onCreate and write-mostly cache behaviour touch provider/plugin identity — own round with phone logs. |
| Search cancellation/deadlines/retries | SAFE as-is | Debounce + job cancellation, 20 s no-retry-when-results cap and retry budget already in place from prior rounds. No proven defect found. |
| HLS resume / Range validation | SAFE — fixed | Items 1–2 above. Full HLS resume fingerprint/If-Range remains CONDITIONAL (segment identity across re-resolve needs device download tests). |
| Updater interrupted recovery | SAFE — fixed (cap+cleanup) | Resume-from-partial remains CONDITIONAL: SHA-256/size/cert verification makes a wrong resume fail closed, but Range support on the asset CDN and installer hand-off need a phone round. |
| OTP worker atomicity/duplicate | CONDITIONAL | Verify path reads attempts then increments non-atomically; concurrent verifies could exceed the attempt cap or double-issue. Fix is a conditional UPDATE/DELETE in the worker, but the worker is production login — not changed from a TEST branch; deploy + live OTP test required. |
| Player/image cache memory | SAFE as-is | Poster cache bounded, exact-size decode, trim-memory clearing (incl. centered icon cache from ultimate round). Player 1 s ticker whole-screen recompose: CONDITIONAL, playback phone test. |
| APK size/resources | SAFE — fixed (font) | Logo triplication (3 byte-identical 73,729 B PNGs in app/home-ui/account-ui) CONDITIONAL: dedup changes density bucket (nodpi vs xxxhdpi) on login surfaces — visual proof on phone required. Legacy native-lib packaging CONDITIONAL/owner decision. R8/minify UNSAFE (plugin dex links host class names). WebP conversion CONDITIONAL (visual). |

## Verification

- Regression gate (`phase-6-migration-checks.js`): output on this
  branch tree is byte-identical to the ultimate branch tree
  (96 PASS / 3 FAIL in this VM invocation: vendor-dir-identical vs
  pristine, ZaynPlayer baseline-hash pin from the ultimate
  applicationContext change, version-name mega-check pinning
  `2.8.7` — all intentional on a TEST branch; the Cinzel Bold pin
  sits inside that same mega-check). No new gate failure.
- New-logic checks: 9/9 PASS (Content-Range parsing cases for
  direct/segment paths, cap boundaries).
- CI build on branch + APK badging/permissions/cert/size in the
  delivery report. Device scenarios BLOCKED in VM — owner phone
  test is the proof. Nothing claimed fixed on-phone.
- Rollback: reinstall v2.8.7 release APK (same versionCode/signing);
  branch can be deleted without affecting main or ultimate branch.

## CI / APK verification (final)

- CI run `50494446480` on `engineering/final-optimization-pass`
  (head `f113684d`): **success**, 5 APKs in artifact `17312865976`.
- Universal: 52,311,402 B (baseline v2.8.7 53,327,494 B,
  −1,016,092 B; ultimate TEST 52,336,590 B, −25,188 B),
  SHA-256 `bc03518fd0e883b7938121d77f2111941ba941d86326ae5c927c566877dd86ba`.
- arm64-v8a: 27,878,588 B (ultimate TEST 27,903,776 B, −25,188 B),
  SHA-256 `b2f8b64a558025514545883f2b3b66684ebed9d5f52172e3f82c72d56eaa55c1`.
- Badging: `app.netlify.zaynplay`, versionCode 2807,
  versionName `2.8.7-final-test`, minSdk 26, targetSdk 34.
- Permissions: identical to ultimate TEST APK (no
  POST_NOTIFICATIONS).
- Signing cert DER-scan fingerprint (both APKs):
  `2671b2dde354cb29cdbba3199596614ceed26e8c7b8c993548ca4fa2c0c75b44`
  — same key as v2.8.7/ultimate, update-installs over both and back.
