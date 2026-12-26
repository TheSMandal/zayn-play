#!/usr/bin/env node
const fs=require('fs'),path=require('path');const root=path.join(__dirname,'..');
const read=p=>fs.readFileSync(path.join(root,p),'utf8');let pass=0,fail=0;
const check=(n,ok)=>{ok?pass++:(fail++,console.log('FAIL',n));};
const ze=read('app/src/main/java/app/netlify/zaynplay/engine/ZaynEngine.kt');
const ma=read('app/src/main/java/app/netlify/zaynplay/MainActivity.kt');
check('version 2.11.7/3107 derived',read('app/build.gradle.kts').includes('versionCode = 3107')&&read('app/build.gradle.kts').includes('versionName = "2.11.7"')&&(2*1000+11*100+7)===3107);
check('open force',ma.includes('scheduleAutoPluginUpdate("open", force = true)'));
check('resume force',ma.includes('scheduleAutoPluginUpdate("resume", force = true)'));
check('repo refresh open+resume',ma.includes('scheduleAutoRepoRefresh("open")')&&ma.includes('scheduleAutoRepoRefresh("resume")'));
check('repo refresh 60s floor not 30m',ze.includes('now - lastRepoAutoRefreshAt < 60_000L')&&!ze.includes('now - lastRepoAutoRefreshAt < 30 * 60_000L'));
check('attempt floor 60s',ze.includes('now - state.optLong("lastAttemptAt", 0L) < 60_000L'));
check('bounded idle waits',ze.includes('idleWaitedMs < 90_000L')&&(ze.match(/idleWaitedMs < 60_000L/g)||[]).length>=2);
check('playback still waited',ze.includes('while (TitleEnricher.playbackActive ||'));
check('dead-repo backoff kept',ze.includes('deadRepoBackoffMs()')&&ze.includes('nextRetryAt'));
check('force respects backoff',ze.includes('A forced automatic retry still respects'));
check('manifest force fetch',ze.includes('RepositoryManager.getRepoPluginsResult(repo, true)'));
check('repo refresh force manifest',ze.includes('repoProviders(id, force = true)'));
check('OFF never downloaded (onNames gate)',ze.includes('val onNames = names.filter'));
check('plugAutoUpd setting respected',ze.includes('getSettingBoolean("plugAutoUpd", true)'));
check('signed-in gate kept',ze.includes('cloudSignedIn() || cloudBannedRecord() != null'));
// model: every open checks unless attempt <60s ago or backoff window
function shouldCheck(now,lastAttempt,backoffUntil){return now-lastAttempt>=60000&&now>=backoffUntil;}
check('model open after 1h checks',shouldCheck(3600000,0,0));
check('model resume-toggle 10s no flood',!shouldCheck(10000,0,0));
check('model backoff respected',!shouldCheck(3600000,0,7200000));
const models=read('providers-ui/src/main/java/app/netlify/zaynplay/ui/providers/ProvidersModels.kt');
const screens=read('providers-ui/src/main/java/app/netlify/zaynplay/ui/providers/ProvidersScreens.kt');
check('detail line flag lang version KB',models.includes('fun detailLine()')&&models.includes('round(it / 1000.0)')&&models.includes('"🇮🇳 Tamil"')&&models.includes('"🇧🇩 Bengali"'));
check('row renders detail+description',screens.includes('row.detailLine()')&&screens.includes('row.description?.trim()'));
check('no fake description',!screens.includes('ZDKSerials')||screens.includes('no description'));
console.log(`v2117-open-update: ${pass} PASS / ${fail} FAIL`);process.exit(fail?1:0);
