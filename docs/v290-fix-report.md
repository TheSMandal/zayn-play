# Zayn Play v2.9.0 (2900) — local fix report

Local implementation only: no push, no build, no APK, no CI.
Nothing below is compile- or phone-proven; the owner's device
test is the final proof.

## 1. Update check (rate-limit dead end)

Proven cause: unauthenticated GitHub REST is 60 requests/hour/IP;
the 5-minute watcher + manual/resume checks burned it, errors were
never cached, status/headers were discarded, and a watcher error
cleared the pending popup.

Fix (detail: `docs/updater-manifest.md`):

- Metadata primary: fixed release asset
  `releases/latest/download/update.json`, strict schema
  validation (package/tag/version/versionCode/changelog, exactly
  five assets with exact names, pinned GitHub URLs, size, SHA-256),
  ABI selection, same output record plus `source`. Download
  verification untouched.
- Fallback only on manifest 404/invalid/network/rate-limit:
  `releases/latest` redirect (no-follow) + `releases.atom` entry
  for that exact tag; versionCode/SHA/changelog parsed, asset URL
  constructed pinned, size from HEAD, missing hash fails closed.
  Then the Worker mirror `/app/update.json` if GitHub routes fail.
  GitHub REST API removed from the updater entirely (verified:
  no `api.github.com` anywhere in app/cloud code).
- Transport: cloned `app.baseClient`, CloudflareKiller stripped,
  cache null, explicit UA/Accept/timeouts, status/headers
  honoured, pinned manual redirects, ETag per URL, 304 reuses
  last-good and recomputes `updateAvailable`.
- Persisted device-local state (`zayn_update_meta`, not settings
  sync): last-good record, `checkedAt`, `highestSeenVc`
  anti-rollback, `retryAt`/`failCount`. Success cache 5 min
  non-manual; manual bypasses success cache but respects
  rate-limit `retryAt` and returns it; exponential backoff for
  network/5xx; `Retry-After` honoured. Errors never up-to-date.
- Watcher: error keeps pending popup/snooze; only a successful
  no-update answer clears; `updNotify` re-read before show/clear.
  Popup timing preserved.
- Account UI: `retryAt` passed through and displayed honestly
  (Bengali/English, numeric HH:mm); missing-hash errors mapped.
- Worker: public `GET /app/update.json`, server-side fetch +
  schema validation, D1 last-good (`update_manifest`, created if
  not exists, replaced only when versionCode >= stored), ETag/
  cache headers, upstream failure serves last-good or 502, no
  auth. Deploys from main only — zero production effect until
  merge + deploy.
- Release tooling: `scripts/generate-update-manifest.js`
  (version/versionCode/changelog file + five APK paths -> exact
  `update.json`); release process in `docs/updater-manifest.md`
  (draft upload of 5 APKs + `update.json`, post-publish verify,
  never replace assets).

## 2. Repository 0 providers / original link / stuck loading

Live evidence (2026-12-19 ~19:42 UTC, VM): raw and jsDelivr
`zaynplay.json` both serve name **ZAYNPLAY PREMIUM** + icon;
`plugins.json` serves 16 providers on both hosts. The repo is
healthy; the failure is app-side.

Proven mechanisms:

- Card name `zayn-play-repo` + ZP tile + 0/0 = placeholder record
  whose manifest was never filled (or filled metadata was
  overwritten/downgraded), no snapshot rows, and
  `repoProviders` never succeeding on the device.
- Stored/displayed/exported URL was the canonical jsDelivr
  transform; the original raw link was overwritten at add time
  (no originalUrl anywhere).
- Placeholder sync poison: the 8 s debounced push exported the
  placeholder before the background fill, no push ran after the
  fill, and import skipped existing repos (no heal).
- Detail spinner: `ensureRepoLoaded` had no timeout/join; the
  engine 120 s `TimeoutCancellationException` propagated through
  dispatch and the ViewModel rethrew it without clearing
  `loadingRepoIds` — "Loading providers" forever. `repoDead` was
  never rendered. Serial repo mutex queueing made the timeout
  reachable.
