# Instant-loading fix — TEST report (2.8.7-phase3-fix-test)

Branch: `engineering/phase-3-apk-optimization` (TEST only).
Production main `d5fd7624` / v2.8.7 untouched. No merge, no
release. Merge only after owner phone-tests everything and
explicitly orders merge. Nothing here claims on-phone proof:
the VM has no Android emulator; device items are BLOCKED
until Samim's phone proves them.

## Owner symptoms addressed

Download tap not instant; Download options late; content tap
-> Details late; provider switch late; delay everywhere on
fresh/new account; most providers' content/photos not loading
or stuck; provider click, Details, video play/server loading
delay. Full surface + network audit ordered 21:10-21:13 IST.

## Proven causes (code evidence)

1. **Phase 3 provider-load gate queued the tapped provider.**
   `Semaphore(4)` FIFO, whole load job inside the permit —
   including the already-loaded/stored instant path. A tapped
   provider queued behind bulk restore/All-ON downloads;
   queue wait sat outside the 100 s budget and past the UI's
   ~110 s poll cap.
2. **Striped DNS locks serialised unrelated hosts.**
   Ultimate-opt changed per-host DNS single-flight to 64
   striped locks held across the DoH lookup (engine +
   posters). Fresh state = many first-time hosts = collisions
   queueing behind a stranger's lookup, holding poster
   fetch-lane permits.
3. **Download options withheld until full collection.**
   `links(graceMs=3500)`: manifest options waited >=3.5 s
   after first playable link (+quiet, 7.5 s cap); direct/
   mirror waited for 3 s quiet or completion. No streaming.
   Sheet also omitted known Details `data`/`repoId`, so the
   engine repeated provider `load()` before `loadLinks`.
4. **Download start re-resolved everything.**
   `downloadStart` never used the sheet's ranked stash;
   signed/partial results are not in the 60 s cache, so
   confirm paid `load()` + `loadLinks` + grace again.
5. **Episode download had no instant state.** Tap waited for
   engine resolve before any paint/toast.
6. **Phase 2 HLS manifest O(n^2).** Every segment completion
   re-hashed head+tail of every completed segment inside
   `synchronized(lock)` and the segment permit.
7. **Foreground ensure duplicated background download.**
   Ensure mutex negative-cache/success was checked only
   before queueing (N queued callers could each re-run full
   ensure); ensure vs background job could download+load the
   same .cs3 twice sequentially (no already-current recheck
   inside the per-file lock).
8. **Restored DNS/GitHub Proxy never became live.**
   `backupImport` wrote dns/jsdelivrProxy without resyncing
   flags/poster DNS/clients — fresh login/restore showed one
   value, network used another until restart/manual toggle.
9. **GitHub Proxy OFF was partly dead.** Stored repo URL is
   the jsDelivr identity form; fetch conversion only handled
   raw->jsDelivr, so manifest/plugin-list fetched via
   jsDelivr even with proxy OFF (stale-cache delay risk).
10. **DNS UI default mismatch.** Settings spec default
    `system` vs effective fresh default Cloudflare.
11. **Small proven items:** OTP Verify enabled during resend
    (old/new code race); PosterImage effect keys omitted
    targetMaxPx/priority (size change could never reload);
    player opening artwork 1920px without priority lane.

Pre-existing cold-state chain (main too, not a Phase 1-3
regression): fresh account has no .cs3/feed/poster/icon/DNS
caches; plugin ensure runs before feed; section budgets
150 s; enrichment concurrency 2; all-provider search
deadline inside semaphore. Tap-to-paint itself is
synchronous in both trees (hosts keep full
`collectAsState()`; Phase 1 narrowing stays reverted).

## Fixes implemented (small, isolated, proven-safe)

- Provider loads: bulk gate 3 + **reserved foreground
  permit 1** (manual single toggle + selected/first-ON
  provider); **instant already-loaded/stored path runs
  before any permit**. Total concurrency stays 4.
