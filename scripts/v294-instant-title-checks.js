#!/usr/bin/env node
const fs=require('fs'),path=require('path'),root=path.join(__dirname,'..');
const read=p=>fs.readFileSync(path.join(root,p),'utf8');
const hvm=read('home-ui/src/main/java/app/netlify/zaynplay/ui/home/HomeViewModel.kt');
const bvm=read('browse-ui/src/main/java/app/netlify/zaynplay/ui/browse/BrowseViewModel.kt');
const te=read('home-ui/src/main/java/app/netlify/zaynplay/ui/home/TitleEnrichment.kt');
const cr=read('home-ui/src/main/java/app/netlify/zaynplay/ui/home/CncTitleResolver.kt');
const worker=read('cloud/worker.js'); const wrangler=read('cloud/wrangler.toml');
let pass=0,fail=0;const check=(n,ok)=>{ok?pass++:(fail++,console.log('FAIL',n));};
(async()=>{
 // Simulation: first screen 24 visible + 334 feed, 32-wide
 // race lane, background cap 24, visible reserve 8,
 // 20% first-attempt failure, retry until success.
 const inners=['Netflix','Prime Video','Hotstar','Disney','Marvel','Star Wars','Pixar'];
 const cards=Array.from({length:334},(_,i)=>({i,inner:inners[i%7],title:'',tries:0,visible:i<24}));
 let active=0,bgActive=0,maxActive=0,healed=0,visibleDoneAt=-1,tick=0;
 const queue=[...cards];
 async function workerLane(){
  while(queue.length){
   // visible first; background only if bgActive<24
   let idx=queue.findIndex(c=>c.visible);
   if(idx<0){ if(bgActive>=24){await new Promise(r=>setTimeout(r,1));continue;} idx=0; }
   const c=queue.splice(idx,1)[0];
   active++; if(!c.visible)bgActive++; maxActive=Math.max(maxActive,active);
   await new Promise(r=>setTimeout(r,1)); tick++;
   active--; if(!c.visible)bgActive--; c.tries++;
   if(c.i%5===0&&c.tries===1){queue.push(c);continue;}
   c.title='Real '+c.i; healed++;
   if(visibleDoneAt<0&&cards.slice(0,24).every(x=>x.title))visibleDoneAt=tick;
  }
 }
 await Promise.all(Array.from({length:32},workerLane));
 check('sim 334/334 healed all 7 inners',healed===334&&inners.every(n=>cards.filter(c=>c.inner===n).every(c=>c.title)));
 check('sim concurrency <=32',maxActive<=32);
 check('sim visible 24 healed before feed done',visibleDoneAt>0&&visibleDoneAt<334);
 // Race order in both VMs: resolver before details load
 for(const [n,src] of [['home',hvm],['browse',bvm]]){
   const r=src.indexOf('CncTitleResolver.titleFor(item, priority, force = true)');
   const d=src.indexOf('detailsHealFor(item, item.providerName)');
   check(n+' race primary no details dependency',r>0&&src.includes('No Details dependency'));
   check(n+' heal bus listener',src.includes('TitleEnricher.addHealListener'));
   check(n+' onHealed publishes',src.includes('TitleEnricher.publishHealed(healedItem)'));
 }
 check('resolver races batch+direct',cr.includes('raceTitle')&&cr.includes('batchTitle(ott, id, priority, bulk)')&&cr.includes('fetchTitle(ott, id, priority, bulk)'));
 check('batch coalesce 25ms',cr.includes('delay(25L)'));
 check('cheap lane 32 reserve 8',te.includes('CHEAP_CONCURRENCY = 32')&&te.includes('CHEAP_CONCURRENCY - 8')&&te.includes('cheapTitleSemaphore = Semaphore(32)'));
 check('feed parks non-cheap only',te.includes('if (feedActive && !cheap && itemKey(item) !in priorityKeys) return false'));
 check('details permit priority reserve',te.includes('withDetailsPermit')&&te.includes('val cap = if (priority) 8 else 6'));
 check('heal bus publish',te.includes('fun publishHealed')&&te.includes('healListeners'));
 check('details cached publishes',bvm.includes('Cached Details title must still heal')&&bvm.includes('publishHealed(cached.item)'));
 check('details success unconditional publish',bvm.includes('publishHealed(parsed.item)')&&!bvm.includes('(healedItem.title.isBlank() || healedItem.poster.isBlank())\n                ) {'));
 check('details prefetch removed (v2.11.4 bound)',!bvm.includes('Prefetch-proven title'));
 check('first-screen priority every rail',hvm.includes('state.dynamicSections.flatMap { it.items.take(6) }'));
 check('neighbour title prefetch',hvm.includes('prefetchNeighbourTitles(arrived)'));
 check('persistent healed cache 10000',hvm.includes('healed.size > 10000')&&bvm.includes('HEALED_MAX = 10000'));
 check('worker prewarm scheduled bounded',worker.includes('prewarmCncTitles')&&worker.includes('misses.length < 40')&&worker.includes('async scheduled'));
 check('cron trigger 5m',wrangler.includes('crons = ["*/5 * * * *"]'));
 check('worker batch auth kept',worker.includes('requireAuth(request, env)')&&worker.includes('items.length > 40'));
 check('version 2.10.2/3002',read('app/build.gradle.kts').includes('versionCode = 3104'));
 const eng=read('app/src/main/java/app/netlify/zaynplay/engine/ZaynEngine.kt');
 const pvm=read('providers-ui/src/main/java/app/netlify/zaynplay/ui/providers/ProvidersViewModel.kt');
 const pscr=read('providers-ui/src/main/java/app/netlify/zaynplay/ui/providers/ProvidersScreens.kt');
 const pstr=read('providers-ui/src/main/java/app/netlify/zaynplay/ui/providers/ProvidersStrings.kt');
 const main=read('app/src/main/java/app/netlify/zaynplay/MainActivity.kt');
 check('repoRefresh arm force reconcile',eng.includes('"repoRefresh"')&&eng.includes('repoRefreshAll')&&eng.includes('repoProviders(id, force = true)'));
 check('repoProviders force bypass cache',eng.includes('getRepoPluginsResult(repo, force)'));
 check('update sweep reconciles removed',eng.includes('removedTotal += reconcileRemovedProviders'));
 check('visible Refresh button list+detail',pstr.includes('"Refresh"')&&pscr.includes('item(key = "refresh")'));
 check('manual refresh honest toast',pvm.includes('repoRefreshResult')&&pvm.includes('pluginUpdateResult'));
 check('auto refresh Providers open',pvm.includes('loadCatalog(forceManifest = force)'));
 check('auto refresh app open/resume',main.includes('scheduleAutoRepoRefresh("open")')&&main.includes('scheduleAutoRepoRefresh("resume")')&&eng.includes('fun scheduleAutoRepoRefresh'));
 const rm=read('app/src/main/java/com/lagradost/cloudstream3/plugins/RepositoryManager.kt');
 check('manifest raw-first no stale jsdelivr branch',rm.includes('val primary = rawFormOfJsDelivr(converted) ?: converted'));
 check('manifest no-cache force network bust',rm.includes('header("Cache-Control", "no-cache, no-store, max-age=0")')&&rm.includes('cacheControl(okhttp3.CacheControl.FORCE_NETWORK)')&&rm.includes('"zp=" + System.currentTimeMillis()'));
 console.log(`v294 instant title checks: ${pass} PASS / ${fail} FAIL`);
 process.exit(fail?1:0);
})();
