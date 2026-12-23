'use strict';
// Opens Claude Code in a terminal (Windows Terminal tab/window or a plain console)
// and performs small OS actions (open folder, editor, folder picker, stop process).
// The PowerShell command is passed with -EncodedCommand, so paths, names and
// prompts containing quotes, semicolons or unicode can't break out of quoting.
const fs = require('fs');
const path = require('path');
const { spawn, execFile, execFileSync } = require('child_process');

const IS_WIN = process.platform === 'win32';
// ReCode's own settings (data folder, test profile) must not leak into terminals it opens:
// a ReCode started later from such a terminal would otherwise share or misplace its state.
function childEnv() {
  const env = { ...process.env };
  delete env.LAUNCHER_DATA_DIR; delete env.RECODE_USER_DATA;
  return env;
}

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const SAFE_TOKEN = /^[\w.\-\[\]:]{1,80}$/;
const PERMISSION_MODES = new Set(['default', 'acceptEdits', 'plan', 'auto', 'dontAsk', 'bypassPermissions']);
const EFFORTS = new Set(['low', 'medium', 'high', 'xhigh', 'max']);

// For background runs: a session started from inside a Claude Code terminal must not think
// it is that terminal's child.
const SESSION_ENV = ['CLAUDECODE', 'CLAUDE_CODE_ENTRYPOINT', 'CLAUDE_CODE_SSE_PORT', 'CLAUDE_CODE_SESSION_ID', 'CLAUDE_CODE_CHILD_SESSION', 'CLAUDE_PROJECT_DIR', 'ELECTRON_RUN_AS_NODE'];

function which(cmd) {
  try {
    const out = execFileSync(IS_WIN ? 'where.exe' : 'which', [cmd], { encoding: 'utf8', windowsHide: true, stdio: ['ignore', 'pipe', 'ignore'] });
    return out.split(/\r?\n/).find(Boolean) || null;
  } catch { return null; }
}

const tools = {
  wt: IS_WIN ? which('wt.exe') : null,
  pwsh: IS_WIN ? which('pwsh.exe') : which('pwsh'),
  code: which(IS_WIN ? 'code.cmd' : 'code'),
};

// One `claude --version` per configured command, success or failure, so a missing
// claude doesn't spawn a process on every refresh.
const versions = new Map();
function getClaudeVersion(claudePath) {
  const cmd = claudePath || 'claude';
  if (!versions.has(cmd)) {
    versions.set(cmd, new Promise((resolve) => {
      execFile(cmd, ['--version'], { timeout: 15000, windowsHide: true }, (err, out) => {
        resolve(err ? null : String(out).trim().split(/\s+/)[0] || null);
      });
    }));
  }
  return versions.get(cmd);
}

