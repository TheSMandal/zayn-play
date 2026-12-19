# Zayn Play — Repo shortcode + instant Home/Details/preload TEST report

Date: 2026-12-19 (IST). TEST branch `engineering/phase-3-apk-optimization` only.
Main `d5fd7624151116c80ce29ed7519eb42398c86420` (v2.8.7) untouched, no merge,
no release. Samim phone test + explicit merge order required. Nothing below is
claimed phone-fixed.

Version: `2.8.7-phase3-repo-fix-test`, versionCode 2807, same signing cert
(DER SHA-256 `2671b2dde354cb29cdbba3199596614ceed26e8c7b8c993548ca4fa2c0c75b44`).

## 1. Repo shortcode "could not be find" — proven cause

1. The repo Add/Edit text field had no `keyboardOptions`: default sentence
   capitalisation + autocorrect could turn typed `zaynplay` into `Zaynplay`.
2. Nothing downstream normalised shortcode case; the exact typed case was
   requested from cutt.ly.
3. Live check 2026-12-19 from VM: `https://cutt.ly/zaynplay` → 301 to
   `https://raw.githubusercontent.com/TheSMandal/zayn-play-repo/main/zaynplay.json`;
   `Zaynplay`, `zaynPlay`, `ZaynPlay`, `ZAYNPLAY` → 404, no Location.
   Cutt.ly aliases are case-sensitive.
4. Old code retried the identical wrong-case URL, mapped it to
   `repo_not_found`, and the UI discarded the code and showed one generic
   toast for every failure. No pending card existed before resolution, so
   nothing appeared instantly and nothing was stored/synced.
5. Exact phone-typed text was not directly observed; the code + live
   mechanism is proven and the fix covers keyboard, manual and paste
   capitalisation. VM egress is a US proxy; phone path still needs proof.

Live evidence (VM, 2026-12-19): exact shortcode 301 in ~0.55–1.20 s across
curl/NiceHttp/Android Chrome/OkHttp/desktop-Chrome UAs; case variants 404 in
~0.50–1.56 s; raw `zaynplay.json`/`repo.json` 200, 324 B, name
**ZAYNPLAY PREMIUM**, icon `icons/samim.jpg` 200, 4,668 B JPEG;
`plugins.json` 200, 12,612 B, 16 providers. Repo/shortcode are alive.

### Fixes

- Add/Edit repo fields: `KeyboardCapitalization.None`, autocorrect off,
  URI keyboard. Provider search unchanged.
- Exact shortcode first (legitimate mixed-case aliases win); only after
  definitive 404/410/invalid-home redirect try first-letter-lowercase,
  then all-lowercase. Worst-case budget 6+5+4+5+4+5 = 29 s inside the
  engine 35 s cap.
- Status-aware leg: transport failure / 403 / 429 / 5xx / no-Location is
  `shortcode_unreachable`, never "not found". One plain fallback attempt
  (system DNS, no CloudflareKiller/interceptors, no cache, TLS intact)
  for the public redirector only; final manifest uses normal client/DNS/
  GitHub Proxy rules. `Accept` header sent, response closed, no identical
  retry of a deterministic 404.
- Pasted `cutt.ly/<code>` / `py.md/<code>` resolve to manifest identity;
  whitespace inside a shortcode and leading BOM/zero-width stripped;
  relative `Location` resolved; known public HTTP hosts upgraded to
  HTTPS, other HTTP manifests rejected accurately (`repo_url_not_https`)
  instead of stored dead.
- Instant honest pending card on Add tap (spinner + "Adding repository…"
  + exact entered input, no fake name/photo/count), busy set synchronously
  (repeated taps safe), failure keeps typed input for immediate retry,
  success paints real card then name/photo/providers fill behind it.
- Accurate Bengali/English errors: not found, shortcode unreachable,
  providers locked, GitHub web link, malformed raw link, non-HTTPS.
- Worker mirror: exact-first case rescue, whitespace shortcode,
  redirector links, known-host HTTP upgrade, bare/encoded `cs.repo`.
  Worker deploys from main only — zero production effect until merge.
