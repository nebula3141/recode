'use strict';
// Read-only review of what changed: the edits Claude made in one session (from its
// transcript) and the project's git status. Files are only ever looked up in the lists
// this module made itself, so a request can't name an arbitrary path.
const fs = require('fs');
const fsp = fs.promises;
const path = require('path');
const { execFile } = require('child_process');
const { readLines } = require('./jsonl');
const { visible } = require('./diff');

const MAX_DIFF = 300 * 1024;
const MAX_FILES = 500;
const SECRET = /(^|[\\/])(\.env(\.[^\\/]*)?|\.npmrc|\.netrc|\.pypirc|\.git-credentials|id_(rsa|dsa|ecdsa|ed25519)|[^\\/]*(credential|secret)[^\\/]*|keystore\.properties|service-?account[^\\/]*\.json|[^\\/]+\.(pem|key|pfx|p12|jks|keystore|kdbx|ppk))$/i;
const isSecret = (f) => SECRET.test(f);
const err = (status, msg) => Object.assign(new Error(msg), { status });

function clip(lines) {
  let n = 0; const out = [];
  for (const l of lines) { n += l.length + 1; if (n > MAX_DIFF) return { lines: out, truncated: true }; out.push(visible(l).text); }
  return { lines: out, truncated: false };
}

// ---------- edits in a session ----------

const cache = new Map(); // transcript file -> { offset, files: Map }

async function sessionEdits(file) {
  const st = await fsp.stat(file);
  let c = cache.get(file);
  if (!c || st.size < c.offset) c = { offset: 0, files: new Map() };
  if (c.job) return c.job;
  cache.delete(file); cache.set(file, c);
  if (cache.size > 4) cache.delete(cache.keys().next().value);
  c.job = (async () => {
    if (st.size > c.offset) c.offset = await readLines(file, c.offset, st.size, (o) => {
      const r = o.toolUseResult;
      if (o.type !== 'user' || !r || typeof r !== 'object' || typeof r.filePath !== 'string') return;
      const patch = Array.isArray(r.structuredPatch) ? r.structuredPatch : null;
      if (!patch) return;
      const created = r.type === 'create' || (!patch.length && typeof r.content === 'string' && r.originalFile == null);
      if (!patch.length && !created) return;
      let f = c.files.get(r.filePath);
      if (!f) { if (c.files.size >= MAX_FILES) return; f = { path: r.filePath, created, adds: 0, dels: 0, edits: 0, lines: [], size: 0, truncated: false, ts: null }; c.files.set(r.filePath, f); }
      const lines = [];
      if (created && !patch.length) { const body = r.content.replace(/\r\n/g, '\n').replace(/\n$/, '').split('\n'); lines.push(`@@ new file, ${body.length} lines @@`, ...body.map((l) => '+' + l)); }
      for (const h of patch) lines.push(`@@ line ${h.newStart} @@`, ...(h.lines || []).map(String));
      for (const l of lines) { if (l[0] === '+') f.adds++; else if (l[0] === '-') f.dels++; if (f.size < MAX_DIFF) { f.lines.push(l); f.size += l.length + 1; } else f.truncated = true; }
      f.edits++; f.ts = Date.parse(o.timestamp) || f.ts;
    });
    return c.files;
  })();
  try { return await c.job; } finally { c.job = null; }
}

const rel = (cwd, f) => { const r = cwd ? path.relative(cwd, f) : f; return r && !r.startsWith('..') && !path.isAbsolute(r) ? r : f; };

async function sessionChanges(s) {
  const files = await sessionEdits(s.file);
  return { files: [...files.values()].sort((a, b) => (b.ts || 0) - (a.ts || 0)).map((f) => ({ path: f.path, name: rel(s.cwd, f.path), created: f.created, adds: f.adds, dels: f.dels, edits: f.edits, ts: f.ts, secret: isSecret(f.path) })) };
}
async function sessionDiff(s, file, { hideSecrets } = {}) {
  const f = (await sessionEdits(s.file)).get(String(file || ''));
  if (!f) throw err(404, 'Claude didn\'t edit that file in this session');
  if (hideSecrets && isSecret(f.path)) return { path: f.path, hidden: true, lines: [], truncated: false };
  const r = clip(f.lines);
  return { path: f.path, hidden: false, lines: r.lines, truncated: r.truncated || f.truncated };
}

// ---------- git ----------

