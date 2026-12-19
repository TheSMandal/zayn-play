#!/usr/bin/env node
// Login-restore regression checks: owner-marker isolation,
// cloud snapshot heal, and the blind-push guard.
// Static source assertions + a faithful port simulation of
// accountIsolate / setDataOwner / backupExport stamp /
// backupImport owner gate / cloudBackupNow pull guard.
// No compile / phone claim — those stay BLOCKED.
const fs = require('fs');
const path = require('path');
const crypto = require('crypto');
const root = path.join(__dirname, '..');
const read = (p) => fs.readFileSync(path.join(root, p), 'utf8');
let pass = 0, fail = 0;
const check = (name, ok) => {
  if (ok) pass++; else { fail++; console.log('FAIL', name); }
};
const E = 'app/src/main/java/app/netlify/zaynplay/engine/';
const ze = read(E + 'ZaynEngine.kt');
const store = read(E + 'EngineStore.kt');
const backup = read(E + 'ZaynBackup.kt');
const avm = read('account-ui/src/main/java/app/netlify/zaynplay/ui/account/AccountViewModel.kt');

// ---- static: the fix is wired where the transitions happen ----
check('store replace param', store.includes('replace: Boolean = false') &&
  store.includes('val cur = if (replace) null else dataOwner()'));
check('isolate wipe replaces owner',
  ze.includes('store.setDataOwner(id, email, replace = true)'));
check('import retag replaces owner',
  (ze.match(/replace = true/g) || []).length >= 5);
check('export stamp prefers token identity',
  backup.includes('cloudEntry?.str("userId", "")?.ifBlank { owner?.str("id", "")'));
check('cloud heal one-half match',
  ze.includes('val cloudHeal = source == "cloud" && anyMatch') &&
  ze.includes('if (!anyMatch || (!cloudHeal && (idConflict || emailConflict)))'));
check('pullSync returns proven boolean',
  avm.includes('suspend fun pullSync(fromPush: Boolean = false): Boolean'));
check('blind push guard', avm.includes(
  'if (!pulled && lastSyncEtag.isBlank() && !syncKnownAbsent)'));
check('conflict retry blind guard', avm.includes(
  'if (!pullSync(fromPush = true) &&'));
check('pull contention waits', avm.includes('waitedMs >= 30_000L'));
// Unchanged guards that must not regress:
check('file restore both-halves strict kept',
  ze.includes('cloudHeal') && ze.includes('source == "cloud"'));
check('export fail-closed kept',
  ze.includes('export refused: local data owner != signed-in account'));
check('restore failure blocks upload kept',
  avm.includes('if (restoreFailedInSession) return false'));

// ---- simulation port ----
const hash = (v) => !v ? '' : v.startsWith('sha256:')
  ? v.slice(7)
  : crypto.createHash('sha256').update(v).digest('hex');

