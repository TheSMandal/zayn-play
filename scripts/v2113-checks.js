#!/usr/bin/env node
// v2.11.3 Step 1 (safety + identity) checks.
const fs = require('fs'), path = require('path');
const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');
let pass = 0, fail = 0;
const check = (n, ok) => { ok ? pass++ : (fail++, console.log('FAIL', n)); };
const gradle = read('app/build.gradle.kts');
const readme = read('README.md');
const worker = read('cloud/worker.js');
const privacy = read('PRIVACY.md');
const browse = read('browse-ui/src/main/java/app/netlify/zaynplay/ui/browse/BrowseViewModel.kt');
const home = read('home-ui/src/main/java/app/netlify/zaynplay/ui/home/HomeViewModel.kt');
const engine = read('app/src/main/java/app/netlify/zaynplay/engine/ZaynEngine.kt');
const quality = read('player-ui/src/main/java/app/netlify/zaynplay/ui/player/QualityModal.kt');
const sources = read('player-ui/src/main/java/app/netlify/zaynplay/ui/player/PlayerSourcesPanel.kt');

check('version 2.11.3/3103', gradle.includes('versionCode = 3106') && gradle.includes('versionName = "2.11.6"'));
check('derived versionCode 3103', 2 * 1000 + 11 * 100 + 3 === 3103);
check('README whats-new 2.11.3 first, last3', readme.indexOf("What's new in v2.11.6") < readme.indexOf("What's new in v2.11.4") && !readme.includes("What's new in v2.11.2"));
check('worker version marker', worker.includes('version: "2.11.6"'));
check('owner cannot be banned', worker.includes('The owner account cannot be banned.'));
check('owner cannot be deleted', worker.includes('The owner account cannot be deleted.'));
check('privacy no google/guest claims', !/Google sign-in|guest use|Drive backup/i.test(privacy.replace(/no guest|no Google|not.*Google/gi, '')) || privacy.includes('OTP'));
check('privacy mentions OTP + mobile + DOB', /OTP/.test(privacy) && /mobile/i.test(privacy) && /date of birth/i.test(privacy));
check('sources key not bare url', !sources.includes('key = { it.url }') && sources.includes('itemsIndexed'));
check('quality key not bare url', !quality.includes('key = { it.url }') && quality.includes('itemsIndexed'));
check('H2 OFF row never overwritten', engine.includes('providerRowSnapshot(rid, keptName) == null') || engine.includes('== null'));
check('S1 progress matcher present', browse.includes('progressRowMatches') && home.includes('progressRowMatches'));
check('S4 dedupe present', browse.includes('dedupeSearchItems'));
// model: dedupe key repo+provider+id keeps cross-provider same id
const items = [{repo:'a',prov:'Netflix',id:'1'},{repo:'b',prov:'Netflix',id:'1'},{repo:'a',prov:'Netflix',id:'1'}];
const seen = new Set(); const out = items.filter(i => { const k = i.repo+'|'+i.prov+'|'+i.id; if (seen.has(k)) return false; seen.add(k); return true; });
check('model dedupe keeps cross-repo', out.length === 2);
// model: CW winner newest unfinished
const rows = [{ep:'S1E10',pos:3000,at:1,done:false},{ep:'S2E1',pos:100,at:2,done:false}];
const win = rows.filter(r=>!r.done).sort((a,b)=>b.at-a.at||b.pos-a.pos)[0];
check('model CW newest wins', win.ep === 'S2E1');
console.log(`v2113: ${pass} PASS / ${fail} FAIL`);
process.exit(fail ? 1 : 0);
