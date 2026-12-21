#!/usr/bin/env node
// Portrait player checks: (1) portrait video defaults to Fit on
// every open / episode switch (one-shot per mount, first valid
// rotation-corrected size, saved landscape setting untouched,
// same-video server/quality/retry and explicit taps never reset);
// (2) portrait-only centre swipe episode change (up = next,
// down = previous, same dub/order, guards + drag-back cancel).
// Static wiring assertions + executable simulations of the logic.
// No compile / phone claim — those stay BLOCKED in the report.
const fs = require('fs'), path = require('path');
const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');
let ok = 0, fail = 0;
const check = (n, c) => { c ? ok++ : (fail++, console.log('FAIL', n)); };

const P = 'player-ui/src/main/java/app/netlify/zaynplay/ui/player/';
const runtime = read(P + 'PlayerRuntime.kt');
const gestures = read(P + 'PlayerSurfaceGestures.kt');
const models = read(P + 'PlayerModels.kt');
const screen = read(P + 'ZaynPlayerScreen.kt');
const support = read(P + 'PlayerScreenSupport.kt');
const engine = read('app/src/main/java/app/netlify/zaynplay/engine/ZaynPlayer.kt');
const slice = (s, a, b) => s.slice(s.indexOf(a), b ? s.indexOf(b, s.indexOf(a)) : undefined);

// ---- engine: rotation-corrected display size in the snapshot ----
check('engine: display size rotation-corrected in onVideoSizeChanged',
  engine.includes('lastDisplayVideoW = if (rotated) videoSize.height else videoSize.width') &&
  engine.includes('lastDisplayVideoH = if (rotated) videoSize.width else videoSize.height'));
check('engine: display size reset with coded size on play',
  /lastVideoW = 0\s*\n\s*lastVideoH = 0\s*\n\s*lastDisplayVideoW = 0\s*\n\s*lastDisplayVideoH = 0/.test(engine));
check('engine: snapshot carries display size + play generation',
  engine.includes('.put("displayVideoW", lastDisplayVideoW)') &&
  engine.includes('.put("displayVideoH", lastDisplayVideoH)') &&
  engine.includes('.put("playGeneration", playGeneration)'));
check('engine: coded size untouched (aspect/quality inputs unchanged)',
  engine.includes('lastVideoW = videoSize.width') &&
  engine.includes('.put("videoW", lastVideoW)'));

// ---- runtime: one-shot arm/consume ----
const onStage = slice(runtime, 'fun onStageVisible()', 'fun loadPlayerSettings()');
check('arm: onStageVisible arms one-shot with baseline generation',
  onStage.includes('playMountGeneration++') &&
  onStage.includes('portraitFitArmGeneration = playMountGeneration') &&
  onStage.includes('portraitFitArmBaselinePlayGeneration = snapshot.playGeneration'));
check('arm: exactly one arming site (mount/episode only)',
  (runtime.match(/portraitFitArmGeneration = playMountGeneration/g) || []).length === 1);
for (const [name, a, b] of [
  ['retry', 'fun retryPlayback()', 'fun onEngineEvent('],
  ['server', 'fun selectServer(', 'fun requestQualityPanel()'],
  ['quality', 'fun selectQualityTrack(', 'fun selectAudioTrack('],
]) {
  check(`no re-arm on same-video ${name}`,
    !slice(runtime, a, b).includes('portraitFitArmGeneration = playMountGeneration') &&
    !slice(runtime, a, b).includes('playMountGeneration++'));
}
const force = slice(runtime, 'private fun maybeForcePortraitFit(', 'private fun completeInitialLoadIfReady()');
check('force: invalid size and stale generation never consume',
  force.includes('if (displayVideoW <= 0 || displayVideoH <= 0) return') &&
  force.includes('if (playGeneration <= portraitFitArmBaselinePlayGeneration) return'));
check('force: landscape/square consume and change nothing',
  force.indexOf('portraitFitArmGeneration = -1') >= 0 &&
  force.indexOf('portraitFitArmGeneration = -1') <
    force.indexOf('if (displayVideoH <= displayVideoW) return'));
