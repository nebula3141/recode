'use strict';
// Builds the release artifacts into release/<version>/:
//   ReCode-Setup-<version>.exe     per-user installer (Start menu + Desktop shortcuts, uninstaller)
//   ReCode-<version>-win-x64.zip   portable build, used by install.ps1
//   install.ps1 / uninstall.ps1    one-command install from GitHub Releases
//   ReCode-<version>-android.apk   the Android app, signed with android/keystore.properties
//   SHA256SUMS.txt                 checksums for everything above
// Usage: npm run release            (--no-android to skip the APK; needs JDK 17+ via JAVA_HOME)
const { execFileSync } = require('child_process');
const crypto = require('crypto');
const fs = require('fs');
const path = require('path');

const ROOT = path.join(__dirname, '..');
const { version } = require(path.join(ROOT, 'package.json'));
const OUT = path.join(ROOT, 'release', version);
const run = (cmd, args, shell = false) => execFileSync(cmd, args, { cwd: ROOT, stdio: 'inherit', shell });

console.log(`Building ReCode ${version}`);
run(require('electron'), [path.join('scripts', 'make-icon.js')]);
fs.rmSync(OUT, { recursive: true, force: true });
// electron-builder trims package.json for the packaged app; never let that reach the source file.
const PKG = path.join(ROOT, 'package.json');
const pkg = fs.readFileSync(PKG);
try { run('npx', ['electron-builder', '--win', '--x64', '--publish', 'never'], process.platform === 'win32'); } // npx is a .cmd shim
finally { if (!fs.readFileSync(PKG).equals(pkg)) { fs.rmSync(PKG); fs.writeFileSync(PKG, pkg); console.warn('The build changed package.json; put it back.'); } }

for (const f of ['install.ps1', 'uninstall.ps1']) fs.copyFileSync(path.join(ROOT, f), path.join(OUT, f));

if (!process.argv.includes('--no-android')) {
  const AND = path.join(ROOT, 'android');
  if (!fs.existsSync(path.join(AND, 'keystore.properties'))) {
    console.error('\nandroid/keystore.properties is missing, so the APK cannot be signed (see android/README.md). Use --no-android to skip it.');
    process.exit(1);
  }
  const apk = path.join(AND, 'app', 'build', 'outputs', 'apk', 'release', 'app-release.apk');
  fs.rmSync(apk, { force: true });
  const gradlew = `"${path.join(AND, process.platform === 'win32' ? 'gradlew.bat' : 'gradlew')}"`; // full path: cmd may not search the current folder
  execFileSync(gradlew, ['assembleRelease', '--console=plain'], { cwd: AND, stdio: 'inherit', shell: process.platform === 'win32' });
  if (!fs.existsSync(apk)) { console.error('The Android build did not produce a signed app-release.apk.'); process.exit(1); }
  fs.copyFileSync(apk, path.join(OUT, `ReCode-${version}-android.apk`));
}

const assets = fs.readdirSync(OUT).filter((f) => /\.(exe|zip|ps1|apk)$/.test(f)).sort();
const sums = assets.map((f) => `${crypto.createHash('sha256').update(fs.readFileSync(path.join(OUT, f))).digest('hex')}  ${f}`);
fs.writeFileSync(path.join(OUT, 'SHA256SUMS.txt'), sums.join('\n') + '\n');

console.log(`\nRelease files in ${OUT}:`);
for (const f of [...assets, 'SHA256SUMS.txt']) console.log(`  ${f}  (${(fs.statSync(path.join(OUT, f)).size / 1048576).toFixed(1)} MB)`);
