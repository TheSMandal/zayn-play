# Poster regression fix (TEST)

Owner evidence (2026-12-19 23:44-23:49 IST): in the plugin-auto
TEST, Home posters arrived only after a long delay, Details
image did not arrive, CNC titles mostly missing (Netflix some;
Prime/Hotstar/Disney/Marvel/Star Wars/Pixar none), other
providers delayed but eventually complete.

Proven regression inputs vs the posters-instant title-fix TEST:
title probe budgets 25s/12s -> 85s/45s with two 40s details
calls, priority probes kept alive across feed starts,
background refresh exempted from the feed token, viewport
promotion clearing rest/backoff on every emission, and
auto-update proceeding after a bounded wait / reloading
non-selected plugins during a feed. PosterImage/Home card/
Details rendering were unchanged.

Fix: one-wide visible title lane during feeds, 40s/15s probe
budgets with permit wait inside the timeout, heal calls
25s+10s, feed start cancels all probes, background refresh
holds the feed token (Home+Browse), promotion rest-clear
throttled to once per card per minute, provider/inner-API
switch drops the previous provider's queued blanks (epoch
guard for stale retries), auto-update waits for a truly idle
moment and every candidate yields to feed/details/playback
with a recheck inside the load permit. Manual update kept.

Checks: poster-regression 20/0 (18 FAIL on the bad tree),
home-title 45/0, plugin-auto 56/0, repo 37/0, instant 16/0,
gate 97 PASS / 2 intentional TEST pins. Phone proof pending;
main untouched, no merge.
