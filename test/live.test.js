'use strict';
const test = require('node:test');
const assert = require('node:assert');
const { spawn } = require('child_process');
const fs = require('fs'); const os = require('os'); const path = require('path');
const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'recode-live-')); process.env.CLAUDE_CONFIG_DIR = dir;
const { liveSessions } = require('../lib/live');
const kids = [];
test.after(() => { kids.forEach((k) => k.kill()); fs.rmSync(dir, { recursive: true, force: true }); });

test('one session in two terminals: the newest copy leads, the other is reported', async () => {
  fs.mkdirSync(path.join(dir, 'sessions')); const id = '11111111-1111-4111-8111-111111111111';
  const add = (startedAt, updatedAt, more) => { const k = spawn(process.execPath, ['-e', 'setTimeout(()=>{},60000)'], { stdio: 'ignore' }); kids.push(k); fs.writeFileSync(path.join(dir, 'sessions', k.pid + '.json'), JSON.stringify({ pid: k.pid, sessionId: id, status: 'idle', startedAt, updatedAt, ...more })); return k.pid; };
  const now = Date.now(); const old = add(now - 9000, now, { bridgeSessionId: null }); const fresh = add(now - 5000, now - 4000, { bridgeSessionId: 'cse_abcdef' });
  await new Promise((r) => setTimeout(r, 300));
  const l = await liveSessions();
  assert.strictEqual(l.length, 1); assert.strictEqual(l[0].pid, fresh); assert.deepStrictEqual(l[0].extra, [old]);
  assert.strictEqual(l[0].remote, true); assert.strictEqual(l[0].remoteUrl, 'https://claude.ai/code/session_abcdef');
});
