'use strict';
// The PowerShell commands ReCode opens terminals with, run for real against a stand-in for
// claude that writes down the exact arguments it was given.
const test = require('node:test');
const assert = require('node:assert');
const fs = require('fs');
const os = require('os');
const path = require('path');
const { execFileSync, execFile } = require('child_process');
const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'recode-launch-'));
process.env.LAUNCHER_DATA_DIR = path.join(dir, 'data');
const L = require('../lib/launch');
const win = { skip: process.platform !== 'win32' };
const exe = path.join(dir, 'fake claude.exe'); const cwd = path.join(dir, 'user’s app'); fs.mkdirSync(cwd);
let n = 0;

test.before(() => {
  if (process.platform !== 'win32') return;
  const cs = 'using System; using System.IO; using System.Linq; class P { static void Main(string[] a) { File.WriteAllLines(Environment.GetEnvironmentVariable("ARGS_OUT"), a.Select(x => Convert.ToBase64String(System.Text.Encoding.Unicode.GetBytes(x))).ToArray()); } }';
  execFileSync('powershell.exe', ['-NoProfile', '-Command', `Add-Type -OutputType ConsoleApplication -OutputAssembly '${exe}' -TypeDefinition '${cs}'`]);
});
test.after(() => fs.rmSync(dir, { recursive: true, force: true }));

async function run(o, title = 'T') {
  const out = path.join(dir, `args${++n}.txt`); const full = { cwd, ...o };
  const payload = L._test.psPayload(exe, L.buildClaudeArgs(full), full, title);
  await new Promise((resolve, reject) => { execFile('powershell.exe', ['-NoProfile', '-NoLogo', '-EncodedCommand', payload], { env: { ...process.env, ARGS_OUT: out } }, (e, so) => (e ? reject(e) : resolve(so))); });
  return { payload, args: fs.readFileSync(out, 'utf8').split(/\r?\n/).filter(Boolean).map((l) => Buffer.from(l, 'base64').toString('utf16le')) };
}

test('quotes of every kind, new lines and backslashes arrive unchanged and run nothing', win, async () => {
  const marker = path.join(dir, 'injected');
  const texts = ['Fix the user’s ‘login’ page', `a’; New-Item '${marker}'; ’b`, `x'; New-Item "${marker}"; 'y`, 'say "hi" to C:\\dir\\', 'one\ntwo $(whoami) `n ‚low‛', '- a list item', '--dangerously-skip-permissions'];
  const got = await Promise.all(texts.map((prompt) => run({ prompt, name: 'It’s mine' }, 'It’s mine')));
  got.forEach((g, i) => assert.deepStrictEqual(g.args, ['--name', 'It’s mine', '--', texts[i]]));
  assert.strictEqual(fs.existsSync(marker), false);
});

test('a long message goes through a file that is gone afterwards', win, async () => {
  const prompt = 'long ’ "text"\n'.repeat(1400).trim();
  const r = await run({ prompt, addDirs: [cwd] });
  assert.ok(r.payload.length < 6000, `${r.payload.length}`); assert.deepStrictEqual(r.args, ['--add-dir', cwd, '--', prompt]);
  assert.deepStrictEqual(fs.readdirSync(path.join(dir, 'data', 'prompts')), []);
  assert.throws(() => L._test.psPayload(exe, L.buildClaudeArgs({ cwd, prompt: 'x'.repeat(40000) }), { cwd, prompt: 'x'.repeat(40000) }, 'T'), /too long/);
});

test('the message is never taken as the value of an option, and extra flags come before it', win, async () => {
  assert.deepStrictEqual((await run({ prompt: 'hi there', remoteControl: true, extraArgs: '--verbose' })).args, ['--remote-control', '--verbose', '--', 'hi there']);
});

test('terminals do not inherit ReCode\'s own settings or an outer Claude Code session', () => {
  process.env.CLAUDECODE = '1'; process.env.RECODE_USER_DATA = 'x';
  const e = L._test.childEnv(); delete process.env.CLAUDECODE; delete process.env.RECODE_USER_DATA;
  for (const k of ['CLAUDECODE', 'RECODE_USER_DATA', 'LAUNCHER_DATA_DIR']) assert.ok(!(k in e), k);
  assert.strictEqual(L._test.cleanTitle('- fix; "it"'), 'fix   it');
});
