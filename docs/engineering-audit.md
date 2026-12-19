# Zayn Play — Master Engineering Audit (v2.8.6 baseline)

Branch: `engineering/full-stability-performance-audit` (from main `074e33e1`, v2.8.6/2806). Not merged to main. No UI/branding/player/watermark change.

Baseline: gate 99 PASS / 0 FAIL on main tree; universal APK 53,395,434 B (native 4 ABIs 59.7%, dex 34.5%, res+arsc ~4.7%); 303 Kotlin files. No emulator/device in this VM — on-phone proof pending for every fix below. No performance numbers invented; device benchmarks (cold start, TTFB, first frame, memory) are BLOCKED here and need Samim's phone.

## Fixes implemented on the branch (proven root cause each)

1. **PiP was dead code** — manifest never declared `supportsPictureInPicture`, so enter-PiP always threw (swallowed); `onPause` also paused playback unconditionally. Fix: declare PiP + `resizeableActivity`, skip background-pause while in PiP. (`AndroidManifest.xml`, `MainActivity.kt`)
2. **Details foreground-gate leak** — the 20 s enrichment-parking heartbeat kept renewing after leaving Details (popBack/switchRoot never cancelled it), parking title enrichment/feed-retry for the session. Fix: cancel on leaving Details + loop re-checks top destination. (`BrowseViewModel.kt`)
3. **`loadExtractor` false success** — a matched extractor returning with zero links still returned `true`, blocking fall-through; prefix match had no host boundary (`streamtape.com.evil.example` matched), `http:` not stripped, `mainUrl` not lowercased. Fix: emitted-tracking (true only if a link/subtitle was emitted), host-boundary match, lowercase both sides, strip http+https. (`ExtractorApi.kt`)
4. **AtomicList unlocked iteration** — iterators/subList were live views of the mutable delegate while plugin load/unload mutates it during feed/search/play (crash/skip race). Fix: snapshot iterators. (`AtomicList.kt`)
5. **Unbounded parallel plugin load** — all plugins classloaded at once, whole dexes in RAM. Fix: `Semaphore(4)` cap. (`PluginManager.kt`)
6. **Unbounded icon cache** — `centeredIconCache` ConcurrentHashMap never evicted. Fix: access-order LRU capped at 128, synchronized access. (`PosterImage.kt`)
7. **Auto Backup leaked settings/DB** — only token prefs were excluded; DataStore (profile PIN hashes, photos, search) and Room DB were cloud/device-transfer backed up. Fix: exclude `file/datastore/` + `zayn.db*` in both rule files (cloud sync already covers restore). (`backup_rules.xml`, `data_extraction_rules.xml`)
8. **WebViewResolver POST corruption + timeout hang** — subresource POSTs were replayed without body; WebView creation failure still polled the full timeout (up to 60 s). Fix: don't intercept POST (WebView handles it), bail immediately on creation failure. (`WebViewResolver.kt`)
9. **Sensitive logging** — Hexload logged full request args, PlayLtXyz logged response body with stream link. Removed both log lines.
10. **Dead code/size** — removed unreferenced `ic_logo_mark.png` (73,729 B, every APK), unreferenced `SubtitleSelectionModel.kt`, unused OkHttp declarations in browse/account/providers-ui (build hygiene, 0 APK saving).
11. Version label `2.8.6-eng`, versionCode 2806 unchanged (reinstalls over v2.8.6).

Gate on branch tree: 97 PASS / 2 FAIL — the 2 fails are the intentional `-eng` version label pin and `vendor-dir-identical` (the vendored fixes above); all other regression checks pass.

## Proven issues found but NOT fixed here (need owner decision / phone log / bigger round)

- All-provider search waits for every provider (120 s) then retries failures before returning results already in hand (`ZaynEngine.kt:6096-6152`). Streaming partial results is a behaviour change — owner decision.
- CloudflareKiller resolve-mode is process-global, not request-scoped; runBlocking solve holds dispatcher thread. Request-tag refactor is medium-risk.
- HTTP cache write-mostly (`defaultCacheTime=0` + FORCE_CACHE rewrite): disk write per provider GET, hits only via revalidation. Verify no plugin relies on it first.
- Base client rebuilt every `onCreate` (warm connections/DNS discarded); DNS change doesn't rebuild `insecureApp`.
- All six Compose hosts mounted at startup, GONE-not-disposed, `collectAsState` everywhere (no lifecycle collection): hidden screens recompose; hero loop wakes 5 s forever. Lazy-attach is the biggest startup/memory win but touches navigation — separate round with phone testing.
- Main-thread disk I/O: DataStore `runBlocking` init + every settings write; downloads reconcile in `onCreate`; `allowMainThreadQueries`.
- Mega-state recomposition (whole UiState at root, player snapshot 1 s ticker), polling stack during playback, Activity retention in engine/player/downloads, oversized poster cache (64–128 MB), unsampled avatar decode (OOM crash point), no baseline profile.
- Downloads: HLS separate-audio master not checked (possible video-only), variant URI next-line assumption, resume mixes variants; direct resume without If-Range validator (corrupt append possible).
- Recovery probing sequential vs parallel initial play; TTFB queueing (8 HEADs, 5/host); dedup drops duplicate headers; `isSignedUrl` generic-key false positives; CachedDns unbounded/no single-flight.
- Security inherent: plugin dex runs in-process with app UID (mitigated: HTTPS-only, manifest SHA-256, writable-dex refusal); `insecureApp` trust-all + WebView SSL-proceed are plugin-API surface; weekly plaintext backup to shared Downloads (owner decision); OTP failed-send burns rate limit + kills previous code, unsalted code hash, non-atomic attempt count (worker); session 30 days no refresh; updater download no resume; owner emails hardcoded in worker source (public repo — move to secret).
- Size: R8/minify off is deliberate (plugin dex links host names) — unsafe to enable without keep-rule + full plugin sweep. Locale filtering and duplicate-logo consolidation are A/B-build candidates, unproven.

## Verified good

No secrets in tree/APK; exported components minimal; token encrypted + excluded from backup; auth/update on secure client with allowlist+SHA-256+cert checks; lazy lists keyed/deduped; search/feed semaphore-bounded; CancellationException rethrown (263 sites); logger redaction; provider single-flight + 10-min cache; fast-play early threshold; probe race; Cronet + segment cache; no TODO/FIXME in own code.

## Testing

CI build on branch + APK verification (badging/permissions/cert/size) below in delivery message. Device scenarios (fresh install, update, providers, playback, PiP, search, downloads, TV) are BLOCKED in this VM — Samim's phone test is the proof. Nothing here is claimed fixed on-phone.
