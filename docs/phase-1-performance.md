# Zayn Play — Phase 1 Performance (TEST branch)

Branch `engineering/phase-1-performance` from final-optimization-pass
tip `252ae060` (base commit in brief `f113684d` + docs). Main
`d5fd7624` untouched, no merge, no release, no Phase 2.
versionName `2.8.7-phase1-test`, versionCode 2807.

## Implemented (safe, proven)
1. Compose/player: opening-overlay frame loop no longer runs in the
   hidden (GONE) player host before first play / after back-out
   during loading (`stageVisible` gate). Browse/Account/Providers
   hosts derive only toast/backStack (+cwMenu/library) so unrelated
   uiState copies do not recompose hosts; nav/toast timing identical.
   Player 1s ticker cadence unchanged (consumers need it); whole-
   screen tick isolation left CONDITIONAL (gesture baseline risk).
2. Cloudflare: failed solve no longer bare-replays an identical or
   one-shot request; bounded (256KiB) buffered challenge response
   returned instead. Saved-cookie different-identity replay kept.
3. HTTP: warm client reused when DNS+SSL mode unchanged (dispatcher
   cap/pool/DNS cache preserved); insecureApp now rebuilt on DNS
   change/settings reset like app (was stale until onCreate).
   Write-mostly cache behaviour unchanged (not proven safe).

## Rejected/conditional
Lazy host attach/dispose, collectAsStateWithLifecycle, ticker
isolation, CF request-scoping/GET dedup, cache removal — reasons in
delivery report. Device tests BLOCKED in VM; no benchmarks invented.
Gate 97 PASS / 2 FAIL (intentional TEST pins, same as final branch).
Rollback: reinstall v2.8.7 release APK.
