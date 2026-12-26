'use strict';
const test = require('node:test');
const assert = require('node:assert');
const fs = require('fs');
const os = require('os');
const path = require('path');
const { EventEmitter } = require('events');
const { PassThrough } = require('stream');
const { execFileSync } = require('child_process');
const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'recode-chg-'));
process.env.LAUNCHER_DATA_DIR = path.join(dir, 'data'); process.env.CLAUDE_CONFIG_DIR = path.join(dir, '.claude');
const C = require('../lib/changes');
test.after(() => { require('../lib/approvals').stop(); fs.rmSync(dir, { recursive: true, force: true }); });

test('a removed line that starts with "-- " is not mistaken for a file header', async () => {
  const g = (...a) => execFileSync('git', a, { cwd: dir, stdio: 'pipe' });
  g('init'); fs.writeFileSync(path.join(dir, 'a.sql'), '-- old note\nselect 1;\n'); g('add', 'a.sql'); g('-c', 'user.email=t@example.com', '-c', 'user.name=t', 'commit', '-m', 'x');
  fs.writeFileSync(path.join(dir, 'a.sql'), '++ new\nselect 1;\n');
  const d = await C.gitDiff(dir, 'a.sql');
  assert.ok(d.lines.includes('--- old note'), JSON.stringify(d)); assert.ok(d.lines.includes('+++ new')); assert.ok(d.lines[0].startsWith('@@'));
});

test('a run ends when Claude exits, even if something it started keeps the output open', async () => {
  const L = require('../lib/launch'); const jobs = require('../lib/jobs'); const A = require('../lib/approvals');
  A.configure({ dataDir: dir, accepts: () => true, onChange: () => {} });
  const child = Object.assign(new EventEmitter(), { stdin: new PassThrough(), stdout: new PassThrough(), stderr: new PassThrough(), pid: 0, exitCode: null });
  L.spawnClaude = () => child;
  const done = new Promise((r) => jobs.configure({ onDone: r }));
  await jobs.start({ cwd: dir, text: 'hi' });
  child.stdout.write(JSON.stringify({ type: 'result', subtype: 'success', result: 'ok' }) + '\n');
  await new Promise((r) => setTimeout(r, 50));
  child.exitCode = 0; child.emit('exit', 0); // no "close"
  assert.strictEqual((await done).status, 'done');
});
