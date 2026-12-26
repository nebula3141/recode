'use strict';
const test = require('node:test');
const assert = require('node:assert');
const fs = require('fs');
const os = require('os');
const path = require('path');
const A = require('../lib/approvals');

const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'recode-approvals-'));
let hook;
const ask = (tool_name, tool_input, { auth, headers, session = 's1', more } = {}) => fetch(hook.url, {
  method: 'POST', headers: { authorization: auth || hook.headers.Authorization, ...headers },
  body: JSON.stringify({ session_id: session, cwd: dir, tool_name, tool_input, ...more }),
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
  await later('waiting'); assert.strictEqual(A.list().length, 1);
  await later('busy'); await later('busy'); assert.strictEqual(A.list().length, 1); // the same moment, seen twice
  await later('busy', 1, 3000);
  assert.strictEqual((await r).decision, null); assert.strictEqual(A.list().length, 0);
});

const later = (status, updatedAt = 1, ms = 0) => A.retire([{ sessionId: 's1', status, updatedAt }], undefined, Date.now() + 60000 + ms);
const T = path.join(dir, 't.jsonl');
const log = (f, type, b, at = Date.now()) => { fs.mkdirSync(path.dirname(f), { recursive: true }); fs.appendFileSync(f, JSON.stringify({ timestamp: new Date(at).toISOString(), message: { content: [{ type, ...b }] } }) + '\n'); };

test('requests of subagents stay open however long the session says "busy"', async () => {
  const f = (a) => path.join(dir, 't', 'subagents', `agent-${a}.jsonl`);
  const go = (a) => { log(f(a), 'tool_use', { id: 'u' + a, name: 'Bash', input: { command: a } }); return ask('Bash', { command: a }, { more: { transcript_path: T, agent_id: a } }); };
  const a = go('a1'); await pending(); const b = go('b2'); while (A.list().length < 2) await new Promise((r) => setTimeout(r, 5));
  for (const s of ['busy', 'waiting', 'busy', 'idle', 'busy', 'busy']) await later(s, Math.random());
  assert.strictEqual(A.list().length, 2);
  log(f('a1'), 'tool_result', { tool_use_id: 'ua1' }); await later('busy'); // answered on the PC
  assert.strictEqual((await a).decision, null); assert.deepStrictEqual(A.list().map((x) => x.summary), ['b2']);
  A.answer(A.list()[0].id, { decision: 'allow' }); assert.deepStrictEqual((await b).decision, { behavior: 'allow' });
});

test('a status read before the request, or a new status while waiting, is no answer', async () => {
  const r = ask('Bash', { command: 'y' }); const a = await pending();
  for (const s of ['waiting', 'busy', 'busy']) await A.retire([{ sessionId: 's1', status: s, updatedAt: 1 }], undefined, a.createdAt - 100);
  await later('waiting', 5); await later('waiting', 9); await A.retire([]);
  assert.strictEqual(A.list().length, 1); A.answer(a.id, { decision: 'deny' }); await r;
});

test('an earlier run of the same command does not count as the answer', async () => {
  const input = { command: 'npm test' }; const old = Date.now() - 5000;
  log(T, 'tool_use', { id: 'o1', name: 'Bash', input }, old); log(T, 'tool_result', { tool_use_id: 'o1' }, old + 1000);
  log(T, 'tool_use', { id: 'o2', name: 'Bash', input });
  const r = ask('Bash', input, { more: { transcript_path: T } }); await pending();
  await later('waiting'); assert.strictEqual(A.list().length, 1);
  log(T, 'tool_result', { tool_use_id: 'o2' }); await later('waiting');
  assert.strictEqual((await r).decision, null); assert.strictEqual(A.list().length, 0);
});

test('a write to a network path is shown without touching that server', async () => {
  const real = fs.statSync; const seen = []; fs.statSync = (p, ...x) => { seen.push(String(p)); return real(p, ...x); };
  try {
    const r = ask('Write', { file_path: '\\\\server\\share\\a.txt', content: 'hello' }); const a = await pending();
    assert.ok(a.parts.some((p) => /network path/.test(p.label || p.title || JSON.stringify(p))));
    A.answer(a.id, { decision: 'deny' }); await r;
  } finally { fs.statSync = real; }
  assert.ok(!seen.some((p) => p.includes('server')));
});
