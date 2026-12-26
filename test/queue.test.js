'use strict';
const test = require('node:test');
const assert = require('node:assert');
const fs = require('fs');
const os = require('os');
const path = require('path');
const Q = require('../lib/queue');

let dir; let started; let busy; let open;
test.beforeEach(() => {
  dir = fs.mkdtempSync(path.join(os.tmpdir(), 'recode-queue-')); started = []; busy = new Set(); open = new Set();
  Q._reset();
  Q.configure({ dataDir: dir, isBusy: (id) => busy.has(id), isOpen: (id) => open.has(id), start: async (t) => { started.push(t.text); return { id: 'j' + started.length, sessionId: 'n' }; } });
});
test.afterEach(() => fs.rmSync(dir, { recursive: true, force: true }));
const done = (n, status = 'done') => Q.jobDone({ id: 'j' + n, status, error: status === 'failed' ? 'boom' : null }, 'ok');

test('runs one at a time, in order', async () => {
  Q.add({ text: 'a', cwd: dir }); Q.add({ text: 'b', cwd: dir });
  await Q.tick(); await Q.tick(); assert.deepStrictEqual(started, ['a']);
  done(1); await Q.tick(); assert.deepStrictEqual(started, ['a', 'b']);
});

test('a failure puts the rest on hold until resumed', async () => {
  Q.add({ text: 'a', cwd: dir }); Q.add({ text: 'b', cwd: dir });
  await Q.tick(); done(1, 'failed'); await Q.tick();
  assert.deepStrictEqual(started, ['a']); assert.strictEqual(Q.view().paused, true);
  Q.pause(false); await Q.tick(); assert.deepStrictEqual(started, ['a', 'b']);
});

test('timed tasks wait, and are not run hours late', async () => {
  const at = Date.now() + 3600e3; Q.add({ text: 'later', cwd: dir, when: { kind: 'at', at } });
  await Q.tick(at - 1000); assert.strictEqual(started.length, 0);
  await Q.tick(at + 2 * 3600e3); assert.strictEqual(started.length, 0); assert.strictEqual(Q.view().tasks[0].status, 'missed');
  Q.add({ text: 'on time', cwd: dir, when: { kind: 'at', at } }); await Q.tick(at + 1000); assert.deepStrictEqual(started, ['on time']);
  assert.throws(() => Q.add({ text: 'x', when: { kind: 'at', at: 1000 } }), { status: 400 });
});

test('"after a session" starts once that session is idle', async () => {
  assert.throws(() => Q.add({ text: 'x', when: { kind: 'after', sessionId: 's' } }), { status: 400 });
  busy.add('s'); Q.add({ text: 'x', cwd: dir, when: { kind: 'after', sessionId: 's' } });
  await Q.tick(); assert.strictEqual(started.length, 0);
  busy.clear(); await Q.tick(); assert.deepStrictEqual(started, ['x']);
});

test('never writes to a session that is open in a terminal', async () => {
  open.add('s'); Q.add({ text: 'x', sessionId: 's' });
  await Q.tick(); assert.strictEqual(started.length, 0); assert.match(Q.view().tasks[0].note, /open in a terminal/);
  open.clear(); await Q.tick(); assert.strictEqual(started.length, 1);
});

test('a task cut off by closing ReCode is not run again by itself', async () => {
  Q.add({ text: 'a', cwd: dir }); await Q.tick(); Q._reset(); await Q.tick();
  assert.deepStrictEqual(started, ['a']); assert.strictEqual(Q.view().tasks[0].status, 'interrupted');
});

test('a timed task that came due on time still runs when it had to wait for hours', async () => {
  const at = Date.now() + 3600e3; open.add('s'); Q.add({ text: 'x', sessionId: 's', when: { kind: 'at', at } });
  await Q.tick(at + 1000); assert.strictEqual(started.length, 0);
  open.clear(); await Q.tick(at + 5 * 3600e3); assert.deepStrictEqual(started, ['x']);
});

test('a session that got busy at the last moment makes the task wait, not fail', async () => {
  let no = true;
  Q.configure({ dataDir: dir, isBusy: () => false, isOpen: () => false, start: async (t) => { if (no) throw Object.assign(new Error('in use'), { status: 409 }); started.push(t.text); return { id: 'j1', sessionId: 's' }; } });
  Q.add({ text: 'x', sessionId: 's' }); await Q.tick();
  assert.strictEqual(Q.view().tasks[0].status, 'queued'); assert.strictEqual(Q.view().paused, false);
  no = false; await Q.tick(); assert.deepStrictEqual(started, ['x']);
});