- DNS (engine + posters): **per-host single-flight**
  (`ConcurrentHashMap` + `CompletableFuture`), no lock held
  across lookup; unrelated hosts never serialise; failure
  propagates to waiters of that host only.
- Download sheet: sends known `data` + `repoId`; **options
  stream** — engine snapshots links as they arrive
  (`linksPartial`), sheet paints usable server/quality
  options immediately while collection continues, selection
  preserved, final list authoritative. Closing/confirming
  cancels collection; late replies cannot reopen the sheet.
- Download confirm: starts from the exact fresh sheet stash
  (90 s, same rule as Play) or the streamed snapshot on
  early confirm — no second resolve. Stale/missing/mismatch
  falls back to normal resolve.
- Episode download: instant honest `queued` paint on tap,
  removed on failure, replaced by real row on refresh.
- HLS manifest: per-segment head/tail SHA computed once
  (outside lock), cached in the task; manifest format and
  identity safety unchanged.
- Ensure: success/negative-cache rechecked **inside** the
  per-provider mutex. Plugin download: already-current
  (hash-equal + loaded) recheck inside per-file lock.
- Network: `resyncNetworkFlags()` after backup/cloud
  restore (flags + poster DNS + secure/insecure clients);
  GitHub Proxy OFF converts stored jsDelivr repo URL back
  to raw for fetch; DNS UI default = Cloudflare.
- OTP Verify disabled while sending; PosterImage effect
  keys include targetMaxPx/priority; opening artwork uses
  priority lane.
- Regression checks: `scripts/instant-loading-checks.js`
  (13 checks) + full gate after each group.

Not changed (owner rules / unproven / risky): UI/branding/
watermark/player layout, splash timing, email OTP manual
flow (no SMS/auto-read), search scoping, provider ON/OFF
persistence, background-download bounds (neighbour preload
+ CNC warm-up only), Details-before-server-warming, ring
1->100 owner behaviour, v2.3.6 buffering changes (not
re-added), host recomposition (never re-narrowed),
CloudflareKiller global-scope refactor, R8, legacy native
packaging, poster/download parking during playback.

## Complete inventory counts (code audit)

| Area | PASS | FAIL | BLOCKED | Rows |
|---|---:|---:|---:|---:|
| Splash/boot, login/OTP, profiles/PIN, library, Settings all menus, Providers settings, update/backup/about, downloads page, navbar/back/toast/dialogs, ban/update popup | 48 | 48 | 15 | 111 |
| Home, Search/Browse/List/Library, Details, Player, Downloads, Providers/repo | 103 | 117 | 6 | 226 |
| Network (DNS/proxy/clients/dispatcher/cache/cookies/CF/Ddos/WebView/TLS/Wi-Fi/buffering path) | 14 | 18 | 4 | 36 |
| Providers live endpoints | 16/16 manifest+.cs3+icon HEAD 200 | 0 | device load/switch/content/photo/Details/play/download per provider | 16 plugins |

FAIL rows are mostly pre-existing non-optimistic paint /
full-reload / exhaustive-scan / animation items catalogued
in the audit; the proven delay-family items above are fixed
in this build. Remaining FAILs need UI-preview approval,
device evidence, or carry regression risk disproportionate
to a no-break TEST round — they are listed for owner
decision, not silently changed. Examples: Browse/module
fade, back-cooldown swallow, dead Add Site / Backup /
Restore destinations, library/download optimistic paint,
all-provider search deadline-in-semaphore, exhaustive
filter/list scans, CloudflareKiller global depth, insecure
TLS breadth, Wi-Fi-only mid-download handover.

### Providers (live HEAD, VM network, 2026-12-19 21:11 IST)

