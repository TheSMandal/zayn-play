# Zayn Play — Phase 3: APK Optimization + Fresh-Account Delay (TEST ONLY)

Branch `engineering/phase-3-apk-optimization` from verified Phase 2-fix tip
`cef9718bf1c755274f24aea8422ea401b2c1a28f`. APK built at branch tip
`9db4b53f49d892311984da4d84fd5b6da72694f5` (this report is a docs-only
commit after the CI build; APK bytes unchanged by it).
Main `d5fd7624151116c80ce29ed7519eb42398c86420` (v2.8.7/2807) verified
unchanged before and after. No merge, no release (latest release still
v2.8.7, id `489078024`, draft=false, 5 assets).
versionName `2.8.7-phase3-test`, versionCode 2807, package
`app.netlify.zaynplay` — installs over v2.8.7 / Phase 2-fix TEST;
rollback by reinstalling the v2.8.7 release APK.
UI/branding/player/watermark/login/email-OTP-manual/providers/extractors/
navigation/settings/backup unchanged. Phase 1/2 intact: hosts keep full
`collectAsState()` (never re-narrowed), `stageVisible` gate, Cloudflare
failed-solve guard, warm HTTP reuse + insecure rebuild, HLS/updater resume,
OTP atomicity. Vendor unchanged (gate vendor checks PASS).

## Commits (isolated, in order)

1. `be518c2c8772` add `ic_logo_home_dark.webp`
2. `35c693f90a14` add `ic_logo_splash.webp`
3. `b1769b2ab56c` delete replaced `ic_logo_home_dark.png`
4. `566e28bd40d5` delete replaced `ic_logo_splash.png`
5. `5ac1d919b23f` versionName `2.8.7-phase3-test`
6. `62d20c49a264` repo-card photo priority icon lane (fresh-account fix)
7. `9db4b53f49d8` provider load gate Semaphore(4) + selected-first restore

## 1. Logo / asset audit

Every file under every module `res/` was reference-checked (Compose
`R.drawable`, manifest, layouts, themes, adaptive icon). Result: **no
confirmed-unused resource exists** — all drawables/mipmaps/fonts/layouts/
xml are referenced; day/night splash variants differ in colour (not
duplicates); social/player vectors are used; `splash_transparent` is the
window splash icon in both themes. Nothing was deleted as "unused".

The one true duplicate set: the preview TV logo artwork is byte-identical
(SHA-256 prefix `423ede9cb07da896`, 73,729 B, 1024×1024 RGBA) in three
modules, all referenced:
- `account-ui/drawable-nodpi/ic_preview_tv_logo.png` (login/signup/OTP/
  profiles/update) — **kept byte-identical** (owner preview icon; gate pin
  on this exact path; unique nodpi name prevents the v2.7.0 library
  collision).
- `home-ui/drawable-xxxhdpi/ic_logo_home_dark.png` (Home phone 54dp + TV
  60dp, explicit sizes) — converted (below).
- `app/drawable-xxxhdpi/ic_logo_splash.png` (splash 248dp + update popup
  120dp, explicit sizes) — converted (below).

Full dedupe to one copy was rejected with evidence: `home-ui` is the
dependency of `account-ui`/`app`, so the single copy would have to move
module and rename, breaking the gate-pinned `ic_preview_tv_logo` path and
changing density bucket (nodpi vs xxxhdpi) on login surfaces — visual risk
for ~46 KB. `docs/logo.png` (84,094 B) is README-only, not in the APK.

## 2. WebP conversion (safe only)

Converted, same resource name + same density qualifier, refs untouched:
- `ic_logo_home_dark.png` 73,729 B → `ic_logo_home_dark.webp` 27,224 B
- `ic_logo_splash.png` 73,729 B → `ic_logo_splash.webp` 27,224 B