check('force: portrait sets Fit + zoom 1 + engine fit',
  force.includes('resizeMode = PlayerResizeMode.Fit') &&
  force.includes('pinchZoom = 1f') &&
  force.includes('JSONObject().put("ratio", "fit")'));
check('force: saved aspectRatio setting never written',
  !force.includes('settingsSet') && !force.includes('aspectRatio'));
check('explicit resize tap cancels one-shot + late saved restore',
  slice(runtime, 'fun cycleResizeMode()', 'fun selectPlaybackSpeed(')
    .includes('portraitFitArmGeneration = -1') &&
  slice(runtime, 'fun cycleResizeMode()', 'fun selectPlaybackSpeed(')
    .includes('explicitAspectGeneration = playMountGeneration'));
check('explicit pinch cancels one-shot',
  slice(runtime, 'fun onPinchZoom(', 'fun commitPinchZoom()')
    .includes('portraitFitArmGeneration = -1'));
const saved = slice(runtime, 'private fun applySavedAspectRatio(', 'fun setMetadata(');
check('saved restore: stale mount / forced Fit / explicit tap all skip',
  saved.includes('if (mountGeneration != playMountGeneration) return') &&
  saved.includes('if (portraitFitForcedGeneration == mountGeneration) return') &&
  saved.includes('if (explicitAspectGeneration == mountGeneration) return'));
check('snapshot parse: display size + generation stored',
  runtime.includes('displayVideoWidth = displayVideoW') &&
  runtime.includes('playGeneration = playGeneration') &&
  models.includes('val displayVideoWidth: Int = 0'));

// ---- simulation: one-shot consumption ----
function simulateOneShot(events) {
  // Faithful port of maybeForcePortraitFit + arm/cancel.
  let armGen = -1, baseline = -1, mount = 0, mode = 'fill', zoom = 2, savedSetting = 'fill';
  const out = [];
  for (const e of events) {
    if (e.type === 'mount') { mount++; armGen = mount; baseline = e.gen; mode = savedSetting; }
    if (e.type === 'explicit') { armGen = -1; mode = e.mode; savedSetting = e.mode; }
    if (e.type === 'snapshot') {
      if (armGen < 0 || e.w <= 0 || e.h <= 0 || e.gen <= baseline) { out.push(mode); continue; }
      armGen = -1;
      if (e.h > e.w) { mode = 'fit'; zoom = 1; }
      out.push(mode);
    }
  }
  return { out, mode, zoom, savedSetting };
}
{
  // Episode switch portrait -> stale snapshot -> portrait: force.
  const r = simulateOneShot([
    { type: 'mount', gen: 5 },
    { type: 'snapshot', w: 720, h: 1280, gen: 5 },
    { type: 'snapshot', w: 0, h: 0, gen: 6 },
    { type: 'snapshot', w: 720, h: 1280, gen: 6 },
    { type: 'snapshot', w: 720, h: 1280, gen: 7 }, // server switch: no re-arm
  ]);
  check('sim: stale gen ignored, portrait forces Fit, saved untouched',
    r.out.join() === 'fill,fill,fit,fit' && r.zoom === 1 && r.savedSetting === 'fill');
  // Explicit Fill after force, then same-video snapshots: stays.
  const r2 = simulateOneShot([
    { type: 'mount', gen: 1 },
    { type: 'snapshot', w: 720, h: 1280, gen: 2 },
    { type: 'explicit', mode: 'fill' },
    { type: 'snapshot', w: 720, h: 1280, gen: 3 },
  ]);
  check('sim: explicit choice survives same-video snapshots',
    r2.mode === 'fill' && r2.out.join() === 'fit,fill');
  // Landscape + square: saved mode stands.
  const r3 = simulateOneShot([
    { type: 'mount', gen: 1 },
    { type: 'snapshot', w: 1920, h: 1080, gen: 2 },
  ]);
  const r4 = simulateOneShot([
    { type: 'mount', gen: 1 },
    { type: 'snapshot', w: 1080, h: 1080, gen: 2 },
  ]);
  check('sim: landscape/square unchanged', r3.mode === 'fill' && r4.mode === 'fill');
  // Next mount after explicit landscape Fill: portrait forces again,
  // and the mount after that (landscape) restores saved Fill.
  const r5 = simulateOneShot([
    { type: 'mount', gen: 1 },
    { type: 'snapshot', w: 720, h: 1280, gen: 2 },
    { type: 'mount', gen: 2 },
    { type: 'snapshot', w: 1920, h: 1080, gen: 3 },
  ]);
  check('sim: re-arm per mount, saved restored for landscape',
    r5.out.join() === 'fit,fill');
}