- Repository-section audit fixes: placeholder name never the branch
  (`main` bug), stale catalog apply rejected (add/delete invalidate older
  catalogs), dead repo keeps last-good provider rows, synchronous
  toggle/delete/update busy guards, timeout error recognised for every
  shortcode-shaped form.

### Repository audit counts

62 inventory items: **25 PASS / 35 FAIL / 2 BLOCKED** (code-proven only,
before this round's extra fixes). Fixed this round from that list: timeout
arithmetic, placeholder name, catalog stale-apply, dead-repo row drop,
synchronous busy guards, worker mirror forms. Remaining FAILs are
pre-existing deeper items (edit-repo validation, All ON/OFF profile-switch
cancellation, admin desired-state overlay mismatches, full-delete cleanup,
identity fragility outside add path, etc.) — not fixed here because each
needs its own proven, isolated change; listed honestly, not hidden.
BLOCKED: per-profile delete/re-add semantics confirmation; Dark/Light Back
phone behaviour.

## 2. Home poster + title instant (owner 22:15/22:17)

Proven mechanism: blank-name providers ship `poster != "" , title == ""` in
the same feed item, so the poster paints first and the real name only
arrives via title enrichment (a full provider `load()` per blank card).
That queue ran **2-wide globally** with up-to-20 s attempts, and its
enqueue scan stopped at the first 96 blanks even when all were already
queued — blank #97+ could starve indefinitely. Names arriving minutes
late is exactly that arithmetic.

Fixes: enrichment concurrency 2 → 4 (foreground park + cancel-in-flight
already structural; per-host HTTP cap stays 5), attempt timeout 20 s →
12 s, enqueue scan skips already queued/in-flight/resting/cooling blanks
so the 96 cap counts new work. Enqueue order is hero/rails first
(visible-first). Card shows an honest skeleton bar for a blank name,
never "Untitled"/fake. Acceptance: poster + real title together, or
brief skeleton then together where the provider truly gives no title.

## 3. Details instant / bounded (owner 22:15/22:17)

Proven mechanism: provider `load()` default budget **120 s**, UI details
deadline **120 s**, engine dispatch **150 s** — the owner's "2–3 minutes"
exactly. Caller timeouts did not even stop the work: the shared load runs
in its own scope, so a timed-out caller left it competing for up to 120 s.
Blank title+poster also held the full-page skeleton for the whole load.

Fixes: provider `load()` capped 35 s, `getMainPage` section capped 30 s
(the work itself, not just the caller), engine dispatch homeFeed 60 s /
section 45 s / details 45 s, UI details deadline 40 s with honest error +
Retry, reveal cap 1.5 s (real layout + honest section skeletons, data
fills in place). Known title/poster/meta already paint on first frame.
Details-before-server-warming unchanged.

## 4. Providers / MovieLinkBD

All 16 plugin `.cs3` files live from VM (HEAD 200, 0.22–0.63 s):
CastleTvProvider, MovieBoxProviderIN, SonyLIVProvider, CNC Verse,
StreamPlay, AllMovieLandProvider, FourKHDHub, HDhub4u, Movies4u,
MLSBDProvider, BanglaPlex, VegaMoviesProvider, MovieLinkBDProvider
(64,686 B, 200, 0.56 s), DudeFilms, MoviesDrive, MultiMoviesProvider.
Manifest/plugin download is not the failure.

MovieLinkBD "keeps loading": plugin-internal/upstream gating (the plugin
must discover its rotating upstream domain), aggravated app-side by the
120 s section budget and no negative cache. App-side now: section fails
honestly ≤30 s, preload negative-caches it 10 min, foreground retry is
bounded. Upstream/plugin-internal behaviour is **BLOCKED** — cannot be
fixed app-side without plugin change; phone proof still required.
Per-provider Home/title/poster/Details on-phone status: **BLOCKED** for
all 16 until Samim tests; VM checks prove only manifest/plugin liveness.

## 5. Smart preload (owner idea 22:15, acceptance 22:18)

Existing neighbour preload verified in code (prev+next, +4 s idle, ≤4
sections, abort on foreground/playback, Wi-Fi-only setting disables).
Why most providers still were not instant: only immediate neighbours,
whole-feed providers skipped entirely, no negative cache, enrichment
competition, 120 s section hangs.

Implemented, bounded: nearest first then gradually farther ON tabs
(distance 1–3 each side, max 6 targets), one at a time, ≤4 sections per
target, whole-feed neighbour gets its one bounded feed call, negative
cache 10 min, stale-timestamp cache = stale-while-revalidate (tap paints
instantly, full feed refreshes behind), foreground tap cancels preload,
checkpoints abort on feed/details/playback, Wi-Fi-only setting disables,
OFF providers never preload (tab list is ON only), no posters/details/
enrichment fetched for neighbours, feed cache caps/eviction unchanged.

Skipped with reasons: visible-Details warm (background details prefetch
is off by owner's standing order; only CNC warm after reveal), neighbour
poster prefetch (no context seam in HomeViewModel; would widen data use),
DNS/connection warm (unproven benefit, extra traffic), farther-than-3
preload (data budget), raising enrichment beyond 4 (per-host cap 5,
foreground safety).

## 6. Verification

- Repo checks: 32 PASS / 0 FAIL (`scripts/repo-shortcode-checks.js`).
- Instant checks: 16 PASS / 0 FAIL.
- Regression gate: 97 PASS / 2 FAIL — only intentional TEST pins
  (`player-ZaynPlayer-baseline-hash`, `version-name-2.8.7`).
- Worker syntax: `node --check cloud/worker.js` OK.
- CI run `50513438340` success, head `383e6f17d038`, artifact
  `17319309898` (`zayn-play-2.1.37`, 125,126,922 B). Five APKs verified:
  package `app.netlify.zaynplay`, versionName
  `2.8.7-phase3-repo-fix-test`, versionCode 2807, minSdk 26, targetSdk 34,
  8 permissions unchanged (no POST_NOTIFICATIONS), same cert on all five.
  - universal 52,262,612 B SHA-256 `115bb1db4ea6bae6e2abbdbbfd34fc1def67e49656d285f832c2d77348f321cd`
  - arm64-v8a 27,829,798 B SHA-256 `49f3f2bfa4aa60edfec1f6a8823b72f9d31c8b9190a6994a219f090dfbaaa1b8`
  - armeabi-v7a 26,580,470 B SHA-256 `35e43d727c562cb8ed66ecfc6f11062b83499c8e03b4110de193949517a1f046`
  - x86 28,932,874 B SHA-256 `2ec20e023ca69d6529687a05a1c00c360f02bb8d8efae6cc4b94dd3d11807603`
  - x86_64 29,192,094 B SHA-256 `ef9fcc54ea5d5a1ddb56c18e9a00068adf19440b0baa8fc04ab9f97c2fde8db2`
- Unchanged: UI design/layout (except honest pending card), branding,
  watermark, player, splash, email OTP manual flow, search scoping,
  provider ON/OFF persistence, hosts' full `collectAsState()`, prior
  Phase 1–3/instant fixes.

## 7. Phone checklist (fresh/data-clear + new account, then old account)

1. Type `zaynplay` normally — field stays lowercase; pending card appears
   immediately on Add; ZAYNPLAY PREMIUM name/photo/providers fill.
2. Deliberately try `Zaynplay`, `ZaynPlay`, `ZAYNPLAY` — all add.
3. Duplicate forms (shortcode/raw/GitHub/bare/cutt.ly link) = one repo.
4. Invalid code: accurate not-found, input kept for retry. Offline:
   accurate unreachable message. Delete/re-add. Back during add, repeated
   Add taps. Dark + White: Providers add/ON-OFF → Back, no blank screen.
5. GitHub Proxy ON/OFF, DNS choices, provider ON/OFF + All ON/OFF.
6. Home: poster + real name together (brief skeleton only where provider
   gives no title); scroll, wait idle, switch neighbours then far
   providers — instant paint, names+posters together.
7. Details: known title/poster instant; full load settles or honest
   error+Retry within ~40 s, never minutes. MovieLinkBD: loads or honest
   bounded error, never infinite loading.
8. Playback not disturbed by preload/enrichment; data/cache behaviour
   sane; old account same paths.

STOP for Samim's phone test. No merge without his explicit order.
