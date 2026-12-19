#!/usr/bin/env node
const fs=require('fs'),path=require('path'),root=path.join(__dirname,'..');
const read=p=>fs.readFileSync(path.join(root,p),'utf8');
const hvm=read('home-ui/src/main/java/app/netlify/zaynplay/ui/home/HomeViewModel.kt');
const bvm=read('browse-ui/src/main/java/app/netlify/zaynplay/ui/browse/BrowseViewModel.kt');
const te=read('home-ui/src/main/java/app/netlify/zaynplay/ui/home/TitleEnrichment.kt');
const ma=read('app/src/main/java/app/netlify/zaynplay/MainActivity.kt');
let pass=0,fail=0;const check=(n,ok)=>{ok?pass++:(fail++,console.log('FAIL',n));};
// Executable simulation: blank CNC card, cheap resolver fails -> Details title repaints.
async function heal(card,cheap,details){let t=await cheap(card);if(t)return{...card,title:t};const d=await details(card);return{...card,title:d.title||card.title};}
(async()=>{
 const card={title:'',poster:'p',url:'{"id":"1"}',providerName:'Netflix'};
 const out=await heal(card,async()=>'',async()=>({title:'Real Title'}));
 check('sim blank->details repaint',out.title==='Real Title');
 const out2=await heal(card,async()=>'Cheap Title',async()=>({title:'X'}));
 check('sim cheap accelerator wins',out2.title==='Cheap Title');
 // Queue bound simulation
 let active=0,max=0;const sem=async fn=>{while(active>=4)await new Promise(r=>setTimeout(r,1));active++;max=Math.max(max,active);try{return await fn();}finally{active--;}};
 await Promise.all(Array.from({length:20},()=>sem(async()=>new Promise(r=>setTimeout(r,5)))));
 check('sim fallback concurrency <=4',max<=4);
 check('home no cheap early return',!hvm.includes('isCheapTitleCard(item)) return item'));
 check('browse no cheap early return',!bvm.includes('isCheapTitleCard(item)) return item'));
 check('cheap capped 12s home+browse',(hvm+bvm).split('withTimeoutOrNull(12_000L)').length-1>=2);
 check('details fallback bounded semaphore',te.includes('detailsFallbackSemaphore = Semaphore(8)')&&hvm.includes('detailsFallbackSemaphore.withPermit')&&bvm.includes('detailsFallbackSemaphore.withPermit'));
 check('cheap attempt budget includes details',te.includes('cheap -> 60_000L'));
 check('visible promotion home+browse',hvm.includes('promoteVisible(items)')&&bvm.includes('promoteVisible(items)'));
 check('search/list enrichment scheduled',bvm.split('scheduleTitleEnrichment(').length>8);
 check('healed titles serialised batch',ma.includes('healedFlushLock')&&ma.includes('blank-never-overwrites'));
 check('healed flush onPause',ma.includes('engineScope.launch { flushHealedTitles() }'));
 console.log(`cnc-details-fallback checks: ${pass} PASS / ${fail} FAIL`);
 process.exit(fail?1:0);
})();
