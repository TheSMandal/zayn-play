# Zayn Play — Ultimate Safe Optimization (TEST branch)

Branch: `engineering/ultimate-safe-optimization` from main `d5fd7624` (v2.8.7/2807).
Main untouched. No release. TEST APK versionName `2.8.7-ultimate-test`, versionCode 2807
(reinstalls over v2.8.7 and back). UI/branding/player/watermark unchanged.
No device/emulator in the build VM: on-phone proof pending for every item.
No benchmark numbers invented; device benchmarks BLOCKED here.

Baseline universal APK 53,327,494 B (native 4 ABIs 59.8%, dex 34.6%, arsc 1.55 MB, res 0.87 MB).
Gate on branch tree: 97 PASS / 2 FAIL — both intentional (test version label pin;
ZaynPlayer baseline-hash pin after the applicationContext change). Baseline main gate 99/0.

## Fixes implemented (proven root cause each)

1. Plugin load hashed every .cs3 on every boot, result used only in failure logs.
   Now lazy — computed only on failure. (`PluginManager.kt`)
2. Extractor fuzzy loop retried a host-matched extractor that emitted nothing
   (duplicate network fetch). Tried set skips it. (`ExtractorApi.kt`)
3. CachedDns single-flight lock-removal race; poster DNS had no single-flight
   and no bound. Striped locks + 512 bound both. (`DohProviders.kt`, `PosterImage.kt`)
4. TTFB HEAD burst ran even when scores were all distinct and TTFB could not
   change ranking. Skipped then; duplicate-score/tier plays unchanged. (`ZaynEngine.kt`)
5. Locale resources: own strings = 1 entry, APK carried 85 library locales.
   `resourceConfigurations += en, bn` (strict single-language rule). (`app/build.gradle.kts`)
6. Round launcher icon duplicated byte-identical PNGs/XML. roundIcon points at
   ic_launcher; duplicates deleted. (`AndroidManifest.xml`, mipmap-*)
7. Avatar decode unsampled (synced/backup photo could OOM; catch Exception only).
   Bounds + sampled decode capped 512px both sites. (`ProfilesScreens.kt`, `SmokyNoir.kt`)
8. HLS separate-audio check scanned the variant playlist; the rendition lives in
   the master, so silent video-only downloads were marked done. Now refuses only
   when the chosen variant references an audio group with its own URI (muxed
   audio unaffected). Variant URI after blank/comment lines also handled.
   (`ZaynDownloads.kt`)
9. EngineStore init did an unconditional runBlocking DataStore edit + prefs
   clear on the main thread every recreate. Both guarded on actual presence.
   (`EngineStore.kt`)
10. ZaynPlayer/ZaynDownloads/ZaynUpdater held the Activity, pinning the view
    hierarchy across recreates. Application context only (all uses verified
    app-safe; updater intents already NEW_TASK). ZaynEngine.activity untouched
    (plugins cast it).
11. Centered icon cache not cleared on memory trim. Now cleared with poster cache.
    (`PosterImage.kt`)

## Investigated, intentionally NOT changed (risk / owner decision)

- R8/minify/shrink: unsafe, plugin dex links host class names.
- Compose lazy-attach / visibility-gated collection / polling-while-hidden:
  real waste, but navigation/toast/admin-instant-apply timing needs phone round.
- CloudflareKiller request-scoping: medium-risk refactor, needs phone logs.
  (Safe subset — duplicate replay on failed solve — noted for next round.)
- HTTP cache write-mostly, base-client rebuild per onCreate, search deadline,
  downloads HLS resume fingerprint/If-Range, updater resume, OTP worker
  atomicity/HMAC: documented with patch sketches in audit notes; each is a
  behaviour-touching round of its own, not bundled into a zero-regression test.
- Legacy native-lib packaging (~4.3 MB smaller arm64 download, slower install,
  more installed disk): owner decision.
- Logo triplication / lossless WebP / dead Cinzel Bold (~260 KB): gate pins
  those resources; visual-asset change kept out of this test round.
- Player 1s ticker whole-screen recompose: medium risk, playback phone test.

## Verification

CI build on branch + APK badging/permissions/cert/size in delivery message.
Device scenarios (startup, login, providers, search, details, playback, PiP,
downloads, TV, launcher icon, Hindi-locale library dialogs) BLOCKED in VM —
owner phone test is the proof. Nothing claimed fixed on-phone.
Rollback: reinstall v2.8.7 release APK (same versionCode/signing); branch can
be deleted without affecting main.