Lossless WebP, `exact=true`: decoded output is **pixel-identical** to the
PNG (all RGBA bytes equal, verified programmatically; alpha extrema
0–255 preserved; 1024×1024 unchanged). Decoded image visually inspected
on dark and light backgrounds — same preview TV artwork, transparent
outside. In-APK: each went 68,012 B (aapt-crunched PNG, stored) →
27,224 B stored WebP; total APK saving 81,570 B (incl. dex growth from
the two fresh-account fixes).

Skipped with reasons:
- `ic_preview_tv_logo.png`: preserved exactly (above).
- `ic_launcher_foreground.png` (69,074 B; lossless WebP would be
  29,458 B) + 5 legacy `mipmap-*/ic_launcher.png` (29,565 B total):
  launcher/adaptive-icon rendering is OEM/TV-launcher territory;
  minSdk 26 uses the adaptive icon, but a broken launcher icon is a
  branding failure for ~40 KB — not proven safe on phone/tablet/TV/Fire TV.
- `developer_photo.jpg` (40,546 B): lossless WebP is 281,782 B, lossy
  q90 is 51,958 B — both larger; conversion is pointless.
- Provider icons already WebP (19 files, 256×256). Largest
  `provider_cncverse.webp` 24,358 B; lossy re-encode q90 saves only
  ~2.2 KB with quality loss — skipped.
- No animation/nine-patch/vector assets exist to convert.

Gate pins: none weakened. The `ic_preview_tv_logo.png` pin still passes
inside its mega-check exactly as before (that check already fails only
for the intentional TEST version label + removed Cinzel Bold).

## 3. Native (.so) audit — decision: retain everything

Phase 2-fix universal (52,327,790 B): `lib/` = 31,894,116 B stored
uncompressed, 8 libs × 4 ABIs. Per ABI: arm64-v8a 7,658,080 B,
armeabi-v7a 6,409,712 B, x86 8,782,244 B, x86_64 9,044,080 B.
Each split APK contains only its own ABI (verified).
Libs per ABI: `libavcodec` (nextlib FFmpeg software decode),
`libconscrypt_jni` (TLS provider, pinned 2.5.2), `libswscale`,
`libavutil`, `libmedia3ext`, `libswresample`,
`libandroidx.graphics.path`, `libdatastore_shared_counter`.
No duplicate .so: same name across ABIs has different SHA-256 (different
architecture builds); no duplicates within an ABI. All are runtime
dependencies of shipped features (software decoding setting, Conscrypt
TLS, Compose graphics, DataStore). **No ABI or library removed** —
armeabi-v7a/x86/x86_64 keep old TV/Fire TV/emulator/Chromebook-class
devices working.

Legacy packaging (`useLegacyPackaging`/`extractNativeLibs=true`)
evaluated and **retained as-is (not enabled)**: deflate-9 estimate of the
arm64 libs is 3,374,587 B vs 7,658,080 B stored (~4.28 MB smaller arm64
download; universal ~18.2 MB smaller). But it is not proven safe here:
libs would extract to internal storage at install (slower install, more
installed disk — APK retained + extracted copy), direct-from-APK mmap
loading is lost, and plugin/native loading behaviour on phone/tablet/TV/
Fire TV cannot be proven in this VM (no device). Per instructions,
unproven = retain + document. Owner decision if he wants the download
size trade-off tested separately.

## 4. Fresh/new-account delay report (owner, 2026-12-19 20:46 IST)

Symptoms: old account hard to see problems; new account/fresh state —
providers load slow, ZAYNPLAY PREMIUM repo photo black before the name,
provider tap/switch long instead of instant, Home slow, Details slow,
Download option slow, server search slow, delay everywhere.