- Fetch: proxy OFF fetched raw only (possible raw block), no
  alternate-host fallback, CloudflareKiller sat on manifest JSON,
  CachedDns waiters had no timeout.

Fixes:

- Original-link separation: canonical identity (repoId/provOn/
  order) unchanged; original remembered in a side map, shown in
  card/detail/edit, exported in sync; existing installs
  reverse-derive the raw original from the jsDelivr identity.
  `addRepository` canonicalises identity at the one choke point.
- Metadata never downgrades (add/import/manifest sync guards);
  import merges/heals existing repos; boot heal for placeholder
  records; re-add heals; sync push after manifest fill.
- Detail: single-flight join per repo, 75 s bound, loading always
  ends (success/error/timeout/cancel), terminal error + Retry
  rendered, fresh repo name/photo merged on success.
- Fetch: alternate raw<->jsDelivr fallback with cache bypass on
  network/HTTP failure; manifest JSON excludes CloudflareKiller;
  CachedDns waiter timeout 10 s.
- Degraded ON rows in `repoProvidersLocal`: ON providers with no
  snapshot row count and show as ON (name only, nothing invented)
  instead of 0/0.
- Worker: manifest icon carried to admin detail, repo URL
  displayed in original raw form, placeholder detection includes
  missing icon.

## 3. DNS default Automatic

Fresh/no-choice default Cloudflare -> Automatic in EngineStore
defaults, Settings option default/label, and EngineApp fallback
(`dnsMode` 9 until store sync). Explicit stored choices —
explicit Cloudflare included — are preserved; backup export
still omits an unchosen `dns`, so restore/reset cannot turn a
default into a stored choice. README changelog updated.

## 4. Whole-app pattern audit inventory

Scope: identity/link/name/photo transformed or fallback-stuck,
zero counts despite data, endless loading/no honest error,
sync/restore overwriting good state, rate-limit dead ends, stale
cache/proxy identity, profile/account leakage, provider
ON/OFF/order loss, update/repo/plugin paths. Proven fixes only;
no speculative rewrites.

PASS (verified in code/checks this round):

- No `api.github.com` in app/cloud code; updater routes bounded,
  cached, backoff-honest (section 1).
- Repo identity/display/edit/export separation; metadata
  no-downgrade; import heal; detail terminal error (section 2).
- DNS default consistency incl. backup omission of unchosen dns.
- Provider ON/OFF/order: identity keys unchanged by this round
  (canonical repoId preserved); toggle busy-guards still
  synchronous; dead-repo catalog keeps last-good rows
  (repo-shortcode checks).
- Profile/account isolation paths untouched this round
  (accountIsolate, hiddenRepos, tombstones) — no regression
  introduced by the touched code.
- Plugin auto-update, home-title, poster, instant-loading check
  suites green (counts below).

FAIL (known, not fixed this round — needs its own proven change):

- Edit-repo validation and other repository-audit leftovers from
  `docs/repo-shortcode-fix.md` (35 FAIL items there, minus the
  ones fixed since) remain open.
- Account/Home/Browse cancellation paths were not re-audited
  line-by-line this round; only the proven Providers/updater
  stuck-loading chains were fixed.

BLOCKED (cannot prove locally):

- Compile: no build was run (owner order). Kotlin correctness
  rests on static checks + brace balance only.
- Phone behaviour: manifest/atom/worker routes, repo heal,
  original-link display, DNS Automatic on the owner's ISP, and
  popup timing all need his device test (fresh install/data-clear
  + new account + old account paths).
- Worker mirror in production: route exists only after merge +
  deploy from main; until then the app falls through it honestly.
- First release with `update.json`: until a release actually
  carries the asset, the primary route 404s into the atom
  fallback by design.

## 5. Checks run

- `node scripts/updater-manifest-checks.js` — 74 PASS / 0 FAIL
  (routes, validation, atom port, backoff port, watcher, worker
  import fixture, generator fixture incl. CLI, repo/DNS static,
  brace balance).
