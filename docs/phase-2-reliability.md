# Zayn Play — Phase 2: Download & Auth Reliability (TEST)

Branch `engineering/phase-2-reliability` from `engineering/phase-1-performance`
(tip `d9ce6f22`). Main untouched (`d5fd7624`, v2.8.7). versionName
`2.8.7-phase2-test`, versionCode 2807 — installs over v2.8.7/Phase 1 TEST,
rollback by reinstalling the v2.8.7 release APK. No merge, no release.

## Proven gaps fixed

1. **HLS segment identity was position only** (`seg-%05d`, resume-skip by
   existence). A re-resolved/changed playlist spliced old segments by index.
   Now an identity manifest (`.zayn-hls-manifest.json`, atomic write) binds
   each segment/key/init to index, media sequence, duration, discontinuity,
   key/map context, chosen variant and origin+path (query stripped so signed
   token rotation still resumes when playlist structure is identical).
   Mismatch deletes and re-downloads; stale indices deleted; complete files
   must match recorded size + head/tail SHA-256. Legacy partials with no
   manifest are wiped once (identity unprovable), completed downloads untouched.
2. **Partial HLS segments never resumed** (`.part` deleted each attempt) and a
   short-range 206 could rename as a complete truncated segment. Now `.part`
   resumes with Range + If-Range (strong ETag/Last-Modified) or a 64 KiB
   overlap proof; Content-Range start/end/total and Content-Length are fully
   validated (`ResumeLogic`); short 206 loops; 416 completes only when the
   parsed total equals the partial size.
3. **Direct download** had no final completeness gate and trusted a 416 with
   no total. Both fixed: written must equal known total; no-total 416 restarts.
4. **Updater had no resume**: interrupted ~53 MB update restarted from zero,
   partial deleted on cancel/IO/process death. Now bytes land in
   `ZaynPlay.apk.part`/`ZaynPlay.zip.part` bound by sidecar
   `ZaynPlay.update.json` to the exact update identity (url, size, SHA-256,
   APK SHA-256, versionCode, zip flag) plus validators. Same ResumeLogic
   append rules; size + SHA-256 gate before rename to the installable final
   name; existing extract + `verifyApk` (package, versionCode, signing cert
   vs installed) unchanged. Installer only ever sees the verified final file.
   `installDownloadedApk` now fails closed (`stale_apk`) without hash +
   versionCode binding.
5. **OTP verify was not atomic**: attempt limit was SELECT-then-increment
   (parallel guesses bypassed the 5-attempt cap), duplicate correct verifies
   both minted sessions, and unconditional writes could burn/delete a
   replacement code; request rate limit had the same race. Now guarded
   conditional UPDATE/DELETE/upsert with `RETURNING` and code-hash pinning:
   at most 5 claims per code, exactly one consume winner, request claim
   atomic (5/hour), signup insert conflict-safe, ban re-checked before
   session issuance. Status codes/error strings preserved.
   NOTE: Worker auto-deploys from main only — this OTP change has zero
   production effect until merge, and needs a staging D1 check then.

## Tests

- ResumeLogic logic tests: 23/23 PASS (206/200/416/invalid Content-Range,
  ETag change, If-Range selection, identity reuse/discard).
- OTP atomicity tests (mock D1/SQLite, SQL extracted from patched worker):
  10/10 PASS — old logic reproduced >5 parallel guesses evaluated; new:
  exactly 5 counted, 1 of 10 parallel correct succeeds, superseded code
  cannot touch replacement, 5 of 20 parallel requests sent.
- Regression gate: 97 PASS / 2 FAIL — both intentional TEST pins
  (`player-ZaynPlayer-baseline-hash`, `version-name-2.8.7`), same as Phase 1.
- Device/CDN/live-OTP tests: BLOCKED in this VM (no phone/emulator, Worker
  change not deployed). Nothing claimed fixed on-phone.

## Risks

- One-time wipe of legacy HLS partials without a manifest.
- Query-only segment identity (same path, id in query) relies on structure
  fingerprint equality.
- No server content hash for HLS segments: consistent lying server not
  detectable; updater is fully protected by final SHA-256 + cert.
- GitHub asset host ignoring Range falls back to 200 rewrite (correct,
  no bandwidth saved that attempt). cacheDir eviction loses partial safely.

## Phone test instructions

Install over current build; Settings/About shows `2.8.7-phase2-test`.
Pause an HLS download mid-way, resume — completes and plays offline.
Change quality on a paused download — refetches, never splices.
Start an update download, kill the app mid-download, reopen and download
again — progress resumes instead of restarting; install only after verify.
Login/signup OTP still works normally.

## Owner-test fix (black screen / dead Login-Signup taps)
Phase 1 narrowed Browse/Account/Providers host recomposition with
derivedStateOf(toast/backStack). Account child screens (Login, Settings,
Downloads) read vm.uiState.value directly and rely on the host recomposing
on every uiState change, so welcome->login/signup mode changes never
repainted. All three hosts restored to full collectAsState (main
behaviour). versionName 2.8.7-phase2-fix-test, versionCode 2807.