// ---- previous episode: same dub/order, generic switch ----
const setEps = slice(runtime, 'fun setEpisodes(', 'fun selectEpisode(');
check('previous: backwards scan, same dub rule as next',
  setEps.includes('list.take(currentIndex).lastOrNull') &&
  (setEps.match(/dub == null \|\| row\.dub == dub/g) || []).length === 2);
check('generic switch: next/previous/swipe share switchToEpisode',
  runtime.includes('private fun switchToEpisode(episode: PlayerEpisode)') &&
  (runtime.match(/switchToEpisode\(/g) || []).length >= 4 &&
  slice(runtime, 'fun playPreviousEpisode()', '// ---- Portrait centre')
    .includes('switchToEpisode(previous)'));

// ---- simulation: neighbour selection ----
function neighbours(list, idx) {
  const cur = list[idx]; if (!cur) return [null, null];
  const dub = cur.dub || null;
  const next = list.slice(idx + 1).find(r => !dub || r.dub === dub) || null;
  const prev = list.slice(0, idx).reverse().find(r => !dub || r.dub === dub) || null;
  return [prev && prev.id, next && next.id];
}
{
  const eps = [
    { id: 's1', dub: 'subbed' }, { id: 'd1', dub: 'dubbed' },
    { id: 's2', dub: 'subbed' }, { id: 'd2', dub: 'dubbed' },
    { id: 's3', dub: 'subbed' },
  ];
  check('sim: dub neighbours skip the other dub',
    neighbours(eps, 2).join() === 's1,s3' && neighbours(eps, 1).join() === ',d2');
  check('sim: boundaries are null',
    neighbours(eps, 0)[0] === null && neighbours(eps, 4)[1] === null &&
    neighbours([], -1).join() === ',');
  const plain = [{ id: 'a' }, { id: 'b' }, { id: 'c' }];
  check('sim: no-dub neighbours are adjacent rows',
    neighbours(plain, 1).join() === 'a,c');
}

// ---- centre swipe guards + gesture wiring ----
const elig = slice(runtime, 'val centreEpisodeSwipeEnabled', 'private fun centreSwipeTarget');
for (const g of ['stageVisible', 'initialLoadCompleted', 'openingAnimationCompleted',
  'errorMessage == null', '!playerControlsLocked', '!isInPip', '!isPanelOpen',
  '!isScrubbingTimeline', '!serverSwitching', 'isSeries', 'episodes.isNotEmpty()',
  'layoutSize.height > layoutSize.width',
  'snapshot.displayVideoHeight > snapshot.displayVideoWidth',
  'snapshot.playGeneration != centreSwipeCommitPlayGeneration']) {
  check('guard: ' + g, elig.includes(g));
}
const commit = slice(runtime, 'fun commitCentreEpisodeSwipe(', 'fun dismissNextEpisode()');
check('commit: re-checks guards, rapid latch, boundary springs back',
  commit.includes('if (!centreEpisodeSwipeEnabled)') &&
  commit.includes('PlayerCentreEpisodeSwipeLatchMs') &&
  commit.includes('val target = centreSwipeTarget(direction)') &&
  commit.includes('if (target == null)'));
check('gesture: centre 40-60% start zone only',
  gestures.includes('down.position.x >= width * PlayerLeftGestureBoundary') &&
  gestures.includes('down.position.x <= width * PlayerRightGestureBoundary') &&
  gestures.includes('centreEpisodeSwipeEnabledState.value'));
check('gesture: edges excluded from centre swipe',
  gestures.includes('!isInSideGestureSystemEdge') &&
  gestures.includes('!isInBackGestureEdge'));
check('gesture: up=next down=previous, threshold at release',
  gestures.includes('commitCentreEpisodeSwipeState.value(if (totalDy < 0f) 1 else -1)') &&
  gestures.includes('abs(totalDy) >= centreEpisodeSwipeCommitPx'));
check('gesture: drag-back cancels (springs back, no commit)',
  gestures.includes('cancelCentreEpisodeSwipeState.value()') &&
  gestures.includes('flickCommit'));
check('gesture: pinch abandons mode + clears preview (existing path)',
  gestures.includes('pinchActive = true') &&
  slice(gestures, 'if (pressed.size >= 2)', 'val change =')
    .includes('clearLiveGestureFeedbackState.value()'));
check('gesture: hold-to-speed blocks centre activation',
  slice(gestures, 'val centreVerticalDominant', 'gestureMode = when')
    .includes('!holdToSpeedActive'));
check('gesture: brightness/volume/seek paths preserved',
  gestures.includes('PlayerGestureMode.Brightness') &&
  gestures.includes('PlayerGestureMode.Volume') &&
  gestures.includes('PlayerGestureMode.HorizontalSeek') &&
  gestures.includes('commitHorizontalSeekState.value(horizontalSeekPreviewMs)'));
check('constants: commit fraction + latch defined',
  support.includes('PlayerCentreEpisodeSwipeCommitHeightFraction = 0.12f') &&
  support.includes('PlayerCentreEpisodeSwipeLatchMs = 800L'));
check('screen: swipe callbacks wired',
  screen.includes('centreEpisodeSwipeEnabledState = gestureCallbacks.centreEpisodeSwipeEnabled') &&
  screen.includes('commitCentreEpisodeSwipeState = gestureCallbacks.commitCentreEpisodeSwipe'));

// ---- simulation: eligibility + commit threshold ----
function eligible(s) {
  return s.stage && s.loaded && s.opened && !s.error && !s.locked && !s.pip &&
    !s.panel && !s.scrub && !s.switching && s.series && s.eps > 0 &&
    (s.next || s.prev) && s.lw > 0 && s.lh > s.lw && s.vw > 0 && s.vh > s.vw;
}
{
  const base = { stage: 1, loaded: 1, opened: 1, series: 1, eps: 3, next: 1, prev: 1,
    lw: 1080, lh: 2400, vw: 720, vh: 1280 };
  check('sim: portrait layout + portrait video eligible', eligible(base));
  for (const [n, patch] of [
    ['landscape layout', { lw: 2400, lh: 1080 }],
    ['square layout', { lw: 1200, lh: 1200 }],
    ['landscape video', { vw: 1920, vh: 1080 }],
    ['square video', { vw: 1080, vh: 1080 }],
    ['movie/download (no episodes)', { eps: 0, next: 0, prev: 0 }],
    ['panel open', { panel: 1 }], ['opening', { opened: 0 }],
    ['error', { error: 1 }], ['locked', { locked: 1 }], ['pip', { pip: 1 }],
  ]) check('sim: no-op when ' + n, !eligible({ ...base, ...patch }));
  // Commit: threshold 12% of 2400 = 288; final dy decides.
  const commitPx = Math.max(2400 * 0.12, 72);
  const release = dy => Math.abs(dy) >= commitPx ? (dy < 0 ? 1 : -1) : 0;
  check('sim: up past threshold = next, down = previous',
    release(-300) === 1 && release(300) === -1);
  check('sim: drag back under threshold cancels', release(-120) === 0 && release(0) === 0);
}

// ---- TEST-D2: portrait surface positioning (proven cause) ----
// Samim's TEST-D screenshot (924x2048): video sliver from x~765.
// Fit matrix computed on the pre-rotation landscape view
// (2048x924) for a 9:16 video, then kept on the portrait view
// because onSurfaceSizeChanged returned early for w<h.
const zaynEngine = read('app/src/main/java/app/netlify/zaynplay/engine/ZaynEngine.kt');
const watermark = read(P + 'PlayerWatermark.kt');
check('d2 engine: surface resize recomputes transform before settled guard',
  engine.indexOf('if (width > 3 && height > 3) applyAspectTransform()') >= 0 &&
  engine.indexOf('if (width > 3 && height > 3) applyAspectTransform()') <
    engine.indexOf('if (!isSettledSurfaceSize(width, height))'));
check('d2 engine: layout listener recomputes transform on any resize',
  engine.includes('textureLayoutListener') &&
  engine.includes('addOnLayoutChangeListener(textureLayoutListener)') &&
  engine.includes('removeOnLayoutChangeListener(textureLayoutListener)'));
check('d2 engine: swipe offset coalesced + animator + reset paths',
  engine.includes('fun setSwipeOffsetPx(offsetPx: Float)') &&
  engine.includes('swipeOffsetPostPending') &&
  engine.includes('fun animateSwipeOffsetPx(targetPx: Float, durationMs: Long, springBack: Boolean)') &&
  engine.includes('OvershootInterpolator(0.55f)') &&
  engine.includes('AccelerateInterpolator(1.15f)') &&
  (engine.match(/resetSwipeOffset\(\)/g) || []).length >= 3);
check('d2 bridge: playerSwipeOffset dispatched + handled',
  zaynEngine.includes('"playerSwipeOffset" -> playerSwipeOffset(params)') &&
  zaynEngine.includes('player.animateSwipeOffsetPx(') &&
  zaynEngine.includes('player.setSwipeOffsetPx('));
check('d2 runtime: preview follows finger, boundary resisted',
  runtime.includes('fun showCentreEpisodeSwipePreview(direction: Int, progress: Float, dyPx: Float)') &&
  runtime.includes('dyPx * PlayerCentreEpisodeSwipeBoundaryResistance') &&
  runtime.includes('dyPx.coerceIn(-heightPx, heightPx)'));
check('d2 runtime: commit slides out then switches, cancel springs back',
  commit.includes('PlayerCentreEpisodeSwipeExitMs') &&
  commit.includes('delay(PlayerCentreEpisodeSwipeExitMs + 40L)') &&
  commit.includes('switchToEpisode(target)') &&
  runtime.includes('fun cancelCentreEpisodeSwipe()') &&
  runtime.includes('PlayerCentreEpisodeSwipeCancelMs'));
check('d2 gesture: velocity tracked, flick commits, pinch springs back',
  gestures.includes('velocityYPxPerSec') &&
  gestures.includes('PlayerCentreEpisodeSwipeFlingVelocityPxPerSec') &&
  slice(gestures, 'if (pressed.size >= 2)', 'val change =')
    .includes('cancelCentreEpisodeSwipeState.value()'));
check('d2 watermark: portrait controls lift, landscape corner unchanged',
  screen.includes('128.dp') && screen.includes('portraitLayout') &&
  watermark.includes('bottomPadding: Dp = 6.dp'));
check('d2 constants: fling/resistance/exit/cancel defined',
  support.includes('PlayerCentreEpisodeSwipeFlingVelocityPxPerSec = 1400f') &&
  support.includes('PlayerCentreEpisodeSwipeBoundaryResistance = 0.35f') &&
  support.includes('PlayerCentreEpisodeSwipeExitMs = 240L') &&
  support.includes('PlayerCentreEpisodeSwipeCancelMs = 300L'));

// Executable geometry: Android Matrix.setScale(sx, sy, px, py)
// maps x -> px + (x - px) * sx. Fit: k=min(vw/cw, vh/ch),
// sx=cw*k/vw, sy=ch*k/vh (applyAspectTransform else-branch).
function fitMatrix(vw, vh, cw, ch) {
  const k = Math.min(vw / cw, vh / ch);
  return { sx: cw * k / vw, sy: ch * k / vh, px: vw / 2, py: vh / 2 };
}
function frameOnView(m, viewW, viewH) {
  return {
    left: m.px + (0 - m.px) * m.sx, right: m.px + (viewW - m.px) * m.sx,
    top: m.py + (0 - m.py) * m.sy, bottom: m.py + (viewH - m.py) * m.sy,
  };
}
{
  // TEST-D defect reproduced: 9:16 video, Fit computed on the
  // landscape view (2048x924), stale on portrait (924x2048).
  const stale = frameOnView(fitMatrix(2048, 924, 720, 1280), 924, 2048);
  check('sim d2: stale landscape Fit = right sliver at ~82.7% (screenshot)',
    Math.abs(stale.left - 764.1) < 1 && stale.right > 924 &&
    Math.abs(stale.top) < 1 && Math.abs(stale.bottom - 2048) < 1);
  // TEST-D2: recomputed on the portrait view -> centred, full
  // width, letterboxed top/bottom, fully visible.
  const fixed = frameOnView(fitMatrix(924, 2048, 720, 1280), 924, 2048);
  check('sim d2: portrait Fit centred + fully visible',
    Math.abs(fixed.left) < 1 && Math.abs(fixed.right - 924) < 1 &&
    fixed.top > 0 && fixed.bottom < 2048 &&
    Math.abs((fixed.top + fixed.bottom) / 2 - 1024) < 1);
  // Landscape regression: 16:9 Fit on landscape view unchanged;
  // Fill identity on either orientation is the full view.
  const land = frameOnView(fitMatrix(2048, 924, 1920, 1080), 2048, 924);
  check('sim d2: landscape Fit unchanged (centred, full height)',
    Math.abs(land.top) < 1 && Math.abs(land.bottom - 924) < 1 &&
    land.left > 0 && land.right < 2048);
  // Portrait video on portrait view with Fill identity: full view.
  const fill = frameOnView({ sx: 1, sy: 1, px: 462, py: 1024 }, 924, 2048);
  check('sim d2: Fill identity full view', fill.left === 0 && fill.right === 924);
}
// Executable swipe math: follow / resistance / clamp / release.
{
  const H = 2048, commitPx = Math.max(H * 0.12, 72), activationPx = Math.max(72, H * 0.06);
  const applied = (dy, hasTarget) => hasTarget
    ? Math.max(-H, Math.min(H, dy)) : dy * 0.35;
  check('sim d2: video follows finger 1:1 toward episode',
    applied(-300, true) === -300 && applied(450, true) === 450);
  check('sim d2: boundary drag resisted, clamped at full height',
    applied(400, false) === 140 && applied(-5000, true) === -H);
  const release = (dy, vel) => {
    const flick = Math.abs(dy) > activationPx && Math.abs(vel) >= 1400 &&
      (vel < 0) === (dy < 0);
    return (Math.abs(dy) >= commitPx || flick) ? (dy < 0 ? 1 : -1) : 0;
  };
  check('sim d2: past threshold commits, drag-back cancels',
    release(-260, 0) === 1 && release(260, 0) === -1 &&
    release(-100, 0) === 0 && release(0, 0) === 0);
  check('sim d2: fast flick commits below threshold, flick-back cancels',
    release(-150, -1800) === 1 && release(150, 1800) === -1 &&
    release(-150, 1800) === 0 && release(-80, -1800) === 0);
  // Cancel spring: OvershootInterpolator(0.55) from -200 to 0
  // ends exactly at 0 with a small positive overshoot mid-way.
  const overshoot = t => { const u = t - 1; return u * u * ((0.55 + 1) * u + 0.55) + 1; };
  const at = t => -200 + 200 * overshoot(t);
  check('sim d2: cancel springs back to centre with overshoot',
    Math.abs(at(1)) < 0.001 && at(0.8) > 0 && at(0.8) < 20);
  // Commit exit: AccelerateInterpolator(1.15) from -260 to -H
  // is monotonic and ends fully offscreen.
  const accel = t => Math.pow(t, 2 * 1.15);
  const exitAt = t => -260 + (-H + 260) * accel(t);
  check('sim d2: commit exit monotonic, ends fully out',
    exitAt(0) === -260 && exitAt(1) === -H && exitAt(0.5) < -260 && exitAt(0.5) > -H);
}


console.log(`portrait player checks: ${ok} PASS / ${fail} FAIL`);
process.exit(fail ? 1 : 0);