- `node scripts/v289-checks.js` — 50/0 (DNS-default pin updated
  to the new owner order).
- `node scripts/repo-shortcode-checks.js` — 37/0 (busy-guard
  check scoped; guard itself unchanged).
- `node scripts/instant-loading-checks.js` — 16/0.
- `node scripts/plugin-auto-update-checks.js` — 56/0 (version pin
  updated to 2.9.0).
- `node scripts/home-title-checks.js` — 45/0.
- `node scripts/poster-regression-checks.js` — 23/0 (version pin
  updated to 2.9.0).
- `node --check cloud/worker.js` and generator — syntax OK.

## 6. Files changed

- `app/build.gradle.kts`, `README.md` (2.9.0/2900, What's new
  last 3, English).
- `app/.../engine/ZaynUpdater.kt`, `app/.../MainActivity.kt`,
  `account-ui/.../AccountStrings.kt`, `AccountViewModel.kt`.
- `cloud/worker.js`, `cloud/schema.sql`.
- `app/.../plugins/RepositoryManager.kt`, `engine/ZaynEngine.kt`,
  `engine/ZaynBackup.kt`, `network/DohProviders.kt`,
  `providers-ui/.../ProvidersViewModel.kt`, `ProvidersScreens.kt`.
- `engine/EngineStore.kt`, `engine/EngineApp.kt`,
  `account-ui/.../SettingsScreens.kt` (DNS default).
- New: `scripts/generate-update-manifest.js`,
  `scripts/updater-manifest-checks.js`, `docs/updater-manifest.md`,
  this report. Pin updates in four existing check scripts.

## 7. Whole-app audit F1–F19 + CNC + DNS (2026-12-20, local only)

Local implementation only: no push, no build, no APK, no CI.
No compile proof and no phone proof — both BLOCKED here.
Worker changes have zero production effect until merge/deploy
from main. F3 was not in the audit shorthand given; nothing
was invented for it.

### Proven mechanisms and fixes

- **F1/F2 sync**: pull-before-push was a no-op (dirty flag
  blocked the pull), worker had no ETag/precondition and
  accepted empty/format-less snapshots, settings had no
  timestamp guard. Now: pull first, If-Match/If-None-Match
  with 412/409 conflict retry once, worker ETag + 304 +
  invalid/stale snapshot rejection, per-setting stamps
  (`settingsAt`) with stale-skip on import. Repo original
  link/name/photo, provider ON/OFF/order, DNS Automatic
  default, library/progress, search history (profile
  setting) and profile photo all ride the same guarded
  snapshot; desired-state config stays stamp-guarded.
- **F4/F5**: empty manifest/snapshot no longer overwrites
  last-good; repo providerCount = max(live, snapshot, ON);
  ON counts share one definition (real row, ON, not
  autoOff/hidden, admin-visible).
- **F6**: profile order preserved (LinkedHashMap), bundle
  library/progress merge by updatedAt, corrupt doc
  quarantined, save-before-apply on switch/boot/adopt.
- **F7**: isolate/login/cold-start failures fail closed;
  owner id+email both must agree (one matching half never
  overrides a conflict); export refuses signed-in with no
  or mismatched owner; wipe clears stamps/tombstones and
  evicts shared HTTP cache; feed cache key is owner-scoped.
- **F8/F9**: library/progress identity is host/load-state
  independent with migration; download identity is
  provider+content+season/episode with migration and
  partial-file reuse; imports canonicalise row keys.
- **F10**: blank/null icon/description/mainUrl/lang never
  downgrade stored metadata (repo, snapshot, fold survivor);
  icon stamping is repo-scoped first, name-only only when
  unambiguous.
- **F11**: admin set_provider flips only the targeted repo
  (plus duplicate copies of the same repo URL), scoped/
  unscoped set_all OFF forgets/clears admin config,
  delete_repo forgets its admin config.
- **F12**: Home reorder rolls back on write failure and
  never pushes; Providers push runs only after the write
  lands, failure reverts only that key.
