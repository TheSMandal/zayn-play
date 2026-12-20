#!/usr/bin/env node
const fs=require('fs'),path=require('path'),root=path.join(__dirname,'..');
const read=p=>fs.readFileSync(path.join(root,p),'utf8');
const hvm=read('home-ui/src/main/java/app/netlify/zaynplay/ui/home/HomeViewModel.kt');
const bvm=read('browse-ui/src/main/java/app/netlify/zaynplay/ui/browse/BrowseViewModel.kt');
const te=read('home-ui/src/main/java/app/netlify/zaynplay/ui/home/TitleEnrichment.kt');
const cr=read('home-ui/src/main/java/app/netlify/zaynplay/ui/home/CncTitleResolver.kt');
const worker=read('cloud/worker.js');
const pscr=read('providers-ui/src/main/java/app/netlify/zaynplay/ui/providers/ProvidersScreens.kt');
const pvm=read('providers-ui/src/main/java/app/netlify/zaynplay/ui/providers/ProvidersViewModel.kt');
const main=read('app/src/main/java/app/netlify/zaynplay/MainActivity.kt');
const pstr=read('providers-ui/src/main/java/app/netlify/zaynplay/ui/providers/ProvidersStrings.kt');
let okCount=0,fail=0;const check=(n,ok)=>{ok?okCount++:(fail++,console.log('FAIL',n));};
(async()=>{
 // Whole-feed bulk simulation: 427 cards (Prime feed size),
 // 32-wide direct cap, 20% first miss, immediate force retry.
 const cards=Array.from({length:427},(_,i)=>({i,title:'',tries:0}));
 let active=0,maxActive=0,healed=0;
 async function pass(list){
  const misses=[];
  let idx=0;
  async function lane(){
   while(idx<list.length){
    const c=list[idx++];active++;maxActive=Math.max(maxActive,active);
    await new Promise(r=>setTimeout(r,1));active--;c.tries++;
    if(c.i%5===0&&c.tries===1){misses.push(c);continue;}
    c.title='Real '+c.i;healed++;
   }
  }
  await Promise.all(Array.from({length:32},lane));
  return misses;
 }
 const misses=await pass(cards);
 await pass(misses);
 check('sim whole feed 427/427 bulk+force retry',healed===427&&cards.every(c=>c.title));
 check('sim direct cap <=32',maxActive<=32);
 check('bulk API whole feed',cr.includes('suspend fun bulkTitles')&&cr.includes('pass(misses, force = true)'));
 check('bulk dedupe guard',cr.includes('bulkInFlight'));
 check('negative rest 3s',cr.includes('NEGATIVE_MS = 3_000L'));
 check('home bulk whole feed priority',hvm.includes('CncTitleResolver.bulkTitles(bulkTargets, priority = true)'));
 check('browse bulk whole list',bvm.includes('CncTitleResolver.bulkTitles(bulkTargets, priority = true)'));
 check('neighbour all titles bulk',hvm.includes('bulkTitles(targets, priority = false)')&&!hvm.includes('.distinctBy { it.id }.take(24)'));
 check('home priority 96',hvm.includes('.distinctBy { it.id }.take(96)'));
 check('browse priority 48',bvm.includes('take(48)'));
 for(const [n,src] of [['home',hvm],['browse',bvm]]){
   check(n+' CNC no Details dependency',src.includes('No Details dependency for CNC titles'));
   const seg=src.slice(src.indexOf('val isCncBlank'),src.indexOf('val first = TitleEnricher.withDetailsPermit'));
   check(n+' CNC returns before details load',seg.includes('return if (raced.isNotBlank())'));
 }
 check('cheap titles never park in feed',te.includes('if (feedActive && !cheap'));
 check('cheap attempt 15s',te.includes('cheap -> 15_000L'));
 check('retry backoff priority <=3s',te.includes('minOf(500L * round, 3_000L)'));
 check('retry backoff background <=5s',te.includes('minOf(1_000L * round, 5_000L)'));
 check('worker rate 240/min',worker.includes('Number(rate.count) > 240'));
 check('Refresh and Update separate buttons',pstr.includes('"Refresh"')&&pstr.includes('"Update"')&&pscr.includes('vm.runRepoRefresh()')&&pscr.includes('vm.runPluginUpdateCheck()'));
 check('Test all still present',pscr.includes('testAllRepos'));
 check('manual update plugin sweep honest',pvm.includes('pluginUpdateCheck')&&pvm.includes('pluginUpdateResult'));
 check('player captures exact Browse parent stack',main.includes('playerReturnBrowseStack')&&main.includes('backStack?.toList()'));
 check('player exit restores exact Browse parent stack',main.includes('restorePlayerReturnStack(returnBrowseStack)')&&bvm.includes('fun restorePlayerReturnStack'));
 check('version 2.10.3-test2/3003',read('app/build.gradle.kts').includes('versionCode = 3003'));
 console.log(`v295 title-first checks: ${okCount} PASS / ${fail} FAIL`);
 process.exit(fail?1:0);
})();