### What was compared (evidence, no guessing)
Full file-level diffs main v2.8.7 → ultimate → final → Phase 1 →
Phase 2-fix. Every changed file on the fresh path was read:
resConfigs(en,bn), striped DNS locks (base + poster), lazy plugin SHA,
avatar sampled decode, EngineStore write guards, extractor tried-set,
TTFB skip, Cloudflare failed-solve buffered fallback, warm HTTP client
reuse + insecure rebuild, host collect narrowing (reverted in fix),
stageVisible, HLS/updater resume, OTP atomicity. **None of these adds
work to a fresh account**; several remove work. No code path was found
where Phase 1/2 makes a fresh account slower than main v2.8.7 fresh.
The old-vs-new difference is therefore mostly cold state itself, which
main also has: no .cs3 on disk, no feed/poster/icon/DNS/HTTP caches, no
CF cookies, every provider feed/details/search is a first network fetch.
That part is unavoidable first-download cost, measured live below.

### Live measurements (VM network, actual)
- `repo.json` 324 B, 200, 0.23–0.51 s. `plugins.json` 12,612 B, 200,
  0.41–1.34 s. Repo photo `icons/samim.jpg` 4,668 B JPEG, 200,
  0.42–0.60 s — **the photo URL is alive and fast; black is app-side
  queueing/placeholder, not a dead link.**
- 16 provider .cs3 total ≈4.95 MB (StreamPlay alone 2,455,833 B);
  downloading all 16 at parallelism 4 took 4.63 s from the VM. On the
  phone this is first-install cost that cannot be zero.
- Provider manifest icon PNGs are 29–406 KB each (~2 MB total), but
  known providers paint bundled local icons first, so these are not on
  the critical path.

### Proven fresh-path bottlenecks fixed in this build
1. **Repo photo black (commit `62d20c49a264`).** The repo card loaded its
   54dp photo through `PosterImage` with default settings: the shared
   12-permit poster fetch lane, 512px decode target, dark placeholder.
   On a fresh account the first Home rail fills that lane, so the tiny
   4.7 KB photo queued behind posters showing the near-black
   placeholder. Fix: `priority=true` (16-permit icon lane, same as
   provider icons) + `targetMaxPx=192`. Same UI, same artwork.
2. **Unbounded provider download+dex jobs (commit `9db4b53f49d8`).**
   Boot plugin load is capped `Semaphore(4)` because, in the code's own
   words, unbounded load saturated cold start. But the fresh-account
   paths were uncapped: `restoreProviderPlugins` (sync restore) and
   All-Providers-ON (sequential `providerSetOn` calls, each launching a
   background job) could start up to 16 .cs3 download + dex-load jobs at
   once, competing with the first feed/details/posters/server search
   for CPU/network/IO — delay everywhere while they run. Fix: one
   `providerLoadGate = Semaphore(4)` around the actual load in
   `startProviderLoadJob` (queue wait does not consume the job's 100 s
   budget; superseding OFF/delete still cancels the wait), and restore
   now launches the **selected provider first** (same order rule as
   boot), so the first Home feed is never queued last.

### Per-symptom status
- Providers load slow (fresh): first .cs3 downloads are unavoidable
  (~4.95 MB total); now bounded to 4 concurrent like boot, selected
  first. Not claimed instant on phone — needs his test.
- Repo photo black: proven queue/placeholder cause, fixed above.
  Photo URL live-verified.
- Provider tap/switch long: with warm cache it paints from feed cache
  (unchanged); fresh it must fetch that provider's feed first time,
  now without 16 load jobs starving it. Neighbour pre-load, feed
  single-flight and cancellation were audited — already bounded,
  unchanged.
- Home / Details / Download option / server search slow: no Phase 1/2
  regression found in deadlines/concurrency (feed/details/search caps,
  mirror collect, enrichment gates unchanged from main); fresh = first
  network fetch + enrichment with empty caches, aggravated by the
  unbounded load jobs fixed above. Download option = same link-resolve
  path as Play.
- Old account: warm caches/plugins already on disk — explains why
  problems are hard to see there. No account-specific code path found
  that penalises a new account beyond cold state + the two fixes.

