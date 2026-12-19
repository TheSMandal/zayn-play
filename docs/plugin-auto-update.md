# Plugin auto-update + CNC title lane (TEST)

Branch: `engineering/phase-3-apk-optimization` (TEST only, main
`d5fd7624` / v2.8.7 untouched, no merge, no release).
Version: `2.8.7-phase3-plugin-auto-test`, versionCode 2807,
same signing cert and permissions as v2.8.7.

## Owner reports

1. CNC Verse inner providers (Netflix / Prime Video / Disney /
   Hotstar / Marvel / Star Wars / Pixar): posters paint on Home
   but the names under the posters do not arrive / stay
   skeleton; tapping through, Details eventually arrives.
2. Plugins including sub-providers must auto-update silently
   on app open / at a suitable time; manual Update remains;
   inner ON/OFF/order/selected preserved, no resurrection.

## CNC title lane — proven causes and fixes

Audit findings, all in the shared `TitleEnricher` queue and
its Home/Browse callers:

1. **Viewport cards could not be promoted.** Rail visibility
   re-enqueued cards, and enqueue's alreadyKnown filter
   (pending / in-flight / resting / cooling) dropped them, so
   scroll / loadMore / BYW cards past the first screenful
   never took the visible lane. Fix: real `promoteVisible()`
   — bounded 48, front of queue + priority + rest/cooldown
   cleared, regardless of already-known state; a card the
   other queue is probing is marked, never duplicated.
2. **Drain batch barrier.** Fixed batches of 4 awaited all
   members; one parked non-visible card blocked visible
   priority cards behind it for a whole feed refresh. Fix:
   eligible-per-permit drain — each free slot picks the next
   eligible card (visible first); ineligible cards stay
   queued holding no slot.
3. **Priority flood.** `priorityCount` marked hero + first 6
   of EVERY rail (100+ cards, duplicates counted) and marks
   leaked across provider switches. Fix: explicit priority
   keys = hero + first rail (Home) / bounded first screenful
   of 12 (Browse, which previously stole the lane with 24);
   provider switch clears stale marks.
4. **Probe budget too small.** 25 s priority / 12 s background
   vs the 35 s load cap / 40 s Details cap; two sequential
   details calls shared one budget; after 3 rounds a visible
   card rested 5 min with no re-trigger while sitting. Fix:
   priority attempt 85 s, background 45 s, each details call
   its own 40 s budget in both VMs; visible cards wake ~1 min
   apart (bounded 10) after rounds exhaust; priority retry
   backoff 5 s / 15 s.
5. **Feed start cancelled visible probes**, including
   background refresh and provider switch. Fix:
   `beginForegroundFeed` cancels only non-priority probes;
   background stale-refresh holds no foreground token at all
   (Home + Browse); the foreground caller holds the token
   even when joining a background-started fetch.
6. **Home/Browse duplicate probes.** Fix: shared in-flight
   probe marks + cooldown stamped at attempt START, so the
   other queue skips the same card; foreground cancel clears
   the cooldown for the re-queued card.
7. **Profile clear left cooldown; Library blank identity.**
   `clearPending()` now clears shared cooldown/rest state.
   Library rows carry engine-stamped repoId/apiName (only
   when unambiguous — one candidate or exactly one ON), so
   blank Library titles enrich against the right repo/api.

No fake/slug/OCR/Untitled titles; concurrency caps (4 total,
2-wide visible lane during feeds) and Details/Play priority
(park + cancel-in-flight) preserved; heals persist as before.

## Plugin auto-update — what was missing, what was built

Audit: no auto trigger existed. `plugAutoUpd` defaulted true
and the sweep honoured it, but the sole caller was the manual
button.

- **Scheduler** (`scheduleAutoPluginUpdate`): app open (boot
  ready), every resume (nudge), plugAutoUpd switched ON
  (forced eligibility), and a periodic loop for long-open
  apps. First check delayed 25 s and waits out playback /
  details-play / foreground feed (bounded 5 min). Persisted
  state (`zayn/pluginAutoUpdate`, not a synced setting):
  last attempt/success, next retry, failed hashes. Throttle
  6 h; retryable failure (offline precheck, dead repo,
  deferred) retries ~30 min. Silent: no toast.
- **Sweep hardening**: hidden repos skipped; only ON +
  admin-visible providers; signed-in and not banned (both
  paths); account/profile generation + repo + still-ON
  rechecked before every download and inside the load gate;
  selected plugin first, then user ON order; one permit of
  the shared 3-wide bulk-load gate; yields to playback /
  details-play, selected also waits out a foreground feed
  (bounded, then defers); wifiOnly defers .cs3 downloads
  (manifest check still runs); manual tap JOINS an in-flight
  sweep instead of erroring busy, and reports dead/failed/
  deferred honestly in the toast.