repo.json 200 (324 B), plugins.json 200 (12,612 B, 16
entries in owner order, all status 1), repo photo 200
(4,668 B). All 16 .cs3 HEAD 200, size == manifest fileSize,
total 4,953,843 B (StreamPlay 2,455,833 B alone); all 16
icons HEAD 200. No dead host. Bundled local icon missing
for SonyLIV, StreamPlay, BanglaPlex, MoviesDrive,
MultiMovies (network icon first paint). CNC Verse .cs3 URL
contains a literal space (`%20` form 200).
Expanded rows: 16 plugins; CNC inner 7 (Netflix, Prime
Video, Hotstar, Disney, Marvel, Star Wars, Pixar) + Vega
inner 2 (VegaMovies, Rogmovies) replace their parents =
23 named rows. The often-quoted 24 could not be identified
from manifest/code (possible extra StreamPlay API, only
device dex execution proves it) — marked BLOCKED, not
invented. Per-provider load/switch/content/posters/
Details/play/download: BLOCKED (device/plugin-internal)
for every provider; phone checklist below covers each.

### Network inventory (summary)

DNS choices None/Google/Cloudflare/AdGuard/DNS.WATCH/
Quad9/DNS.SB/Canadian Shield map consistently; fresh
default Cloudflare; saved choice persists. Login/OTP +
sync/admin: cloud client, selected DoH, manual OTP only.
Repo/plugin/feed/search/Details/extractors: base client,
selected DNS, dispatcher 64/5-per-host. Posters/icons:
own client + selected DNS, lanes 12/16, decode 4/2.
Player: Cronet default (system resolver, HTTP/2/QUIC,
disk cache 0) + OkHttp fallback (selected/parity DNS);
buffer LoadControl unchanged; stall recovery unchanged.
Downloads/updater: derived clients, cache disabled,
resume validators kept. Known limits kept honest:
Cronet/WebView use system resolver; selected DoH has no
fallback; non-Cloudflare DoH bootstrap IPv4-only;
CloudflareKiller global solve lock/depth; shared
secure/insecure HTTP cache; Wi-Fi-only checked at
start/resume, not mid-download handover.

## Verification

- Gate (correct pristine invocation): 97 PASS / 2 FAIL —
  intentional TEST pins only (`player-ZaynPlayer-baseline-hash`,
  `version-name-2.8.7`).
- Instant-loading checks: 16 PASS / 0 FAIL.
- CI run `50509660088` success at branch tip `002aaa673325`
  (artifact `17318955894`, five APKs; supersedes `50508721183`
  after the profile-reset root fix). Earlier CI failures this
  round were compile-only and fixed: `50506490571` (nullable
  `old.optString`), `50507353888` (bare returns in extracted
  Boolean function); intermediate success `50507214496` superseded.
- Universal 52,262,612 B SHA-256
  `9578c88e07a13168086e0ed3e69790db5cfe3767014d23e73dedfef9cf6d4653`;
  arm64-v8a 27,829,798 B
  `5a6ad7f0da379c0fc5e70bafb718ebdbf183ac2beb30038d1d1ebcf8bc209dbe`;
  armeabi-v7a 26,580,470 B `6537b5ee…10299`; x86 28,932,874 B
  `41e309e1…214a2`; x86_64 29,192,094 B `4529fb44…70e`.
- Badging `app.netlify.zaynplay` / `2.8.7-phase3-fix-test` / 2807 /
  minSdk 26 / targetSdk 34; permissions unchanged, no
  POST_NOTIFICATIONS. Cert DER fingerprint all five:
  `2671b2dde354cb29cdbba3199596614ceed26e8c7b8c993548ca4fa2c0c75b44`.
- Main `d5fd7624` verified untouched; no merge/release.

## Phone checklist (owner)

Fresh install or data-clear + NEW account, then old account:
login/signup OTP send/verify/resend; repo add (shortcode),
repo photo; each provider ON + tile switch (all 16 +
CNC/Vega inners); Home content + posters; Home search
(selected only) + Search tab (all); content tap -> Details
instant photo/title; Play + server loading + first frame;
server/quality list; Download options appear + Start
instant; episode download queued paint; Downloads
pause/resume; Settings every menu/toggle incl. DNS each
choice + GitHub Proxy on/off; Profiles/PIN; Library;
Update check; Backup/Restore; ban/update popup if
available. Report per provider which still delays/fails,
with screenshot/log where possible.

STOP for owner test. Merge only on explicit owner order.