### Unproven / missing evidence
Whether the remaining fresh delay on his phone is now acceptable cannot
be proven in this VM (no device/emulator). If delay persists after this
build, the evidence needed is the in-app log from a fresh-account run
(boot `[boot] plugins ready ms=`, `homeFeed … ms=`, provider load and
manifest cache hit/miss lines already exist) plus which step still
waits and for how long. No speculative optimisation was added beyond
the two proven fixes. Host recomposition was NOT re-narrowed.

## 5. Validation

- Regression gate (`phase-6-migration-checks.js`,
  `PHASE6_TREE=staging-phase3`, `PHASE6_PRISTINE=pristine-v26`):
  **97 PASS / 2 FAIL** — the same two intentional TEST pins
  (`player-ZaynPlayer-baseline-hash`, `version-name-2.8.7` mega-check).
  No new failure. Vendor checks PASS.
- CI run `50504142457` on `engineering/phase-3-apk-optimization`
  head `9db4b53f49d8`: **success**, artifact `17316228835`, 5 APKs.
  (Earlier asset-only CI `50503272945` also success; superseded.)
- Badging (all 5): `app.netlify.zaynplay`, versionCode 2807,
  versionName `2.8.7-phase3-test`, minSdk 26, targetSdk 34,
  label Zayn Play, launchable MainActivity. Native code: universal
  arm64-v8a+armeabi-v7a+x86+x86_64; splits single-ABI each.
- Permissions identical to Phase 2-fix; **no POST_NOTIFICATIONS**.
- Signing cert DER-scan (899-byte cert in v2 block, per AGENTS.md;
  buggy cert_check.py not used), all 5 APKs:
  `2671b2dde354cb29cdbba3199596614ceed26e8c7b8c993548ca4fa2c0c75b44`
  — same key as v2.8.7, update-installs over it and back.
- Sizes: universal **52,246,220 B** (Phase 2-fix 52,327,790 B,
  −81,570 B; v2.8.7 baseline 53,327,494 B, −1,081,274 B),
  SHA-256 `951fb2cfb77678ba913d6c696a90bdbb4dc4f2e8c6af52dc19ebe1748e5cbc2e`.
  arm64-v8a **27,813,406 B** (Phase 2-fix 27,894,976 B, −81,570 B),
  SHA-256 `2e516023b30f257ebe5e7cc35158828c57935cdb0155531bee388480e8d61e42`.
  armeabi-v7a 26,564,078 B, x86 28,916,482 B, x86_64 29,175,702 B.
- Device/phone/TV benchmarks: **BLOCKED** in this VM. Nothing claimed
  fixed on-phone. No invented benchmark numbers.

## Risks / skipped
- WebP logo decode on very old WebView/launcher surfaces: in-app
  Compose/ImageView only (splash, Home); lossless WebP supported since
  API 18, minSdk 26. Launcher icon untouched.
- Provider load gate: All-Providers-ON total wall time may grow on a
  fast network (4 at a time instead of 16) in exchange for foreground
  responsiveness; single manual toggle is unaffected unless 4 loads are
  already running. Queue wait is cancellable and outside the 100 s
  load budget.
- Legacy native packaging, ABI/lib removal, R8, host re-narrowing,
  launcher WebP, photo/provider-icon re-encode: skipped, reasons above.

## Phone test instructions
Install universal (or arm64) APK over current build; Settings/About
shows `2.8.7-phase3-test`. Check: splash logo + Home logo (phone/TV)
identical to before; launcher icon unchanged. Fresh/new account: add
ZAYNPLAY PREMIUM repo — photo should appear promptly, not stay black;
turn providers ON (incl. All ON) and immediately use Home/provider
switch/Details/Download/server search — foreground should stay
responsive while providers load 4 at a time, selected provider first.
Old account: confirm nothing regressed (login/OTP, providers ON/OFF,
playback, downloads, settings toggles repaint instantly).
Rollback: reinstall v2.8.7 release APK. STOP — no merge/release until
owner tests and explicitly approves.
