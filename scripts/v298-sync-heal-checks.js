#!/usr/bin/env node
const fs=require('fs'),path=require('path');const root=path.join(__dirname,'..');const read=p=>fs.readFileSync(path.join(root,p),'utf8');let ok=0,fail=0;const check=(n,c)=>{c?ok++:(fail++,console.log('FAIL',n));};
const avm=read('account-ui/src/main/java/app/netlify/zaynplay/ui/account/AccountViewModel.kt');
const eng=read('app/src/main/java/app/netlify/zaynplay/engine/ZaynEngine.kt');
const store=read('app/src/main/java/app/netlify/zaynplay/engine/EngineStore.kt');
const backup=read('app/src/main/java/app/netlify/zaynplay/engine/ZaynBackup.kt');
const profiles=read('app/src/main/java/app/netlify/zaynplay/engine/ZaynProfiles.kt');
const home=read('home-ui/src/main/java/app/netlify/zaynplay/ui/home/HomeViewModel.kt');
const main=read('app/src/main/java/app/netlify/zaynplay/MainActivity.kt');
const worker=read('cloud/worker.js');
check('version 2.10.3-test2/3003',read('app/build.gradle.kts').includes('versionCode = 3003')&&read('app/build.gradle.kts').includes('versionName = "2.10.3-test2"'));
check('sync mutex',avm.includes('cloudBackupMutex.withLock'));
check('bounded conflict retries',/MAX_SYNC_CONFLICT_RETRIES = [6-9]/.test(avm)&&avm.includes('conflictAttempt'));
check('no raw conflict message',avm.includes('Another device updated your account'));
check('healed import schedules push',avm.includes('healedProviders')&&avm.includes('scheduleCloudBackup()'));
check('tombstone unified export',backup.includes('providerTombstones()')&&!backup.includes('readJsonMap("zayn/removedProviders")'));
check('tombstone merge api',store.includes('fun mergeProviderTombstones'));
check('profile bundle tombstone gate',profiles.includes('isProviderTombstoned'));
check('manifest reconcile live state',eng.includes('purgeProviderKeysEverywhere')&&eng.includes('healedProviders'));
check('healed callback wired',eng.includes('onProviderStateHealed')&&main.includes('onProviderStateHealed'));
check('restore skips tombstoned',eng.includes('restoreProviderPlugins')&&eng.includes('isProviderTombstoned'));
check('home tombstone selected clear',home.includes('tombstonedKeys'));
check('worker version marker',worker.includes('version: "2.10.2"'));
// Model: bounded retry succeeds on third conflict resolution.
let attempts=0,etag='a';const push=()=>{attempts++;if(attempts<3){etag='b'+attempts;return 412;}return 200;};let status=412;for(let i=0;i<3&&status!==200;i++)status=push();check('model retry resolves',status===200&&attempts===3);
console.log(`v298 sync-heal checks: ${ok} PASS / ${fail} FAIL`);process.exit(fail?1:0);