function psQuote(s) { return "'" + String(s).replace(/'/g, "''") + "'"; }

function isDir(p) { try { return fs.statSync(p).isDirectory(); } catch { return false; } }

// Validates launch options and returns the claude argument vector.
function buildClaudeArgs(o) {
  const args = [];
  const mode = o.mode || 'new';
  if (mode === 'resume' || mode === 'fork') {
    if (!UUID.test(o.sessionId || '')) throw new Error('Invalid session id');
    args.push('--resume', o.sessionId);
    if (mode === 'fork') args.push('--fork-session');
  } else if (mode === 'continue') {
    args.push('--continue');
  } else if (mode !== 'new') {
    throw new Error('Unknown mode');
  }
  if (o.model) { if (!SAFE_TOKEN.test(o.model)) throw new Error('Invalid model'); args.push('--model', o.model); }
  if (o.permissionMode) { if (!PERMISSION_MODES.has(o.permissionMode)) throw new Error('Invalid permission mode'); args.push('--permission-mode', o.permissionMode); }
  if (o.effort) { if (!EFFORTS.has(o.effort)) throw new Error('Invalid effort'); args.push('--effort', o.effort); }
  if (o.name && String(o.name).trim()) args.push('--name', String(o.name).trim().slice(0, 120));
  if (o.settingsFile) args.push('--settings', o.settingsFile); // set by ReCode itself, see lib/approvals.js
  if (o.remoteControl) args.push('--remote-control');
  if (o.chrome) args.push('--chrome');
  if (o.ide) args.push('--ide');
  for (const d of o.addDirs || []) if (String(d).trim()) args.push('--add-dir', String(d).trim());
  if (o.prompt && String(o.prompt).trim()) args.push(String(o.prompt));
  return args;
}

// Windows PowerShell 5.1 (and pwsh in Legacy mode) wraps an argument that contains
// whitespace in quotes when calling a program, but does not escape quotes or trailing
// backslashes inside it. Pre-escape them (MSVC rules) so claude receives the exact text.
function nativeArg(a) {
  let s = String(a).replace(/(\\*)"/g, (_, bs) => bs + bs + '\\"');
  if (/\s/.test(s)) s = s.replace(/(\\+)$/, '$1$1');
  return psQuote(s);
}

function buildPsCommand(claudePath, args, o, title) {
  const extra = typeof o.extraArgs === 'string' && o.extraArgs.trim() ? ' ' + o.extraArgs.trim().replace(/[\r\n]+/g, ' ') : '';
  // Insert extra args before the positional prompt, if any.
  let head = args;
  let tail = [];
  if (o.prompt && String(o.prompt).trim()) { head = args.slice(0, -1); tail = args.slice(-1); }
  return [
    "$PSNativeCommandArgumentPassing = 'Legacy'", // same behavior on pwsh 7 as on 5.1
    `$Host.UI.RawUI.WindowTitle = ${psQuote(title)}`,
    `Set-Location -LiteralPath ${psQuote(o.cwd)}`,
    `& ${psQuote(claudePath || 'claude')} ${head.map(nativeArg).join(' ')}${extra} ${tail.map(nativeArg).join(' ')}`.trimEnd(),
  ].join('; ');
}

function encode(cmd) { return Buffer.from(cmd, 'utf16le').toString('base64'); }

function detach(cmd, args, opts = {}) {
  return new Promise((resolve, reject) => {
    let child;
    try {
      child = spawn(cmd, args, { detached: true, stdio: 'ignore', windowsHide: false, ...opts });
    } catch (e) { return reject(e); }
    let done = false;
    child.once('error', (e) => { if (!done) { done = true; reject(e); } });
    child.once('spawn', () => { if (!done) { done = true; child.unref(); resolve(child.pid); } });
  });
}

function cleanTitle(s) { return String(s || 'Claude').replace(/[;"\r\n\t]/g, ' ').slice(0, 60).trim() || 'Claude'; }

async function launch(o, settings) {
  if (!o.cwd || !isDir(o.cwd)) throw new Error(`Folder not found: ${o.cwd || '(none)'}`);
  const claudePath = settings.claudePath || 'claude';
  const args = buildClaudeArgs(o);
  const title = cleanTitle(o.title || o.name || path.basename(o.cwd));

  if (o.target === 'desktop') {
    args.unshift('--desktop');
    await detach(claudePath, args, { cwd: o.cwd, windowsHide: true });
    return { how: 'desktop', args };
  }

  if (!IS_WIN) {
    // Best effort on macOS/Linux: open a terminal running the command.
    const line = `cd ${JSON.stringify(o.cwd)} && ${claudePath} ${args.map((a) => `'${String(a).replace(/'/g, "'\\''")}'`).join(' ')}`;
    if (process.platform === 'darwin') {
      await detach('osascript', ['-e', `tell application "Terminal" to do script ${JSON.stringify(line)}`, '-e', 'tell application "Terminal" to activate']);
    } else {
      await detach('x-terminal-emulator', ['-e', 'bash', '-lc', line + '; exec bash']);
    }
    return { how: 'terminal', args };
  }

  const shellExe = (o.shell || settings.shell) === 'pwsh' && tools.pwsh ? tools.pwsh : 'powershell.exe';
  const keepOpen = o.keepShellOpen ?? settings.keepShellOpen;
  const psArgs = ['-NoLogo', ...(keepOpen ? ['-NoExit'] : []), '-EncodedCommand', encode(buildPsCommand(claudePath, args, o, title))];
  const terminal = o.terminal || settings.terminal;

  if ((terminal === 'wt-tab' || terminal === 'wt-window') && tools.wt) {
    const wtArgs = ['-w', terminal === 'wt-tab' ? '0' : 'new', 'new-tab', '--title', title, '-d', o.cwd.replace(/;/g, '\\;'), shellExe, ...psArgs];
    await detach(tools.wt, wtArgs, { cwd: o.cwd });
    return { how: terminal, args };
  }
  // A detached process gets no console of its own; `start` opens a new console window.
  // Title and folder go through environment variables: cmd expands %VAR% once and does not
  // re-expand the value, so a % in a path or title stays literal. Neither can contain a ",
  // and the PowerShell command itself is base64.
  const line = `start "%CL_TITLE%" /D "%CL_CWD%" "%CL_SHELL%" ${psArgs.join(' ')}`;
  await detach('cmd.exe', ['/d', '/s', '/c', `"${line}"`], {
    windowsVerbatimArguments: true, windowsHide: true,
    env: { ...childEnv(), CL_TITLE: title, CL_CWD: o.cwd, CL_SHELL: shellExe },
  });
  return { how: 'console', args };
}

// Human-readable command for copy/paste.
function commandLine(o, settings) {
  const args = buildClaudeArgs(o);
  // PowerShell quoting: bare when safe, otherwise single quotes with '' escaping.
  const q = (a) => (/^[\w.\-\/:=\\]+$/.test(a) ? a : psQuote(a));
  const extra = o.extraArgs && o.extraArgs.trim() ? ' ' + o.extraArgs.trim() : '';
  return `cd ${q(o.cwd || '.')}; ${settings.claudePath && settings.claudePath !== 'claude' ? q(settings.claudePath) : 'claude'} ${args.map(q).join(' ')}${extra}`.trim();
}

async function openFolder(p) {
  if (!isDir(p)) throw new Error('Folder not found');
  if (IS_WIN) return detach('explorer.exe', [p]);
  return detach(process.platform === 'darwin' ? 'open' : 'xdg-open', [p]);
}

async function revealFile(p) {
  if (!fs.existsSync(p)) throw new Error('File not found');
  if (IS_WIN) return detach('explorer.exe', ['/select,', p]);
  return openFolder(path.dirname(p));
}

async function openInEditor(p, editor) {
  if (!fs.existsSync(p)) throw new Error('Path not found');
  const ed = editor || 'code';
  if (!/^[\w.\-]+$/.test(ed)) throw new Error('Invalid editor command');
  if (IS_WIN) {
    // .cmd shims need cmd.exe. The path goes through an env var so % in it isn't expanded;
    // Windows paths cannot contain double quotes.
    return detach('cmd.exe', ['/d', '/s', '/c', `"${ed} "%CL_PATH%""`], { windowsVerbatimArguments: true, windowsHide: true, env: { ...childEnv(), CL_PATH: p } });
  }
  return detach(ed, [p]);
}

function pickFolder(initial) {
  if (!IS_WIN) return Promise.reject(new Error('Folder picker is only available on Windows'));
  const script = [
    'Add-Type -AssemblyName System.Windows.Forms',
    '$owner = New-Object System.Windows.Forms.Form -Property @{TopMost=$true; ShowInTaskbar=$false; WindowState="Minimized"}',
    '$owner.Show(); $owner.Hide()',
    '$d = New-Object System.Windows.Forms.FolderBrowserDialog',
    '$d.Description = "Choose a folder for Claude Code"',
    '$d.ShowNewFolderButton = $true',
    initial && isDir(initial) ? `$d.SelectedPath = ${psQuote(initial)}` : '',
    'if ($d.ShowDialog($owner) -eq [System.Windows.Forms.DialogResult]::OK) { [Console]::OutputEncoding = [Text.Encoding]::UTF8; Write-Output $d.SelectedPath }',
  ].filter(Boolean).join('; ');
  return new Promise((resolve, reject) => {
    execFile('powershell.exe', ['-NoProfile', '-STA', '-EncodedCommand', encode(script)], { windowsHide: true, timeout: 10 * 60 * 1000 }, (err, out) => {
      if (err) return reject(err);
      resolve(String(out).trim() || null);
    });
  });
}

// Runs Claude Code without a terminal, with pipes. An npm install is a .cmd shim, which only
// cmd.exe can run; every argument here is a flag, an id or a path (never message text).
const resolved = new Map();
function spawnClaude(claudePath, args, { cwd }) {
  const cmd = claudePath || 'claude';
  let exe = resolved.get(cmd);
  if (!exe || !fs.existsSync(exe)) {
    if (/[\\/]/.test(cmd)) exe = cmd;
    else if (IS_WIN) {
      let all = []; try { all = execFileSync('where.exe', [cmd], { encoding: 'utf8', windowsHide: true, stdio: ['ignore', 'pipe', 'ignore'] }).split(/\r?\n/).filter(Boolean); } catch { /* not found */ }
      exe = all.find((x) => /\.exe$/i.test(x)) || all.find((x) => /\.(cmd|bat)$/i.test(x)) || all[0] || cmd;
    } else exe = which(cmd) || cmd;
    resolved.set(cmd, exe);
  }
  const env = childEnv();
  for (const k of SESSION_ENV) delete env[k];
  const opts = { cwd, env, windowsHide: true, stdio: ['pipe', 'pipe', 'pipe'] };
  if (IS_WIN && /\.(cmd|bat)$/i.test(exe)) {
    if ([exe, ...args].some((a) => /["%\r\n]/.test(a))) throw new Error('Unsupported character in a path or option');
    return spawn('cmd.exe', ['/d', '/s', '/v:off', '/c', `"${[exe, ...args].map((a) => `"${a}"`).join(' ')}"`], { ...opts, windowsVerbatimArguments: true });
  }
  return spawn(exe, args, opts);
}

function stopProcess(pid) {
  return new Promise((resolve, reject) => {
    const cmd = IS_WIN ? 'taskkill.exe' : 'kill';
    const args = IS_WIN ? ['/PID', String(pid), '/T', '/F'] : ['-TERM', String(pid)];
    execFile(cmd, args, { windowsHide: true, timeout: 10000 }, (err, out, errOut) => (err ? reject(new Error(String(errOut || err.message).trim())) : resolve()));
  });
}

// The PowerShell windows ReCode opened for these Claude Code processes, which stay behind when
// "keep the shell open" is on. Recognised by how launch() starts them, so a shell the user
// opened and typed claude into is never one of them.
function ownShells(pids) {
  if (!IS_WIN || !pids.length) return Promise.resolve([]);
  const script = `foreach ($id in ${pids.map(Number).join(',')}) { $p = Get-CimInstance Win32_Process -Filter "ProcessId=$id"; if ($p) { $s = Get-CimInstance Win32_Process -Filter "ProcessId=$($p.ParentProcessId)"; if ($s -and $s.Name -match '^(powershell|pwsh)\.exe$' -and $s.CommandLine -match '-NoLogo (-NoExit )?-EncodedCommand ' -and $s.CreationDate -le $p.CreationDate) { $s.ProcessId } } }`;
  return new Promise((resolve) => {
    execFile('powershell.exe', ['-NoProfile', '-NonInteractive', '-EncodedCommand', encode(script)], { windowsHide: true, timeout: 8000 }, (err, out) => resolve(err ? [] : String(out).split(/\s+/).filter(Boolean).map(Number)));
  });
}

module.exports = { ownShells, buildClaudeArgs, spawnClaude, launch, commandLine, openFolder, revealFile, openInEditor, pickFolder, stopProcess, getClaudeVersion, tools, UUID };
