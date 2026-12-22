'use strict';
const test = require('node:test');
const assert = require('node:assert');
const U = require('../lib/usage');
const { lineDiff, visible } = require('../lib/diff');
const { isSecret } = require('../lib/changes');

test('model names from every platform map to a price', () => {
  assert.strictEqual(U.family('claude-opus-5-6'), 'opus-5-6');
  assert.strictEqual(U.family('us.anthropic.claude-opus-4-5-20251101-v1:0'), 'opus-4-5');
  assert.strictEqual(U.family('claude-sonnet-4-20250514'), 'sonnet-4');
  assert.strictEqual(U.family('gpt-5'), null);
});

test('cost adds up each kind of token', () => {
  const M = 1e6;
  assert.strictEqual(U.cost('claude-opus-5-6', [M, M, 0, 0, 0]), 24);
  assert.ok(Math.abs(U.cost('claude-opus-5-6', [0, 0, M, M, M]) - (0.2 + 5 + 8)) < 1e-9);
  assert.strictEqual(U.cost('claude-opus-5-6#fast', [M, 0, 0, 0, 0]), 8);
  assert.strictEqual(U.bucket('claude-haiku-5-5', { in: 100001, cr: 0, c5: 0, c1: 0 }), 'claude-haiku-5-5#long');
  assert.strictEqual(U.cost('some-model', [M, 0, 0, 0, 0]), null);
});

test('report covers exactly the days asked for and flags unknown models', () => {
  const row = (day, key) => ({ day, key, t: [1e6, 0, 0, 0, 0], project: 'p', name: 'p' });
  const r = U.report([row('2026-03-01', 'claude-opus-5-6'), row('2026-02-27', 'claude-opus-5-6'), row('2026-02-20', 'claude-opus-5-6'), row('2026-03-01', 'mystery')], { days: 3, today: '2026-03-01' });
  assert.deepStrictEqual(r.days.map((d) => d.day), ['2026-02-27', '2026-02-28', '2026-03-01']);
  assert.strictEqual(r.total.cost, 8); assert.strictEqual(r.today.cost, 4); assert.deepStrictEqual(r.unknown, ['mystery']);
});

test('line diff', () => {
  assert.deepStrictEqual(lineDiff('a\nb\nc', 'a\nx\nc'), [' a', '-b', '+x', ' c']);
  assert.deepStrictEqual(lineDiff('', 'a'), ['+a']);
  assert.deepStrictEqual(lineDiff('same', 'same'), [' same']);
});

test('characters that disguise text are made visible', () => {
  assert.deepStrictEqual(visible('a\u200Bb\r\n\tc'), { text: 'a⟨U+200B⟩b\n\tc', hidden: 1 });
  assert.strictEqual(visible('naïve 日本 👍').hidden, 0);
});

test('secret files are recognised', () => {
  for (const f of ['.env', 'a/.env.local', 'keys/server.pem', 'x/id_rsa']) assert.ok(isSecret(f), f);
  for (const f of ['src/env.ts', 'README.md']) assert.ok(!isSecret(f), f);
});
