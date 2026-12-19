#!/usr/bin/env node
// (v2.9.0) Generate the release update.json the app reads instead
// of the GitHub REST API. See docs/updater-manifest.md.
//
// Usage:
//   node scripts/generate-update-manifest.js \
//     --version 2.9.0 --version-code 2900 \
//     --changelog-file release-notes.md \
//     --out update.json \
//     ZaynPlay-2.9.0-arm64-v8a.apk ZaynPlay-2.9.0-armeabi-v7a.apk \
//     ZaynPlay-2.9.0-x86_64.apk ZaynPlay-2.9.0-x86.apk \
//     ZaynPlay-2.9.0-universal.apk
//
// Exactly the five release APKs, exact names; size + SHA-256 are
// computed from the files themselves. Any mismatch fails loudly
// and writes nothing.
const fs = require('fs');
const path = require('path');
const crypto = require('crypto');

const PACKAGE_NAME = 'app.netlify.zaynplay';
const REPO = 'TheSMandal/zayn-play';
const ABIS = ['arm64-v8a', 'armeabi-v7a', 'x86_64', 'x86', 'universal'];

function derivedVersionCode(version) {
  const m = /^(\d+)\.(\d+)\.(\d+)$/.exec(version || '');
  if (!m) return null;
  return Number(m[1]) * 1000 + Number(m[2]) * 100 + Number(m[3]);
}

function sha256File(file) {
  return crypto.createHash('sha256').update(fs.readFileSync(file)).digest('hex');
}

// Pure builder (fixture-testable): entries are
// { abi, name, size, sha256 } in any order.
function buildManifest({ version, versionCode, changelog, entries }) {
  const derived = derivedVersionCode(version);
  if (derived === null) throw new Error(`bad version: ${version}`);
  if (versionCode !== derived) {
    throw new Error(
      `versionCode ${versionCode} does not match derived ${derived} for ${version}`);
  }
  if (typeof changelog !== 'string' || changelog.length > 20000) {
    throw new Error('changelog missing or over 20000 chars');
  }
  if (!Array.isArray(entries) || entries.length !== ABIS.length) {
    throw new Error(`expected exactly ${ABIS.length} APK entries`);
  }
  const byAbi = new Map();
  for (const entry of entries) {
    if (!ABIS.includes(entry.abi) || byAbi.has(entry.abi)) {
      throw new Error(`bad or duplicate abi: ${entry.abi}`);
    }
    const expectedName = `ZaynPlay-${version}-${entry.abi}.apk`;
    if (entry.name !== expectedName) {
      throw new Error(`asset name ${entry.name} != ${expectedName}`);
    }
    if (!Number.isInteger(entry.size) || entry.size <= 0) {
      throw new Error(`bad size for ${entry.name}`);
    }
    if (!/^[0-9a-f]{64}$/.test(entry.sha256 || '')) {
      throw new Error(`bad sha256 for ${entry.name}`);
    }
    byAbi.set(entry.abi, entry);
  }
  return {
    schemaVersion: 1,
    packageName: PACKAGE_NAME,
    tag: `v${version}`,
    version,
    versionCode,
    changelog,
    assets: ABIS.map((abi) => {
      const entry = byAbi.get(abi);
      return {
        abi,
        name: entry.name,
        url: `https://github.com/${REPO}/releases/download/v${version}/${entry.name}`,
        size: entry.size,
        sha256: entry.sha256,
      };
    }),
  };
}

function entriesFromFiles(version, files) {
  return files.map((file) => {
    const name = path.basename(file);
    const abi = ABIS.find((a) => name === `ZaynPlay-${version}-${a}.apk`);
    if (!abi) {
      throw new Error(
        `unexpected APK name ${name} (want ZaynPlay-${version}-<abi>.apk)`);
    }
    const stat = fs.statSync(file);
    if (!stat.isFile() || stat.size <= 0) throw new Error(`bad APK file ${file}`);
    return { abi, name, size: stat.size, sha256: sha256File(file) };
  });
}

function parseArgs(argv) {
  const opts = { files: [] };
  for (let i = 0; i < argv.length; i++) {
    const arg = argv[i];
    if (arg === '--version') opts.version = argv[++i];
    else if (arg === '--version-code') opts.versionCode = Number(argv[++i]);
    else if (arg === '--changelog-file') opts.changelogFile = argv[++i];
    else if (arg === '--out') opts.out = argv[++i];
    else if (arg.startsWith('--')) throw new Error(`unknown option ${arg}`);
    else opts.files.push(arg);
  }
  if (!opts.version || !opts.versionCode || !opts.changelogFile || !opts.out) {
    throw new Error(
      'usage: generate-update-manifest.js --version X.Y.Z ' +
      '--version-code N --changelog-file notes.md --out update.json <5 APKs>');
  }
  return opts;
}

function main(argv) {
  const opts = parseArgs(argv);
  const changelog = fs.readFileSync(opts.changelogFile, 'utf8').trim();
  const manifest = buildManifest({
    version: opts.version,
    versionCode: opts.versionCode,
    changelog,
    entries: entriesFromFiles(opts.version, opts.files),
  });
  fs.writeFileSync(opts.out, JSON.stringify(manifest, null, 2) + '\n');
  console.log(
    `update.json written: v${manifest.version} (${manifest.versionCode}), ` +
    `${manifest.assets.length} assets -> ${opts.out}`);
}

if (require.main === module) {
  try {
    main(process.argv.slice(2));
  } catch (e) {
    console.error(`generate-update-manifest: ${e.message}`);
    process.exit(1);
  }
}

module.exports = { buildManifest, derivedVersionCode, entriesFromFiles, ABIS };