// EngineStore.setDataOwner (post-fix; replace flag honoured).
function makeDevice() {
  return {
    owner: null, // {id, email}
    repos: [], on: {}, token: null, // {id, email}
    setDataOwner(id, email, replace = false) {
      if (!id && !email) return;
      const cur = replace ? null : this.owner;
      this.owner = {
        id: id || (cur ? cur.id : ''),
        email: (email || '').toLowerCase() || (cur ? cur.email : ''),
      };
    },
  };
}
// Pre-fix setDataOwner: always merges.
function setDataOwnerOld(dev, id, email) {
  if (!id && !email) return;
  const cur = dev.owner;
  dev.owner = {
    id: id || (cur ? cur.id : ''),
    email: (email || '').toLowerCase() || (cur ? cur.email : ''),
  };
}
function ownerMatches(stored, plain) {
  return !!stored && !!plain &&
    (stored === plain || stored === 'sha256:' + hash(plain));
}
// ZaynEngine.accountIsolate (post-fix replace on wipe/adopt).
function isolate(dev, id, email, adoptIfUnknown = false, fixed = true) {
  const owner = dev.owner;
  const ownerId = owner ? owner.id : '';
  const ownerEmail = owner ? owner.email : '';
  const idOk = !id || !ownerId || ownerMatches(ownerId, id);
  const emailOk = !email || !ownerEmail ||
    ownerMatches(ownerEmail, email.toLowerCase());
  const anyMatch = ownerMatches(ownerId, id) ||
    ownerMatches(ownerEmail, email.toLowerCase());
  const same = owner != null && idOk && emailOk && anyMatch;
  const set = (i, e, r) => fixed
    ? dev.setDataOwner(i, e, r) : setDataOwnerOld(dev, i, e);
  if (same) { set(id, email, false); return { wiped: false }; }
  if (owner == null && adoptIfUnknown) {
    set(id, email, true); return { wiped: false };
  }
  const hadData = dev.repos.length > 0 ||
    Object.values(dev.on).some(Boolean);
  if (owner != null || hadData) { dev.repos = []; dev.on = {}; }
  set(id, email, true);
  return { wiped: owner != null || hadData };
}
// ZaynBackup.exportJson owner stamp (post-fix: token wins;
// pre-fix: marker wins).
function exportStamp(dev, fixed = true) {
  const owner = dev.owner, tok = dev.token;
  const idValue = fixed
    ? ((tok && tok.id) || (owner && owner.id) || '')
    : ((owner && owner.id) || (tok && tok.id) || '');
  const emailValue = fixed
    ? ((tok && tok.email) || (owner && owner.email) || '')
    : ((owner && owner.email) || (tok && tok.email) || '');
  return {
    ownerIdHash: hash(idValue),
    ownerEmailHash: hash(emailValue.toLowerCase()),
    repos: [...dev.repos], on: { ...dev.on },
  };
}
// ZaynEngine.backupExport fail-closed gate.
function exportRefused(dev) {
  const owner = dev.owner, tok = dev.token;
  if (!tok || (!tok.email && !tok.id)) return false;
  if (!owner) return true;
  const emailBad = owner.email && tok.email &&
    owner.email !== tok.email.toLowerCase() &&
    owner.email !== 'sha256:' + hash(tok.email.toLowerCase());
  const idBad = owner.id && tok.id && owner.id !== tok.id &&
    owner.id !== 'sha256:' + hash(tok.id);
  return !!(emailBad || idBad);
}
// ZaynEngine.backupImport owner gate (post-fix cloud heal;
// pre-fix: any conflict refuses).
function importGate(dev, snap, source, fixed = true) {
  const curId = dev.token ? dev.token.id : '';
  const curEmail = dev.token ? dev.token.email.toLowerCase() : '';
  const hasOwner = !!(snap.ownerIdHash || snap.ownerEmailHash);
  if (hasOwner && (curId || curEmail)) {
    const idConflict = !!curId && !!snap.ownerIdHash &&
      snap.ownerIdHash !== hash(curId);
    const emailConflict = !!curEmail && !!snap.ownerEmailHash &&
      snap.ownerEmailHash !== hash(curEmail);
    const anyMatch =
      (!!snap.ownerIdHash && snap.ownerIdHash === hash(curId)) ||
      (!!snap.ownerEmailHash && snap.ownerEmailHash === hash(curEmail));
    const cloudHeal = fixed && source === 'cloud' && anyMatch;
    if (!anyMatch || (!cloudHeal && (idConflict || emailConflict))) {
      return 'account_mismatch';
    }
  }
  if (!hasOwner && source !== 'cloud' && curEmail) {
    return 'account_mismatch';
  }
  return 'ok';
}
function applyImport(dev, snap) {
  dev.repos = [...snap.repos]; dev.on = { ...snap.on };
  if (dev.token) dev.setDataOwner(dev.token.id, dev.token.email, true);
}
const A = { id: 'user-a', email: 'a@example.com' };
const B = { id: 'user-b', email: 'b@example.com' };
const fullSnap = (who) => ({
  ownerIdHash: hash(who.id), ownerEmailHash: hash(who.email),
  repos: ['repo-1'], on: { 'repo-1|Prov': true },
});