- **Update decision**: hash equality = up to date regardless
  of version; same-version new bytes update; missing stored
  record or .cs3 for an ON plugin is repaired by download;
  OFF plugins are never downloaded or turned ON; manifest
  force-refresh now bypasses the HTTP cache as well as the
  15-min repo cache.
- **Rollback**: old .cs3 copied to `.prev` before download;
  restored + reloaded when the new file fails to load or
  registers zero APIs where APIs are expected (also on sweep
  cancellation). Load-class failures stamp the failed hash —
  auto never loops on it, manual may retry.
- **Sub-providers**: parent update re-registers inners
  (CNC 7, Vega 2, …). Same-name inners keep ON/OFF/order/
  selected/health untouched. New inners get an explicit OFF
  row (visible in Providers, never auto-ON, newer than any
  plugin-name ON row so ON-expansion cannot flip them).
  Removed inners (after a successful >= 1-API load) are
  purged from rows/order/selected and tombstoned so sync
  cannot resurrect them. Normalised-equivalent renames
  migrate row/order/selected/health; true renames are
  removed + new, honestly. Remembered names and the provider
  snapshot refresh after updates; Home tabs / Providers rows
  refresh silently; no feed reload when the selected
  provider is unchanged.

## Checks

- Regression gate (correct pristine invocation,
  `PHASE6_TREE=<tree> PHASE6_PRISTINE=pristine-v26`):
  97 PASS / 2 FAIL — the two intentional TEST pins
  (`player-ZaynPlayer-baseline-hash`, `version-name-2.8.7`).
- `scripts/home-title-checks.js`: 45 PASS / 0 FAIL.
- `scripts/repo-shortcode-checks.js`: 37 PASS / 0 FAIL.
- `scripts/instant-loading-checks.js`: 16 PASS / 0 FAIL.
- `scripts/plugin-auto-update-checks.js`: 56 PASS / 0 FAIL
  (static assertions + behavioural models of eligibility,
  update decision, sub-provider reconcile, queue picking).

## CI / APK

- Code tip `44ae13ecbb05dbbd975a5d235bcb718534885a3e`
  (14 small Contents-API commits on
  `engineering/phase-3-apk-optimization`).
- CI run `50520596989`: success. Artifact `17322389377`,
  five APKs.
- Badging (all 5): `app.netlify.zaynplay`, versionCode 2807,
  versionName `2.8.7-phase3-plugin-auto-test`, minSdk 26,
  targetSdk 34, label Zayn Play, launchable MainActivity.
  Native code: universal arm64-v8a+armeabi-v7a+x86+x86_64;
  splits single-ABI each.
- Permissions identical to the previous TEST build; no
  POST_NOTIFICATIONS.
- Signing cert DER fingerprint (all 5):
  `2671b2dde354cb29cdbba3199596614ceed26e8c7b8c993548ca4fa2c0c75b44`
  — same key as v2.8.7.
- Sizes / SHA-256: universal 52,279,000 B
  `e72a9242501acacb0f862fe3cc1a072fc92e99c35ea56e5604e40d228d9bb688`;
  arm64-v8a 27,846,186 B
  `125420c9a2c7fc04f2131f6004f425d55859a4ef25a976e203953ae2b6becd00`;
  armeabi-v7a 26,596,858 B
  `30abe53bc543e43e98978bd68bcc22317b80d6b36e0a267327965d548db65639`;
  x86 28,949,262 B
  `c652a1e19fdcdf212b4d46e5886e2858418dd0393c682fbd120840b397a88b00`;
  x86_64 29,208,482 B
  `1fa8d595e054bdb4b1a7e0918b4ead57f9c59723456226c0826f40f0da6e6658`.
- Main `d5fd7624` verified untouched after push + CI.

## Owner checklist (phone proof still required)

Fresh install or data-clear + NEW account, then old account.
CNC all 7 inners: Home names under posters arrive, scroll
rails (cards 7+), switch providers, sit on a rail.
Auto update: old plugin version updates silently after app
open; same version does nothing; offline then online;
wifiOnly on mobile data defers, Wi-Fi completes; manual
Update (also during an auto sweep); plugAutoUpd OFF stays
manual-only; sub-provider ON/OFF/order/selected preserved
across a parent update; new inner appears OFF; removed
inner disappears and does not return after relogin/sync.
STOP after testing — no merge without explicit approval.
