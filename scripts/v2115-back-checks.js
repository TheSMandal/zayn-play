#!/usr/bin/env node
const fs=require('fs'),path=require('path');const root=path.join(__dirname,'..');
const read=p=>fs.readFileSync(path.join(root,p),'utf8');let pass=0,fail=0;
const check=(n,ok)=>{ok?pass++:(fail++,console.log('FAIL',n));};
const main=read('app/src/main/java/app/netlify/zaynplay/MainActivity.kt');
const player=read('player-ui/src/main/java/app/netlify/zaynplay/ui/player/PlayerRuntime.kt');
check('callback never disabled',!main.includes('isEnabled = false'));
check('exit via finish direct',(main.match(/finish\(\)/g)||[]).length>=5);
check('cooldown 1200',main.includes('lastModuleChangeAtMs < 1200L'));
check('single settle replay',main.includes('backSettlePending'));
check('player locked back unlocks',player.includes('playerControlsLocked -> { playerControlsLocked = false; true }'));
check('version 2.11.6/3106',read('app/build.gradle.kts').includes('versionCode = 3106'));
// model: root->home, rapid backs within cooldown swallowed, arm only after
function sim(times){let state='root',arm=0,change=0,out=[];for(const t of times){
 if(state==='root'){state='home';change=t;out.push('home');}
 else if(t-change<1200)out.push('swallow');
 else if(arm&&t-arm<2000){out.push('exit');state='gone';}
 else{arm=t;out.push('arm');}}return out;}
check('model rapid triple no exit',JSON.stringify(sim([0,200,400]))===JSON.stringify(['home','swallow','swallow']));
check('model deliberate double exits',sim([0,1500,2000]).includes('exit'));
console.log(`v2115-back: ${pass} PASS / ${fail} FAIL`);process.exit(fail?1:0);