- **F13**: custom-site deletion tombstones (export, merge,
  set-diff with validation + addedAt); re-add wins and
  clears the tombstone; deleted sites do not resurrect.
- **F14**: repo identity migration V3 re-runs idempotently
  and rekeys profile bundles, admin config, tombstones,
  providers snapshot, live hiddenRepos/savedProvider;
  provOn collision = latest decision wins, never OR.
- **F15**: provider-name ↔ @internalName alias learning
  migrates job/state/generation pointers; cancel checks
  aliases; ambiguous exact plugin match refuses; folder
  match is exact path segment.
- **F16**: rank dedupe by exact playable identity (URL,
  type, audio, referer, headers, extractorData, audio
  tracks, DRM shape), not URL alone; same for early-count
  and background-fresh paths.
- **F17**: OTP failed send refunds the hourly slot, Gmail
  transient 5xx retries once with the same code, 429
  carries honest retry-after; snapshot-too-large states
  actual/limit size; truncated cloud body is a failed
  restore, never a partial import.
- **F18**: downloads polling retries with backoff under a
  generation guard; health/autoOff import is timestamp-
  guarded against newer local detail.
- **F19**: credentialed requests/responses never ride the
  shared HTTP cache; wipe/profile switch evict it.
- **CNC titles**: live endpoint/ott/headers verified good
  (probe 5/5 nf/pv/hs). Phone path was broken by design:
  resolver used plain system DNS ignoring the app DNS,
  SmartDns pinned imgcdn.kim to system, cheap titles queued
  behind 4-wide 25 s provider load() fallbacks, negative
  cache 2 min, Browse had no scroll viewport promotion.
  Now: resolver follows app DNS with rebuild + negative
  clear on mode change, fallback chain app→system→Smart,
  logging per leg, negative 20 s, cheap title-only lane
  10-wide with 8 s cap and no load() fallback when
  poster+id+ott are known, Browse List viewport promotion.
- **DNS**: Automatic seeded Cloudflare and stuck a dead
  incumbent behind margin/dwell; manual Cloudflare DoH had
  zero fallback and IPv6 bootstrap hosts; cloud client
  ignored Automatic; poster default was Cloudflare until
  boot push. Now: Automatic seeds system per host, dead
  incumbent demoted immediately on fallback success, slow
  incumbent switches past a proven margin, answer cache
  60 s and cleared on mode change, imgcdn unpinned, manual
  DoH has one bounded system fallback only when the chosen
  resolver cannot answer, Cloudflare bootstrap IPv4-only,
  cloud + posters + CNC all honour Automatic. Manual
  choice is exact while it answers.

### Inventory

- PASS (local checks): F1, F2, F4–F19, CNC, DNS as above.
- FAIL: none in local checks.
- BLOCKED: compile (no build allowed), on-phone proof for
  every item, worker production behaviour until deploy,
  F3 (not specified in the audit shorthand), Cronet/player
  and WebView DNS (outside OkHttp control), already-signed
  stream URLs.

### Checks run (2026-12-20)

- `scripts/v290-audit-checks.js` — 73 PASS / 0 FAIL (new).
- home-title 45/0, instant-loading 16/0,
  plugin-auto-update 56/0, poster-regression 23/0,
  repo-shortcode 37/0, updater-manifest 74/0 (metadata pin
  updated to the blank-aware guard), v289 50/0.
- `node --check cloud/worker.js` — OK.
- `python3 scripts/cnc-title-live-probe.py` — PASS
  (nf/pv/hs titles 5/5 each, live).

### Phone test paths still owed

Data-clear + new account and old account login/restore;
two-device sync conflict; repo empty-manifest; profile
switch/order; account switch isolation; library/download
identity after host/title change; admin repo-scoped
toggle; reorder with forced write failure; custom-site
deletion sync; plugin load cancel; OTP mail failure and
rate limit; downloads poll; HTTP cache account switch;
CNC Home all inners visible + scroll; DNS Automatic on
the owner network vs manual Cloudflare.
