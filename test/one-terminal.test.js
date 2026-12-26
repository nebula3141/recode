'use strict';
// A session is never opened in a second terminal by accident. The terminal and the process
// list are stand-ins; everything between them is the real service.
const test = require('node:test');
const assert = require('node:assert');
const fs = require('fs');
const os = require('os');
const path = require('path');
const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'recode-one-'));
process.env.CLAUDE_CONFIG_DIR = path.join(dir, '.claude'); process.env.LAUNCHER_DATA_DIR = path.join(dir, 'data');
const A = '11111111-1111-4111-8111-111111111111'; const B = '22222222-2222-4222-8222-222222222222';
const cwd = path.join(dir, 'app'); fs.mkdirSync(cwd);
const pdir = path.join(dir, '.claude', 'projects', 'app'); fs.mkdirSync(pdir, { recursive: true });
const line = (id, o) => JSON.stringify({ sessionId: id, cwd, uuid: Math.random().toString(36), timestamp: new Date().toISOString(), ...o });
const msg = (id, at) => line(id, { type: 'user', timestamp: at, message: { role: 'user', content: 'hello' } });
fs.writeFileSync(path.join(pdir, A + '.jsonl'), [msg(A, '2026-12-01T10:00:00Z'), line(A, { type: 'bridge-session', bridgeSessionId: 'cse_oldold' }), line(A, { type: 'bridge-session', bridgeSessionId: 'cse_newnew' })].join('\n') + '\n');
fs.writeFileSync(path.join(pdir, B + '.jsonl'), msg(B, '2026-12-02T10:00:00Z') + '\n');

const launcher = require('../lib/launch'); const live = require('../lib/live');
let open = []; let launched = []; let stopped = [];
launcher.launch = async (o) => { launched.push(o); await new Promise((r) => setTimeout(r, 30)); return { how: 'wt-tab', args: [] }; };
launcher.stopProcess = async (pid) => { stopped.push(pid); open = open.filter((l) => l.pid !== pid && !(l.extra || []).includes(pid)); };
launcher.ownShells = async (pids) => (pids.includes(8) ? [99] : []);
live.liveSessions = async () => open;
const service = require('../lib/service');
const resume = (id, more = {}, hooks = { remote: true }) => service.handle('POST', '/api/launch', {}, { mode: 'resume', sessionId: id, cwd, ...more }, hooks);
test.before(() => service.init());
test.beforeEach(() => { launched = []; stopped = []; });
test.after(() => { service.shutdown(); setTimeout(() => { fs.rmSync(dir, { recursive: true, force: true }); process.exit(); }, 100).unref(); });

test('five quick taps open one terminal', async () => {
  const r = await Promise.all([1, 2, 3, 4, 5].map(() => resume(A)));
  assert.strictEqual(launched.length, 1); assert.deepStrictEqual(r.map((x) => x.already), [undefined, 'starting', 'starting', 'starting', 'starting']);
});
test('an open session is not opened again, also through "continue"', async () => {
  open = [{ pid: 10, sessionId: A, cwd, status: 'idle' }, { pid: 11, sessionId: B, cwd, status: 'idle' }];
  assert.strictEqual((await resume(A)).already, 'running');
  const c = await service.handle('POST', '/api/launch', {}, { mode: 'continue', cwd }, { remote: true });
  assert.strictEqual(c.already, 'running'); assert.strictEqual(c.sessionId, B); assert.strictEqual(launched.length, 0);
});
test('restart closes every copy first, then opens one', async () => {
  open = [{ pid: 10, extra: [7, 8], sessionId: A, cwd, status: 'idle' }];
  const r = await resume(A, { restart: true });
  assert.deepStrictEqual(stopped, [10, 7, 8, 99]); assert.strictEqual(launched.length, 1); assert.strictEqual(r.already, undefined);
});
test('new sessions and forks still open every time; a second copy only when asked on the PC', async () => {
  open = [{ pid: 10, sessionId: A, cwd, status: 'idle' }];
  await service.handle('POST', '/api/launch', {}, { mode: 'new', cwd }, {}); await service.handle('POST', '/api/launch', {}, { mode: 'fork', sessionId: A, cwd }, {});
  await resume(A, { copy: true }, {}); assert.strictEqual(launched.length, 3);
});
test('no background reply into a session whose terminal is still starting', async () => {
  open = []; await resume(B); await assert.rejects(service.handle('POST', '/api/jobs', {}, { sessionId: B, text: 'hi' }, {}), /open in a terminal/);
});
test('the newest Remote Control link is used', async () => {
  const s = await service.handle('GET', '/api/state', {}, {}, {});
  assert.strictEqual(s.sessions.find((x) => x.id === A).remoteUrl, 'https://claude.ai/code/session_newnew');
});
test('stopping a session on purpose does not list it as interrupted', async () => {
  const startedAt = Date.now() - 5000; const l = { pid: 31, sessionId: B, cwd, status: 'busy', startedAt, updatedAt: Date.now() };
  open = [l]; service.startTicker(() => {}, 100);
  await new Promise((r) => setTimeout(r, 400));
  await service.handle('POST', '/api/stop', {}, { pid: 31 }, {});
  await new Promise((r) => setTimeout(r, 400));
  const s = await service.handle('GET', '/api/state', {}, {}, {}); service.stopTicker();
  assert.deepStrictEqual(s.recovery.filter((x) => x.sessionId === B), []);
});