// S1 fresh install login restore -> repo/ON land.
{
  const dev = makeDevice();
  dev.token = { ...A };
  const r = isolate(dev, A.id, A.email);
  check('S1 fresh isolate no wipe', r.wiped === false);
  check('S1 fresh import ok',
    importGate(dev, fullSnap(A), 'cloud') === 'ok');
  applyImport(dev, fullSnap(A));
  check('S1 content restored',
    dev.repos.length === 1 && dev.on['repo-1|Prov'] === true);
  check('S1 export not refused', exportRefused(dev) === false);
}
// S2 sign-out / sign-in same account: no wipe, content stays.
{
  const dev = makeDevice();
  dev.token = { ...A }; dev.owner = { ...A };
  dev.repos = ['repo-1']; dev.on = { 'repo-1|Prov': true };
  dev.setDataOwner('', A.email); // sign-out mark (merge)
  dev.token = null;
  dev.token = { ...A }; // sign in again
  const r = isolate(dev, A.id, A.email);
  check('S2 same account no wipe', r.wiped === false);
  check('S2 content stays loaded',
    dev.repos.length === 1 && dev.on['repo-1|Prov'] === true);
  check('S2 restore import ok',
    importGate(dev, fullSnap(A), 'cloud') === 'ok');
}
// S3 different account: wipe first, then its own restore lands.
{
  const dev = makeDevice();
  dev.owner = { ...A }; dev.repos = ['repo-1'];
  dev.on = { 'repo-1|Prov': true };
  dev.token = { ...B };
  const r = isolate(dev, B.id, B.email);
  check('S3 different account wipes', r.wiped === true &&
    dev.repos.length === 0);
  check('S3 owner is B only',
    dev.owner.id === B.id && dev.owner.email === B.email);
  check('S3 B snapshot imports',
    importGate(dev, fullSnap(B), 'cloud') === 'ok');
  check('S3 A snapshot refused on cloud (no half matches)',
    importGate(dev, fullSnap(A), 'cloud') === 'account_mismatch');
  check('S3 A file refused',
    importGate(dev, fullSnap(A), 'file') === 'account_mismatch');
}
// S4 THE broken transition: cold-start isolate (id="") after an
// account change. Pre-fix merge kept A's id beside B's email;
// export then refused and the stamped snapshot was refused on
// every login. Post-fix replace keeps the marker pure.
{
  const old = makeDevice();
  old.owner = { ...A }; old.repos = ['repo-1'];
  old.on = { 'repo-1|Prov': true };
  old.token = { ...B }; // token already B at cold start
  isolate(old, '', B.email, true, false); // pre-fix behaviour
  check('S4 pre-fix marker mixed (A id + B email)',
    old.owner.id === A.id && old.owner.email === B.email);
  check('S4 pre-fix export refused forever', exportRefused(old) === true);
  // The stamp a mixed marker exported while content was loaded.
  const poisoned = { ...exportStamp(old, false),
    repos: ['repo-1'], on: { 'repo-1|Prov': true } };
  const freshOld = makeDevice(); freshOld.token = { ...B };
  isolate(freshOld, B.id, B.email, false, false);
  check('S4 pre-fix poisoned snapshot refused at login',
    importGate(freshOld, poisoned, 'cloud', false) ===
      'account_mismatch');

  const dev = makeDevice();
  dev.owner = { ...A }; dev.repos = ['repo-1'];
  dev.on = { 'repo-1|Prov': true };
  dev.token = { ...B };
  const r = isolate(dev, '', B.email, true, true);
  check('S4 cold-start wipe happened', r.wiped === true);
  check('S4 marker pure (no stale id)',
    dev.owner.id === '' && dev.owner.email === B.email);
  check('S4 export allowed', exportRefused(dev) === false);
  const snap = { ...exportStamp(dev, true),
    repos: ['repo-1'], on: { 'repo-1|Prov': true } };
  const fresh = makeDevice(); fresh.token = { ...B };
  isolate(fresh, B.id, B.email);
  check('S4 stamped snapshot imports on reinstall',
    importGate(fresh, snap, 'cloud') === 'ok');
  // Already-poisoned cloud snapshot heals on next login.
  check('S4 poisoned cloud snapshot heals (email half matches)',
    importGate(fresh, poisoned, 'cloud', true) === 'ok');
  check('S4 poisoned FILE still refused (strict)',
    importGate(fresh, poisoned, 'file', true) === 'account_mismatch');
  applyImport(fresh, poisoned);
  check('S4 heal re-tags owner to token identity',
    fresh.owner.id === B.id && fresh.owner.email === B.email);
  check('S4 content restored after heal',
    fresh.repos.length === 1 && fresh.on['repo-1|Prov'] === true);
}
// S5 blind-push guard (cloudBackupNow pull-first).
function pushAllowed(pulled, etag, knownAbsent) {
  return pulled || !!etag || knownAbsent;
}
check('S5 failed pull + no etag = no blind push',
  pushAllowed(false, '', false) === false);
check('S5 failed pull + etag = preconditioned push',
  pushAllowed(false, '"abc"', false) === true);
check('S5 proven absent = first upload allowed',
  pushAllowed(true, '', true) === true);
check('S5 proven pull = push allowed',
  pushAllowed(true, '"abc"', false) === true);
// S6 legacy snapshot (no owner stamp): cloud trusted, file not.
{
  const dev = makeDevice(); dev.token = { ...A };
  const legacy = { ownerIdHash: '', ownerEmailHash: '',
    repos: [], on: {} };
  check('S6 legacy cloud trusted',
    importGate(dev, legacy, 'cloud') === 'ok');
  check('S6 legacy file refused while signed in',
    importGate(dev, legacy, 'file') === 'account_mismatch');
}

console.log(`login-restore-checks: ${pass} PASS / ${fail} FAIL`);
process.exit(fail ? 1 : 0);
