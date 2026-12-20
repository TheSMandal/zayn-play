#!/usr/bin/env node
const fs=require('fs'),path=require('path');const root=path.join(__dirname,'..');const read=p=>fs.readFileSync(path.join(root,p),'utf8');let ok=0,fail=0;const check=(n,c)=>{c?ok++:(fail++,console.log('FAIL',n));};
const avm=read('account-ui/src/main/java/app/netlify/zaynplay/ui/account/AccountViewModel.kt');
const worker=read('cloud/worker.js');const repoMgr=read('app/src/main/java/com/lagradost/cloudstream3/plugins/RepositoryManager.kt');
check('version 2.10.3-test1/3003',read('app/build.gradle.kts').includes('versionCode = 3003')&&read('app/build.gradle.kts').includes('versionName = "2.10.3-test1"'));
check('manual retry budget 15',avm.includes('MAX_MANUAL_SYNC_CONFLICT_RETRIES = 15')&&avm.includes('conflictRetryLimit = MAX_MANUAL_SYNC_CONFLICT_RETRIES'));
check('background retry budget 6',avm.includes('MAX_SYNC_CONFLICT_RETRIES = 6'));
check('jittered backoff',avm.includes('backoffMs')&&avm.includes('(25L..150L).random()')&&avm.includes('conflictAttempt < 5 -> 0L'));
check('pull serialized with push',avm.includes('cloudBackupMutex.withLock { pullSyncLocked(fromPush = false) }'));
check('etag normalized client',avm.includes('fun normalizeSyncEtag')&&avm.includes('normalizeSyncEtag(conflictEtag)'));
check('etag normalized worker',worker.includes('normalizeEtagValue(ifMatch)'));
check('worker atomic CAS update',worker.includes('WHERE user_id = ? AND snapshot = ?'));
check('worker atomic first insert',worker.includes('INSERT OR IGNORE INTO backups'));
check('worker CAS conflict 412',worker.includes('writeChanges === 0'));
check('schedule coalesces running push',avm.includes('cloudPushExecuting')&&avm.includes('previous?.isActive == true && cloudPushExecuting.get()'));
check('dirty clear guarded by export start',avm.includes('dirtyAt <= exportStartedAt'));
check('worker version marker',worker.includes('version: "2.10.2"'));
// Model: another session writes during the export window of the
// first 10 attempts, then stops. v2.9.8 (initial+3) exhausted;
// v2.9.9 manual budget (initial+15) resolves.
function run(retries){let server=0,posts=0;for(let a=0;a<=retries;a++){const pulled=server;if(a<10)server++;posts++;if(pulled===server)return{status:200,posts};}return{status:412,posts};}
check('model v298 exhausts',run(3).status===412);
const r=run(15);check('model v299 manual resolves',r.status===200&&r.posts===11);
// Model: worker CAS — second writer with stale snapshot changes 0 rows.
let stored='E0';const cas=(expected,next)=>{if(stored!==expected)return 0;stored=next;return 1;};
check('model CAS one winner',cas('E0','A')===1&&cas('E0','B')===0&&stored==='A');
check('refresh manifest raw only no jsdelivr fallback',!repoMgr.includes('alternateFetchUrl')&&repoMgr.includes('rawFormOfJsDelivr(converted)'));
check('refresh manifest always cache-bust',repoMgr.includes('Always cache-bust')&&repoMgr.includes('"zp=" + System.currentTimeMillis()'));
check('pluginLists hash query preserved',repoMgr.includes('plugins.json?v=<hash>')&&repoMgr.includes('if (fetchUrl.contains("?")) "&" else "?"'));
check('etag derived from hash',avm.includes('Derive ETag from hash'));
check('412 fast path no reimport',avm.includes('412 ETag equals snapshot already'));
check('unchanged no-op fast sync',avm.includes('Fast no-op: pull proved unchanged'));
check('restore serialized',avm.includes('restoreOrUploadLocked'));
console.log(`v299 sync-conflict checks: ${ok} PASS / ${fail} FAIL`);process.exit(fail?1:0);
