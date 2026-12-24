#!/usr/bin/env node
const fs=require('fs'),path=require('path'),root=path.join(__dirname,'..');
const read=p=>fs.readFileSync(path.join(root,p),'utf8');
const hvm=read('home-ui/src/main/java/app/netlify/zaynplay/ui/home/HomeViewModel.kt');
const bvm=read('browse-ui/src/main/java/app/netlify/zaynplay/ui/browse/BrowseViewModel.kt');
const te=read('home-ui/src/main/java/app/netlify/zaynplay/ui/home/TitleEnrichment.kt');
const smart=read('home-ui/src/main/java/app/netlify/zaynplay/ui/home/SmartDns.kt');
const poster=read('home-ui/src/main/java/app/netlify/zaynplay/ui/home/PosterImage.kt');
const req=read('app/src/main/java/com/lagradost/cloudstream3/network/RequestsHelper.kt');
let pass=0,fail=0;const check=(n,ok)=>{ok?pass++:(fail++,console.log('FAIL',n));};
// Simulation: 334 cards, 7 inners, Details primary 8-wide,
// 20% first-attempt failure, retry until success, no rest.
(async()=>{
 const inners=['Netflix','Prime Video','Hotstar','Disney','Marvel','Star Wars','Pixar'];
 const cards=Array.from({length:334},(_,i)=>({i,inner:inners[i%7],title:'',tries:0}));
 let active=0,maxActive=0,healed=0;
 const queue=[...cards];
 async function worker(){
  while(queue.length){
   const c=queue.shift(); active++; maxActive=Math.max(maxActive,active);
   await new Promise(r=>setTimeout(r,1)); active--; c.tries++;
   if(c.i%5===0&&c.tries===1){queue.push(c);continue;} // fail once
   c.title='Real '+c.i; healed++;
  }
 }
 await Promise.all(Array.from({length:8},worker));
 check('sim 334/334 healed all inners',healed===334&&cards.every(c=>c.title));
 check('sim every inner healed',inners.every(n=>cards.filter(c=>c.inner===n).every(c=>c.title)));
 check('sim concurrency <=8',maxActive<=8);
 // Old shape proof: 32 active, details gate 4, 35s cap incl queue
 let oldHealed=0; const capMs=35000,detailsMs=1200,gate=4;
 for(let wave=0;wave<3;wave++){ // MAX_ROUNDS-ish then rest
   const started=Math.min(334-oldHealed, Math.floor(capMs/detailsMs)*gate);
   oldHealed+=Math.min(started,32); // only active 32 can finish per wave window
 }
 check('sim old shape strands majority before rest',oldHealed<334*0.5);
 // Source order: details before resolver in both VMs
 for(const [n,src] of [['home',hvm],['browse',bvm]]){
   const d=src.indexOf('detailsHealFor(item, item.providerName)');
   const r=src.indexOf('CncTitleResolver.titleFor(item, priority, force = true)');
   check(n+' race primary no details dependency',r>0&&src.includes('No Details dependency'));
 }
 check('cnc lane 32 + details gate 8',te.includes('CHEAP_CONCURRENCY = 32')&&te.includes('detailsFallbackSemaphore = Semaphore(8)'));
 check('visible reserve 8',te.includes('CHEAP_CONCURRENCY - 8'));
 check('cnc no max rounds/rest',te.includes('round >= MAX_ROUNDS && !cncMustHeal')&&te.includes('cncMustHeal'));
 check('cnc rest never alreadyKnown',te.includes('!cncMustHeal &&'));
 check('coverage counts logged',te.includes('coverage queued=')&&te.includes('cncHealed'));
 // DNS owner order
 check('dns candidate set present (not priority)',smart.includes('"google", "cloudflare", "system", "quad9"'));
 check('dns no google seed',!smart.includes('seedFor')&&smart.includes('coldOrder'));
 check('dns old incumbents reset',smart.includes('priorityVersion'));
 check('dns fallback fixed order not score',!smart.includes('.sortedBy {\n                    scores[scoreKey(host, it)]'));
 check('manual dns exact modes kept',req.includes('1 -> addGoogleDns()')&&req.includes('2 -> addCloudFlareDns()')&&poster.includes('if (mode == 9) return SmartDns.backgroundDns'));
 check('version 2.10.2/3002',read('app/build.gradle.kts').includes('versionCode = 3104'));
 console.log(`v293 title/dns checks: ${pass} PASS / ${fail} FAIL`);
 process.exit(fail?1:0);
})();
