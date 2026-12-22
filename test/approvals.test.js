'use strict';
const test = require('node:test');
const assert = require('node:assert');
const fs = require('fs');
const os = require('os');
const path = require('path');
const A = require('../lib/approvals');

const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'recode-approvals-'));
let hook;
const ask = (tool_name, tool_input, { auth, headers, session = 's1' } = {}) => fetch(hook.url, {
  method: 'POST', headers: { authorization: auth || hook.headers.Authorization, ...headers },
  body: JSON.stringify({ session_id: session, cwd: dir, tool_name, tool_input }),
}).then(async (r) => { const t = await r.text(); return { status: r.status, decision: t ? JSON.parse(t).hookSpecificOutput.decision : null }; });
const pending = async () => { for (let i = 0; i < 200; i++) { const a = A.list()[0]; if (a) return A.get(a.id); await new Promise((r) => setTimeout(r, 10)); } throw new Error('no request arrived'); };

test.before(async () => {
  A.configure({ dataDir: dir, accepts: (id) => id !== 'other', onChange: () => {} });
  const s = JSON.parse(fs.readFileSync(await A.ensure(), 'utf8'));
  hook = s.hooks.PermissionRequest[0].hooks[0];
});
test.after(() => { A.stop(); fs.rmSync(dir, { recursive: true, force: true }); });

test('the hook server is loopback only and needs its secret', async () => {
  assert.strictEqual(new URL(hook.url).hostname, '127.0.0.1');
  assert.strictEqual((await ask('Bash', { command: 'x' }, { auth: 'Bearer nope' })).status, 403);
  assert.strictEqual((await ask('Bash', { command: 'x' }, { headers: { origin: 'https://example.com' } })).status, 403);
  assert.strictEqual(A.list().length, 0);
});

test('sessions ReCode does not hold get no decision', async () => {
  assert.deepStrictEqual(await ask('Bash', { command: 'x' }, { session: 'other' }), { status: 200, decision: null });
});

test('allow works once and never carries rule changes', async () => {
  const r = ask('Bash', { command: 'npm test' }); const a = await pending();
  assert.strictEqual(a.summary, 'npm test');
  A.answer(a.id, { decision: 'allow' });
  assert.deepStrictEqual((await r).decision, { behavior: 'allow' });
  assert.throws(() => A.answer(a.id, { decision: 'allow' }), { status: 410 });
});

test('a phone must answer the request it was shown', async () => {
  const r = ask('Bash', { command: 'npm test' }); const a = await pending();
  assert.throws(() => A.answer(a.id, { decision: 'allow', digest: 'x' }, 'phone'), { status: 409 });
  A.answer(a.id, { decision: 'deny', message: 'not now', digest: a.digest }, 'phone');
  const d = (await r).decision;
  assert.strictEqual(d.behavior, 'deny'); assert.match(d.message, /not now/);
});

test('hidden characters are shown, and unknown fields stay visible', async () => {
  const r = ask('Bash', { command: 'echo \u202Eabc', run_in_background: true }); const a = await pending();
  assert.strictEqual(a.hidden, 1);
  assert.match(a.parts[0].text, /U\+202E/);
  assert.ok(a.parts.some((p) => /run_in_background/.test(p.text)));
  A.answer(a.id, { decision: 'deny' }); await r;
});

test('a request too long to show cannot be allowed from a phone', async () => {
  const r = ask('Bash', { command: 'x'.repeat(300 * 1024) }); const a = await pending();
  assert.strictEqual(a.truncated, true);
  assert.throws(() => A.answer(a.id, { decision: 'allow', digest: a.digest }, 'phone'), { status: 403 });
  A.answer(a.id, { decision: 'deny' }); await r;
});

test('questions need every answer', async () => {
  const questions = [{ question: 'A?', options: [{ label: 'x' }] }, { question: 'B?', options: [] }];
  const r = ask('AskUserQuestion', { questions }); const a = await pending();
  assert.throws(() => A.answer(a.id, { decision: 'allow', answers: { 'A?': 'x' } }), { status: 400 });
  A.answer(a.id, { decision: 'allow', answers: { 'A?': 'x', 'B?': 'own words' } });
  assert.deepStrictEqual((await r).decision.updatedInput.answers, { 'A?': 'x', 'B?': 'own words' });
});

test('a request answered with the keyboard is dropped without a decision', async () => {
  const r = ask('Bash', { command: 'x' }); await pending();
  A.retire([{ sessionId: 's1', status: 'waiting', updatedAt: 1 }]);
  assert.strictEqual(A.list().length, 1);
  A.retire([{ sessionId: 's1', status: 'busy', updatedAt: 2 }]);
  assert.strictEqual((await r).decision, null);
});