function git(cwd, args, { max = 4 << 20, okCodes = [0] } = {}) {
  return new Promise((resolve, reject) => {
    execFile('git', ['--no-pager', '-c', 'core.fsmonitor=false', '-c', 'core.quotepath=false', ...args], {
      cwd, timeout: 15000, windowsHide: true, maxBuffer: max, encoding: 'utf8',
      env: { ...process.env, GIT_OPTIONAL_LOCKS: '0', GIT_TERMINAL_PROMPT: '0', GIT_PAGER: '' },
    }, (e, out, se) => {
      if (e && e.code === 'ENOENT') return reject(err(400, 'Git is not installed on the PC'));
      if (e && e.code === 'ERR_CHILD_PROCESS_STDIO_MAXBUFFER') return resolve({ out, cut: true });
      if (e && !okCodes.includes(e.code)) return reject(err(400, String(se || e.message).trim().split('\n')[0].slice(0, 300)));
      resolve({ out, cut: false });
    });
  });
}

async function gitStatus(cwd) {
  let root;
  try { root = path.resolve((await git(cwd, ['rev-parse', '--show-toplevel'])).out.trim()); } catch (e) { if (/not a git repository/i.test(e.message)) return { repo: false, files: [] }; throw e; }
  const { out } = await git(root, ['status', '--porcelain=v2', '--branch', '-z', '--untracked-files=all', '--renames']);
  const r = { repo: true, root, branch: null, upstream: null, ahead: 0, behind: 0, files: [], more: 0 };
  const rec = out.split('\0');
  for (let i = 0; i < rec.length; i++) {
    const l = rec[i]; if (!l) continue;
    if (l.startsWith('# branch.head ')) r.branch = l.slice(14);
    else if (l.startsWith('# branch.upstream ')) r.upstream = l.slice(18);
    else if (l.startsWith('# branch.ab ')) { const m = l.match(/\+(\d+) -(\d+)/); if (m) { r.ahead = +m[1]; r.behind = +m[2]; } }
    else {
      let f = null; let from = null; const t = l[0];
      if (t === '1') f = l.split(' ').slice(8).join(' ');
      else if (t === '2') { f = l.split(' ').slice(9).join(' '); from = rec[++i]; }
      else if (t === 'u') f = l.split(' ').slice(10).join(' ');
      else if (t === '?') f = l.slice(2);
      if (!f) continue;
      const xy = t === '?' ? '??' : l.slice(2, 4);
      const state = t === 'u' ? 'conflict' : t === '?' ? 'new' : t === '2' ? 'renamed' : xy.includes('D') ? 'deleted' : xy[0] === 'A' ? 'new' : 'changed';
      if (r.files.length < MAX_FILES) r.files.push({ path: f, from, state, staged: xy[0] !== '.' && xy[0] !== '?' && t !== 'u', untracked: t === '?', secret: isSecret(f) }); else r.more++;
    }
  }
  return r;
}

async function gitDiff(cwd, file, { hideSecrets } = {}) {
  const st = await gitStatus(cwd);
  const f = st.files.find((x) => x.path === file);
  if (!f) throw err(404, 'That file has no changes');
  if (hideSecrets && (f.secret || (f.from && isSecret(f.from)))) return { path: f.path, hidden: true, lines: [], truncated: false };
  if (f.untracked) {
    const full = path.join(st.root, f.path);
    const info = await fsp.lstat(full);
    if (!info.isFile()) return { path: f.path, hidden: false, note: info.isSymbolicLink() ? 'A link to another place' : 'Not a regular file', lines: [], truncated: false };
    if (info.size > 4 << 20) return { path: f.path, hidden: false, note: 'Large file', lines: [], truncated: true };
    const buf = await fsp.readFile(full);
    if (buf.includes(0)) return { path: f.path, hidden: false, note: 'Binary file', lines: [], truncated: false };
    const r = clip(buf.toString('utf8').replace(/\r\n/g, '\n').replace(/\n$/, '').split('\n').map((l) => '+' + l));
    return { path: f.path, hidden: false, ...r };
  }
  const base = await git(st.root, ['rev-parse', '--verify', '-q', 'HEAD']).then(() => 'HEAD', () => '4b825dc642cb6eb9a060e54bf8d69288fbee4904'); // no commits yet: compare with nothing
  const { out, cut } = await git(st.root, ['--literal-pathspecs', 'diff', '--no-ext-diff', '--no-textconv', '--no-color', base, '--', ...(f.from ? [f.from] : []), f.path]);
  // Leave out Git's file headers, which end at the first "@@". Past that, "--- x" is a removed
  // line that began with "-- ", such as an SQL comment.
  let head = true;
  const lines = out.replace(/\r\n/g, '\n').replace(/\n$/, '').split('\n').filter((l) => { if (l.startsWith('diff --git ')) head = true; else if (l.startsWith('@@')) head = false; return !head || l.startsWith('Binary files '); });
  const r = clip(lines);
  return { path: f.path, hidden: false, ...(lines.length ? {} : { note: 'Nothing changed inside the file' }), lines: r.lines, truncated: r.truncated || cut };
}

module.exports = { sessionChanges, sessionDiff, gitStatus, gitDiff, isSecret };
