// v2.9.6 strict 11-language coverage: generated table completeness +
// hardcoded-English leak scan over UI sources.
const fs = require('fs');
const path = require('path');
const root = path.join(__dirname, '..');
let pass = 0, fail = 0;
function check(name, ok, extra) {
  if (ok) { pass++; } else { fail++; console.log('FAIL', name, extra || ''); }
}
const table = fs.readFileSync(path.join(root,
  'home-ui/src/main/java/app/netlify/zaynplay/ui/home/ZaynI18nTable.kt'), 'utf8');
const rows = table.match(/^\s+".*" to arrayOf\(/gm) || [];
check('table rows >= 800', rows.length >= 800, rows.length);
const rowLines = table.split('\n').filter(l => l.includes(' to arrayOf('));
let badRows = 0, emptyVals = 0;
for (const line of rowLines) {
  const vals = line.match(/"(?:[^"\\]|\\.)*"/g) || [];
  if (vals.length !== 11) badRows++;
  for (const v of vals.slice(1)) if (v === '""') emptyVals++;
}
check('every row has en + 10 languages', badRows === 0, badRows);
check('no empty translation', emptyVals === 0, emptyVals);
const i18n = fs.readFileSync(path.join(root,
  'home-ui/src/main/java/app/netlify/zaynplay/ui/home/ZaynI18n.kt'), 'utf8');
check('11 languages listed', ['English','Bengali','Hindi','Marathi','Telugu','Tamil','Gujarati','Urdu','Kannada','Odia','Malayalam'].every(l => i18n.includes('"' + l + '"')));
check('urdu rtl', i18n.includes('isRtl') && i18n.includes('LayoutDirection.Rtl'));
check('system fonts only (no bundled font ref)', !/FontFamily\(Font\(R\.font/.test(i18n));
// Leak scan: hardcoded English in Text()/text=/toast()/showToast() in UI modules.
const allow = [
  /"ZAYN"/, /"PLAY"/, /"Zayn Play/, /"MovieBox/, /"https:/, /"E\$\{/, /"S\$\{/,
  /feedErrorText\("/, /newPlainText\("/, /contentDescription = "Zayn Play logo"/,
  /contentDescription = "Samim Mandal/, /label = "/,
];
const dirs = ['home-ui', 'browse-ui', 'account-ui', 'providers-ui', 'player-ui'];
let leaks = [];
function walk(dir) {
  for (const e of fs.readdirSync(dir, { withFileTypes: true })) {
    const p = path.join(dir, e.name);
    if (e.isDirectory()) walk(p);
    else if (e.name.endsWith('.kt')) {
      const src = fs.readFileSync(p, 'utf8');
      src.split('\n').forEach((line, i) => {
        if (/^\s*\/\//.test(line)) return;
        if (/(Text\(|text = |toast\(|showToast\(|title = |placeholder = \{ Text\()\s*"[A-Za-z]/.test(line)
            && !allow.some(rx => rx.test(line))) {
          leaks.push(`${path.relative(root, p)}:${i + 1}: ${line.trim().slice(0, 110)}`);
        }
      });
    }
  }
}
for (const d of dirs) walk(path.join(root, d, 'src/main/java'));
check('no hardcoded English UI leak', leaks.length === 0, leaks.slice(0, 12).join('\n'));
console.log(`i18n-checks: ${pass} PASS / ${fail} FAIL (rows=${rows.length})`);
process.exit(fail ? 1 : 0);
