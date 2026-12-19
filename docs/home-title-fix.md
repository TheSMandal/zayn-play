# Home title + MovieLinkBD + theme TEST — 2026-12-19

Branch `engineering/phase-3-apk-optimization` only. Main
`d5fd7624151116c80ce29ed7519eb42398c86420` (v2.8.7) untouched.
No merge, no release. versionName `2.8.7-phase3-title-fix-test`,
versionCode 2807, same signing cert
`2671b2dde354cb29cdbba3199596614ceed26e8c7b8c993548ca4fa2c0c75b44`.

## Proven causes

### Disney/Home blank titles
- CNC Verse Disney plugin (live v117, hash verified) hard-codes
  feed `name = ""`; poster is derived from the opaque id. The
  real title is not in the feed item at all — only per-card
  `load()`/details or the healed-title store can supply it.
  No fake/slug/OCR title is used.
- App side, title enrichment parked for the WHOLE feed fetch
  (foreground-feed token, no cap; worst case minutes with many
  sections), so posters painted while every title stayed
  skeleton — exactly the owner screenshot. Partial-section
  enqueues leapfrogged earlier visible cards, the 24-item drain
  chunk blocked newer visible cards, parked attempts held
  permits, the 96-blank scan cap starved tails, partial heals
  rested 5 min with the other field still blank, and
  "Refreshing…" could stick after partial paint/provider switch.

### MovieLinkBD
- Plugin v29 (hash verified) stores the `load()` context and
  shows its human-verify AlertDialog from it. Zayn Play gave it
  applicationContext (only MLSBDProvider was allowlisted), so
  the dialog threw BadToken, was caught, and never appeared —
  CloudStream passes the Activity, so it loads there.
- 30 s section / 35 s load caps also cut the plugin's 180 s
  verify window (CloudStream budget 120 s); 18 sections fanned
  out at once queued on the plugin verify mutex; neighbour
  preload could trigger verify in background; switching away
  cancelled the in-flight feed. That is the 5–6 clicks /
  20–25 min sequence. Eventual load was a non-dialog path
  (mirror rotation / token re-GET / cached partials), not a
  successful verify.

## Fixes (small, scoped)
- Visible-title lane: actually-visible rail cards (viewport
  indices, phone/tablet/TV) and the visible tier heal during
  feed refresh through a bounded 2-wide lane; non-visible
  probes still park; Details/play still park everything.
- Enqueue order authoritative (no leapfrog), 96 cap removed,
  blank-title before poster-only, continuous drain (chunk =
  concurrency), park before permit, canonical apiName|url
  dedupe, partial heal retries the still-blank field, priority
  attempt 25 s, retry jobs cancelled on clear/profile switch.
- "Refreshing…" clears on usable partial paint, provider
  switch, and cancellation.
- Browse: background missing-section retry no longer parks
  titles; first 24 candidates priority; Library/History
  poster-blank rows enrich; Details retry clears attempts.
- MovieLinkBDProvider added to the Activity-context allowlist
  (MLSBD precedent). Own-solver providers only (MovieLinkBD,
  MLSBD) get CloudStream-like 120 s budgets in
  APIRepository/dispatch/Details UI; all other providers keep
  30/35/40/45 s caps. One section first alone (base+verify
  once), then fan-out. Own-solver excluded from neighbour
  preload; switch-away no longer cancels its in-flight feed;
  explicit tap clears preload negative entry.
- Theme: Settings toggle is Dark/Light only (no System touch
  choice). No manual choice (fresh/data-clear/new account, or
  previously saved "system") follows the phone automatically.
  Manual Dark/Light persists and syncs as before.

## Checks
- home-title checks 32 PASS / 0 FAIL (new, scripts/)
- repo-shortcode checks 37 PASS / 0 FAIL
- instant-loading checks 16 PASS / 0 FAIL
- regression gate 97 PASS / 2 FAIL — the two intentional TEST
  pins (version-name-2.8.7, player-ZaynPlayer-baseline-hash)
- CI 50517876765 success (first dispatch 50517489062 failed
  compile: suspension point in critical section, fixed),
  artifact 17321184635, branch tip 12a874a18307.
- Universal 52,262,620 B SHA-256
  62151f59c15216ba093cdf5d6fea8514f7c815833a50173f83a2584ad20e9911
- arm64-v8a 27,829,806 B SHA-256
  0c40b8873a86b26e5038284ebe34bd87c43c0b52aea1aeebad17ef0f35b310d9
- armeabi-v7a 26,580,478 B / x86 28,932,882 B /
  x86_64 29,192,102 B; all five package
  app.netlify.zaynplay, 2807, minSdk 26, targetSdk 34,
  same cert, permissions unchanged.
- Phone proof PENDING for every item below. BLOCKED in VM:
  on-device title timing, verify-dialog tap, theme flip.

## Owner phone checklist
1. Disney: the screenshot sections (Disney Channel Original
   Movies/Series, Additional Animated Movies, Mickey Mouse
   Through The Years, Princesses & Fairy Tales) — poster +
   name together, no long skeleton; scroll down/up; revisit.
2. Many providers, phone + tablet: first screen names fast,
   scroll promotes newly visible names.
3. Search / Library / Details titles heal; Details/Download/
   Play unchanged; repo shortcode add unchanged; Providers
   Back in Dark and Light themes.
4. MovieLinkBD first tap after data-clear/new account: verify
   dialog on first entry, tap Verify, feed paints without
   Back/re-entry. Back/re-enter mid-verify: no stacked dialog,
   no restart. Switch away and back: progress kept. Sitting on
   a neighbouring provider: no dialog pops over it.
5. Theme: fresh/data-clear follows phone Dark/Light; flip
   phone theme with app open and in background; splash/login/
   Home/Settings/player; manual Dark/Light stays after restart
   and syncs; saved System becomes automatic; tablet/TV.
