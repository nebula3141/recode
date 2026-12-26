'use strict';
// A real phone server on this PC's loopback address, driven the way the Android app does.
process.env.RECODE_REMOTE_LOOPBACK = '1';
const test = require('node:test');
const assert = require('node:assert');
const crypto = require('crypto');
const fs = require('fs');
const https = require('https');
const net = require('net');
const os = require('os');
const path = require('path');
const R = require('../lib/remote');

const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'recode-phone-'));
const settings = { remoteEnabled: true, remoteLan: true, remoteTailscale: false, remoteElevated: false, remoteApprove: false };
const calls = []; let token; let stream;
const REQUEST = { id: 'a1', summary: 'SECRET-COMMAND' };

function call(method, p, body, extra = {}) {
  return new Promise((resolve, reject) => {
    const r = https.request({ host: '127.0.0.1', port: settings.remotePort, path: p, method, rejectUnauthorized: false, headers: { 'content-type': 'application/json', ...(token ? { authorization: 'Bearer ' + token } : {}), ...extra } }, (res) => {
      if (p.includes('events')) return resolve(res);
      let d = ''; res.on('data', (x) => { d += x; }); res.on('end', () => resolve({ status: res.statusCode, body: d ? JSON.parse(d) : null }));
    });
    r.on('error', reject); r.end(body ? JSON.stringify(body) : undefined);
  });
}
const seen = () => { let all = ''; stream.on('data', (x) => { all += x; }); return async (re) => { for (let i = 0; i < 200; i++) { if (re.test(all)) { const t = all; all = ''; return t; } await new Promise((r) => setTimeout(r, 10)); } throw new Error(`never sent ${re}: ${all.slice(-300)}`); }; };

test.before(async () => {
  settings.remotePort = await new Promise((r) => { const s = net.createServer().listen(0, '127.0.0.1', () => { const { port } = s.address(); s.close(() => r(port)); }); });
  R.configure({ dataDir: dir, settings: () => settings, appVersion: 'test', handle: async (m, p, q, b) => { calls.push(p); return p.startsWith('/api/approvals/') ? { ...REQUEST, tool: 'Bash' } : { ok: true, b }; } });
  R.apply(settings); await new Promise((r) => setTimeout(r, 300));
  const code = new URL(R.startPairing().link).searchParams.get('c');
  const r = await call('POST', '/remote/v1/pair', { code, name: 'Test' });
  assert.strictEqual(r.status, 200, JSON.stringify(r.body)); token = `${r.body.deviceId}.${r.body.token}`;
});
test.after(() => { if (stream) stream.destroy(); R.stop(); fs.rmSync(dir, { recursive: true, force: true }); setTimeout(() => process.exit(), 200).unref(); });

test('with the setting off, phones cannot reply, queue or answer', async () => {
  calls.length = 0;
  for (const [m, p] of [['POST', '/api/jobs'], ['POST', '/api/queue'], ['POST', '/api/approvals/a1'], ['GET', '/api/approvals/a1']]) {
    const r = await call(m, p, m === 'POST' ? { text: 'x', cwd: dir, decision: 'deny' } : null);
    assert.strictEqual(r.status, 403, `${m} ${p}`);
  }
  assert.deepStrictEqual(calls, []);
});

test('phones cannot change settings', async () => { assert.ok((await call('POST', '/api/settings', { remoteApprove: true })).status >= 403); });

test('requests reach phones only while the setting is on, even ones cached before', async () => {
  stream = await call('GET', '/remote/v1/events'); const sent = seen();
  const update = { update: true, rev: 1, attention: [{ kind: 'waiting', sessionId: 's', approval: REQUEST }], approvals: [REQUEST], live: [], jobs: [], queue: null };
  R.broadcast(update);
  assert.ok(!/SECRET-COMMAND/.test(await sent(/"rev":1/)));
  settings.remoteApprove = true; R.apply(settings); assert.match(await sent(/"approve":true/), /SECRET-COMMAND/);
  settings.remoteApprove = false; R.apply(settings); assert.ok(!/SECRET-COMMAND/.test(await sent(/"approve":false/)));
});

test('allowing needs the signature of the phone key', async () => {
  settings.remoteApprove = true; calls.length = 0;
  const r = await call('POST', '/api/approvals/a1', { decision: 'allow', digest: 'd', signature: crypto.randomBytes(70).toString('base64') });
  assert.strictEqual(r.status, 403);
});

test('launch options cannot smuggle flags or skip permissions', () => {
  assert.throws(() => R.cleanLaunch({ prompt: '--dangerously-skip-permissions' }, settings), { status: 400 });
  assert.throws(() => R.cleanLaunch({ extraArgs: '--x' }, settings), { status: 403 });
  assert.throws(() => R.cleanLaunch({ permissionMode: 'bypassPermissions' }, settings), { status: 403 });
});

test('a request sent twice over a shaky connection is done once', async () => {
  const n = () => calls.filter((c) => c === '/api/launch').length; const before = n();
  const body = { mode: 'new', cwd: process.cwd(), restart: true, copy: true };
  const [a, b] = await Promise.all([call('POST', '/api/launch', body, { 'x-recode-request': 'same-request-1' }), call('POST', '/api/launch', body, { 'x-recode-request': 'same-request-1' })]);
  assert.strictEqual(a.status, 200); assert.deepStrictEqual(a.body, b.body); assert.strictEqual(n(), before + 1);
  assert.strictEqual(a.body.data.b.restart, true); assert.ok(!('copy' in a.body.data.b)); // a second copy can't be asked for from a phone
  await call('POST', '/api/launch', body, { 'x-recode-request': 'another-request' }); assert.strictEqual(n(), before + 2);
});

test('a removed phone that keeps calling does not lock out a new one', async () => {
  const old = token; R.revoke(old.split('.')[0]);
  for (let i = 0; i < 30; i++) assert.strictEqual((await call('GET', '/api/state')).status, 401);
  token = null; const code = new URL(R.startPairing().link).searchParams.get('c');
  const r = await call('POST', '/remote/v1/pair', { code, name: 'New' }); assert.strictEqual(r.status, 200, JSON.stringify(r.body));
});
