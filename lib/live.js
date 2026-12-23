'use strict';
// Running Claude Code processes: ~/.claude/sessions/<pid>.json, cross-checked
// against the actual process list so stale files from crashed sessions are ignored.
const fsp = require('fs').promises;
const path = require('path');
const { execFile } = require('child_process');
const P = require('./paths');

let pidCache = { at: 0, pids: null };

function claudePids() {
  if (Date.now() - pidCache.at < 4000 && pidCache.pids) return Promise.resolve(pidCache.pids);
  return new Promise((resolve) => {
    if (process.platform !== 'win32') {
      execFile('ps', ['-A', '-o', 'pid=,comm='], { timeout: 5000 }, (err, out) => {
        const set = new Set();
        if (!err) for (const l of out.split('\n')) { const m = l.trim().match(/^(\d+)\s+(.*)$/); if (m && /claude/i.test(m[2])) set.add(Number(m[1])); }
        pidCache = { at: Date.now(), pids: err ? null : set };
        resolve(pidCache.pids);
      });
      return;
    }
    execFile('tasklist.exe', ['/FO', 'CSV', '/NH'], { timeout: 8000, windowsHide: true, maxBuffer: 8 << 20 }, (err, out) => {
      if (err) { pidCache = { at: Date.now(), pids: null }; return resolve(null); }
      const set = new Set();
      for (const line of out.split(/\r?\n/)) {
        const m = line.match(/^"([^"]+)","(\d+)"/);
        if (m && /^(claude|node)(\.exe)?$/i.test(m[1])) set.add(Number(m[2]));
      }
      pidCache = { at: Date.now(), pids: set };
      resolve(set);
    });
  });
}

function pidAlive(pid) {
  try { process.kill(pid, 0); return true; } catch (e) { return e.code === 'EPERM'; }
}

// Process start times (Windows FILETIME, as Claude Code writes in "procStart"), cached per
// pid. A pid can be reused by an unrelated node/claude process after the session that wrote
// the file exits without cleaning up; comparing start times tells the two apart.
const startCache = new Map(); // pid -> FILETIME string, or null when it can't be read

function startTimes(pids) {
  const need = pids.filter((p) => !startCache.has(p));
  if (!need.length || process.platform !== 'win32') return Promise.resolve();
  const script = `Get-Process -Id ${need.join(',')} -ErrorAction SilentlyContinue | ForEach-Object { try { "$($_.Id) $($_.StartTime.ToFileTimeUtc())" } catch { "$($_.Id) ?" } }`;
  return new Promise((resolve) => {
    execFile('powershell.exe', ['-NoProfile', '-NonInteractive', '-Command', script], { timeout: 8000, windowsHide: true }, (err, out) => {
      // Mark every pid as looked up even on failure, so a broken lookup isn't retried each tick.
      for (const p of need) startCache.set(p, null);
      if (!err) {
        for (const line of String(out).split(/\r?\n/)) {
          const m = line.trim().match(/^(\d+) (\d+|\?)$/);
          if (m) startCache.set(Number(m[1]), m[2] === '?' ? null : m[2]);
        }
      }
      resolve();
    });
  });
}

const bridgeUrl = (id) => (typeof id === 'string' && /^[\w-]{6,120}$/.test(id) ? 'https://claude.ai/code/' + id.replace(/^cse_/, 'session_') : null);

// A crash or power cut can leave a session file half-written. Salvage the fields that made
// it to disk so the session can still be offered for recovery.
function parseSessionFile(text) {
  try { return JSON.parse(text); } catch { /* fall through */ }
  const str = (k) => { const m = text.match(new RegExp(`"${k}"\\s*:\\s*"((?:[^"\\\\]|\\\\.)*)"`)); try { return m ? JSON.parse(`"${m[1]}"`) : null; } catch { return null; } };
  const num = (k) => { const m = text.match(new RegExp(`"${k}"\\s*:\\s*(\\d+)`)); return m ? Number(m[1]) : null; };
  const sessionId = str('sessionId');
  if (!num('pid') || !sessionId || !/^[0-9a-f-]{36}$/i.test(sessionId)) return null;
  return { pid: num('pid'), sessionId, cwd: str('cwd'), name: str('name'), status: str('status'), waitingFor: str('waitingFor'),
    startedAt: num('startedAt'), updatedAt: num('updatedAt'), statusUpdatedAt: num('statusUpdatedAt'), procStart: str('procStart'), version: str('version') };
}

// Session files whose process is gone: Claude Code removes its file on a normal exit, so
// these were left by a crash, a killed terminal or a power cut. Refreshed by liveSessions().
let stale = [];
function staleSessions() { return stale; }

async function liveSessions() {
  let names = [];
  try { names = await fsp.readdir(P.LIVE_DIR); } catch { stale = []; return []; }
  const pids = await claudePids();
  const out = [];
  const dead = [];
  await Promise.all(names.filter((n) => /^\d+\.json$/.test(n)).map(async (n) => {
    try {
      const j = parseSessionFile(await fsp.readFile(path.join(P.LIVE_DIR, n), 'utf8'));
      if (!j || !j.pid || !j.sessionId) return;
      // The process list is a few seconds old; a session started since isn't in it yet.
      const alive = pids ? pids.has(j.pid) || ((j.startedAt || 0) > pidCache.at - 2000 && pidAlive(j.pid)) : pidAlive(j.pid);
      (alive ? out : dead).push({
        pid: j.pid,
        sessionId: j.sessionId,
        cwd: j.cwd || null,
        name: j.name || null,
        status: j.status || 'unknown',
        waitingFor: j.waitingFor || null,
        startedAt: j.startedAt || null,
        updatedAt: j.statusUpdatedAt || j.updatedAt || null,
        version: j.version || null,
        kind: j.kind || null,
        entrypoint: j.entrypoint || null,
        procStart: j.procStart || null,
        // Remote Control, when this version of Claude Code records it here: connected (with its
        // link), or known to be off. Left out when unknown.
        ...('bridgeSessionId' in j ? { remote: !!j.bridgeSessionId, remoteUrl: bridgeUrl(j.bridgeSessionId) } : {}),
      });
    } catch { /* partially written file */ }
  }));
  // Forget start times of pids that have exited, so a reused pid is looked up afresh.
  if (pids) for (const p of startCache.keys()) if (!pids.has(p)) startCache.delete(p);
  await startTimes(out.filter((e) => e.procStart).map((e) => e.pid));
  const reused = (e) => { const actual = startCache.get(e.pid); return !!(e.procStart && actual != null && actual !== String(e.procStart)); };
  const verified = out.filter((e) => !reused(e));
  if (pids) stale = dead.concat(out.filter(reused)).map(({ procStart, ...e }) => e); // pidAlive fallback can't tell; keep the old list
  // One entry per session. When the same session is open more than once, the copy started last
  // is the one that works (it took over Remote Control); the others are listed as `extra`.
  const bySession = new Map();
  for (const e of verified) {
    const cur = bySession.get(e.sessionId);
    if (!cur) { bySession.set(e.sessionId, e); continue; }
    const when = (x) => x.startedAt || x.updatedAt || 0;
    const [keep, other] = when(e) > when(cur) ? [e, cur] : [cur, e];
    bySession.set(e.sessionId, { ...keep, extra: [...(cur.extra || []), ...(e.extra || []), other.pid] });
  }
  const list = [...bySession.values()].map(({ procStart, ...e }) => e);
  list.sort((a, b) => (b.updatedAt || 0) - (a.updatedAt || 0));
  return list;
}

module.exports = { liveSessions, staleSessions, bridgeUrl };
