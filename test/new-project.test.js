'use strict';
const test = require('node:test');
const assert = require('node:assert');
const fs = require('fs');
const os = require('os');
const path = require('path');
const dir = fs.realpathSync(fs.mkdtempSync(path.join(os.tmpdir(), 'recode-newproj-')));
process.env.LAUNCHER_DATA_DIR = path.join(dir, 'data'); process.env.CLAUDE_CONFIG_DIR = path.join(dir, 'cfg');
const base = path.join(dir, 'Proj'); fs.mkdirSync(base); fs.mkdirSync(path.join(dir, 'cfg', 'projects'), { recursive: true });
const service = require('../lib/service');
const store = require('../lib/store');
const R = require('../lib/remote');
test.after(() => { store.saveNow(); fs.rmSync(dir, { recursive: true, force: true }); setTimeout(() => process.exit(), 200).unref(); });
const make = (name, parent) => service.handle('POST', '/api/projects', {}, { name, parent }, { remote: true });
const list = (p) => service.handle('GET', '/api/folders', { path: p }, {}, { remote: true });
const tree = () => fs.readdirSync(dir).sort().join() + '|' + fs.readdirSync(base).sort().join();

test('nothing is made until a projects folder is chosen on the PC', async () => {
  const before = tree();
  await assert.rejects(make('app'), /Choose your projects folder/); assert.strictEqual(tree(), before);
});

test('the projects folder must be a real, full path', async () => {
  for (const d of ['Proj', '..\\x', '\\Proj', path.join(dir, 'missing')]) await assert.rejects(service.handle('POST', '/api/settings', {}, { projectsDir: d }), { status: 400 }, d);
  await service.handle('POST', '/api/settings', {}, { projectsDir: base }); assert.strictEqual(store.load().settings.projectsDir, base);
});

test('names that would leave the folder, or that Windows treats specially, are refused', async () => {
  const before = tree();
  const bad = ['', '  ', '.', '..', '../x', '..\\x', 'a/b', 'a\\b', 'C:\\x', 'C:x', '\\\\srv\\share', '/x', 'x:stream', 'CON', 'nul.txt', 'com1', 'LPT¹', 'x.', '.git', '-rf', '~', 'a\u0000b', 'a\u202eb', 'a*', '%'.repeat(81), null, 5, ['x'], {}];
  for (const n of bad) await assert.rejects(make(n), { status: 400 }, JSON.stringify(n));
  assert.strictEqual(tree(), before);
});

test('a new project is one folder, directly inside, listed and ready to use', async () => {
  const r = await make('  My new app ');
  assert.strictEqual(r.path, path.join(base, 'My new app')); assert.ok(fs.statSync(r.path).isDirectory());
  await assert.rejects(make('my NEW app'), { status: 409 });
  const p = (await service.handle('GET', '/api/state')).projects.find((x) => x.path === r.path);
  assert.ok(p && p.exists && p.created);
  fs.mkdirSync(path.join(base, 'Other')); // not made by ReCode: Claude Code's trust question still applies
  const t = (cwd) => service.handle('POST', '/api/queue', {}, { text: 'x', cwd, when: { kind: 'at', at: Date.now() + 9e6 } });
  await assert.rejects(t(path.join(base, 'Other')), /hasn't been used in this folder/);
  await t(r.path);
});

test('subfolders can be browsed, and new projects made in them', async () => {
  fs.mkdirSync(path.join(base, 'Work', 'Apps'), { recursive: true }); fs.mkdirSync(path.join(base, 'Work', '.git')); fs.mkdirSync(path.join(base, 'Work', 'node_modules')); fs.writeFileSync(path.join(base, 'Work', 'file.txt'), '');
  const top = await list(''); assert.strictEqual(top.full, base); assert.deepStrictEqual(top.items.map((x) => x.name), ['My new app', 'Other', 'Work']); assert.strictEqual(top.items[2].git, true);
  assert.deepStrictEqual((await list('Work')).items.map((x) => x.name), ['Apps']);
  const r = await make('Deep one', 'Work/Apps'); assert.strictEqual(r.path, path.join(base, 'Work', 'Apps', 'Deep one'));
  const d = await list('Work/Apps/Deep one'); assert.deepStrictEqual([d.known, d.items], [true, []]); assert.strictEqual((await list('Other')).known, false);
});

test('no place outside the projects folder can be listed or written to', async () => {
  fs.mkdirSync(path.join(dir, 'secret', 'inner'), { recursive: true }); fs.mkdirSync(path.join(dir, 'Proj2'));
  fs.symlinkSync(path.join(dir, 'secret'), path.join(base, 'link'), 'junction');
  assert.ok(!(await list('')).items.some((x) => x.name === 'link'));
  const bad = ['..', '../secret', '..\\secret', 'Work/../../secret', '.. /secret', '.../x', './Work', 'C:', 'C:\\', 'C:/Windows', dir, 'link', 'link/inner', 'Work/.git', 'Work/node_modules', 'missing', 'Work\\Apps', 'Work\u0000', ['Work'], { a: 1 }];
  for (const p of bad) { await assert.rejects(list(p), (e) => e.status >= 400 && e.status < 500, 'list ' + JSON.stringify(p)); await assert.rejects(make('x1', p), (e) => e.status >= 400 && e.status < 500, 'make ' + JSON.stringify(p)); }
  assert.deepStrictEqual(fs.readdirSync(path.join(dir, 'secret')), ['inner']); assert.deepStrictEqual(fs.readdirSync(path.join(dir, 'Proj2')), []); assert.ok(!fs.existsSync(path.join(dir, 'x1')));
});

test('a project removed and made again is there at once', async () => {
  const r = await make('Again'); fs.rmdirSync(r.path);
  const find = async () => (await service.handle('GET', '/api/state')).projects.find((x) => x.path === r.path);
  await find(); await make('Again'); assert.strictEqual((await find()).exists, true);
});

test('a phone can only send a name, and cannot change the projects folder', () => {
  const s = { remoteApprove: true, remoteElevated: true };
  assert.deepStrictEqual(R.policy('POST', '/api/projects', { name: 'a', path: 'C:\\', base: 'C:\\', projectsDir: 'C:\\' }, s).body, { name: 'a', parent: '' });
  assert.throws(() => R.policy('POST', '/api/projects', { name: ['a'] }, s), { status: 400 });
  assert.throws(() => R.policy('POST', '/api/settings', { projectsDir: 'C:\\' }, s), { status: 403 });
});
