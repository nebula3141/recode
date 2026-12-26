'use strict';
const test = require('node:test');
const assert = require('node:assert');
const fs = require('fs');
const os = require('os');
const path = require('path');
const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'recode-store-')); process.env.LAUNCHER_DATA_DIR = dir;
const store = require('../lib/store');
test.after(() => fs.rmSync(dir, { recursive: true, force: true }));

test('numbers out of range are ignored', () => {
  const { remotePort, gapMinutes } = store.load().settings;
  for (const v of [NaN, 0, 80, 70000, 5000.5]) assert.strictEqual(store.updateSettings({ remotePort: v }).remotePort, remotePort);
  assert.strictEqual(store.updateSettings({ gapMinutes: 0 }).gapMinutes, gapMinutes);
  assert.strictEqual(store.updateSettings({ remotePort: 50000 }).remotePort, 50000);
});

test('the last change is the one on disk when the app closes', async () => {
  store.updateSettings({ gapMinutes: 11 }); await new Promise((r) => setTimeout(r, 205));
  store.updateSettings({ gapMinutes: 12 }); store.saveNow();
  await new Promise((r) => setTimeout(r, 400));
  const f = fs.readdirSync(dir).filter((x) => x.endsWith('.json')); assert.strictEqual(f.length, 1);
  assert.strictEqual(JSON.parse(fs.readFileSync(path.join(dir, f[0]), 'utf8')).settings.gapMinutes, 12);
});

test('what one device changes, the others are told to load again', () => {
  const steps = [() => store.updateSessionMeta('abc', { pinned: true }), () => store.savePreset({ id: 'p1', label: 'x', opts: {} }), () => store.deletePreset('p1'), () => store.updateSettings({ theme: 'dark' }), () => store.dismissRecovery(['k'])];
  for (const f of steps) { const before = store.rev(); f(); assert.ok(store.rev() > before, String(f)); }
});
