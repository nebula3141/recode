'use strict';
// Answering Claude Code's permission prompts from ReCode (this window or a paired phone).
//
// How it works: sessions ReCode starts get `--settings <file>`, a file in ReCode's own data
// folder with one PermissionRequest hook that posts to a small server on 127.0.0.1. Nothing
// is written to ~/.claude, and sessions started elsewhere are not affected.
//
// - The hook server listens on loopback only and wants a random secret from that file.
// - While a request waits here, the prompt in the terminal keeps working; the first answer
//   wins. If ReCode isn't running or gives no answer, Claude Code's own prompt decides.
// - Every request has a random id, can be answered once and expires.
// - ReCode only ever answers "allow this once" or "deny". It never sends rule changes.
const http = require('http');
const fs = require('fs');
const path = require('path');
const crypto = require('crypto');
const { lineDiff, visible } = require('./diff');

const TTL_MS = 30 * 60 * 1000;
const MAX_BODY = 8 << 20;
const MAX_PENDING = 100;
const MAX_TEXT = 200 * 1024; // per request; longer ones can only be allowed on the PC

const cfg = {
  dataDir: null,
  accepts: () => false,   // (sessionId) -> should ReCode hold this request?
  onChange: () => {},
  ttl: TTL_MS,
};
function configure(o) { Object.assign(cfg, o); }

let server = null;
let starting = null;
let secret = null;
const pending = new Map(); // id -> entry

const dir = () => path.join(cfg.dataDir, 'hooks');
const settingsFile = () => path.join(dir(), 'claude-settings.json');

function readState() { try { return JSON.parse(fs.readFileSync(path.join(dir(), 'server.json'), 'utf8')); } catch { return {}; } }
function writeFile(f, v) {
  fs.mkdirSync(dir(), { recursive: true });
  fs.writeFileSync(f + '.tmp', JSON.stringify(v, null, 2), { mode: 0o600 });
  fs.renameSync(f + '.tmp', f);
}

function listen(port) {
  return new Promise((resolve, reject) => {
    const s = http.createServer(onRequest);
    s.requestTimeout = 30000; s.headersTimeout = 10000; s.timeout = 0;
    s.once('error', reject);
    s.listen(port, '127.0.0.1', () => { s.removeListener('error', reject); s.on('error', () => {}); resolve(s); });
  });
}

// Starts the hook server if needed and returns the settings file to pass to Claude Code.
// Port and secret are kept, so sessions already open keep working after ReCode restarts.
function ensure() {
  if (server) return Promise.resolve(settingsFile());
  if (starting) return starting;
  starting = (async () => {
    const st = readState();
    secret = /^[\w-]{43}$/.test(st.secret || '') ? st.secret : crypto.randomBytes(32).toString('base64url');
    try { server = await listen(st.port || 0); } catch { server = await listen(0); }
    const port = server.address().port;
    writeFile(path.join(dir(), 'server.json'), { port, secret });
    writeFile(settingsFile(), { hooks: { PermissionRequest: [{ hooks: [{
      type: 'http', url: `http://127.0.0.1:${port}/permission`, timeout: Math.ceil(TTL_MS / 1000) + 30,
      headers: { Authorization: 'Bearer ' + secret },
    }] }] } });
    return settingsFile();
  })().finally(() => { starting = null; });
  return starting;
}

function stop() {
  for (const e of [...pending.values()]) finish(e, null);
  if (server) { try { server.close(); server.closeAllConnections(); } catch { /* closing */ } }
  server = null;
}

const sha = (s) => crypto.createHash('sha256').update(s).digest();

function onRequest(req, res) {
  const deny = (code) => { res.writeHead(code); res.end(); req.resume(); };
  if (req.method !== 'POST' || req.url !== '/permission') return deny(404);
  // Claude Code never sends Origin; a web page trying to reach this port would.
  if (req.headers.origin || !crypto.timingSafeEqual(sha(String(req.headers.authorization || '')), sha('Bearer ' + secret))) return deny(403);
  let size = 0; const chunks = [];
  req.on('data', (c) => { size += c.length; if (size <= MAX_BODY) chunks.push(c); });
  req.on('end', () => {
    const none = () => { res.writeHead(200); res.end(); }; // empty = "no decision", the normal prompt decides
    if (size > MAX_BODY) return none();
    let j; try { j = JSON.parse(Buffer.concat(chunks).toString('utf8')); } catch { return none(); }
    if (!j || typeof j.tool_name !== 'string' || typeof j.session_id !== 'string' || pending.size >= MAX_PENDING || !cfg.accepts(j.session_id)) return none();
    add(j, res);
  });
}

function add(j, res) {
  const now = Date.now();
  const input = j.tool_input && typeof j.tool_input === 'object' ? j.tool_input : {};
  const e = {
    id: crypto.randomBytes(16).toString('hex'), sessionId: j.session_id, cwd: String(j.cwd || ''), tool: j.tool_name, input,
    mode: j.permission_mode || null, createdAt: now, expiresAt: now + cfg.ttl, res, waitSince: null,
  };
  e.view = buildView(e);
  e.timer = setTimeout(() => finish(e, null), cfg.ttl);
  res.on('close', () => { if (pending.has(e.id)) { pending.delete(e.id); clearTimeout(e.timer); cfg.onChange(); } });
  pending.set(e.id, e);
  cfg.onChange();
}

function finish(e, decision) {
  if (!pending.delete(e.id)) return;
  clearTimeout(e.timer);
  try {
    if (decision) { e.res.writeHead(200, { 'Content-Type': 'application/json' }); e.res.end(JSON.stringify({ hookSpecificOutput: { hookEventName: 'PermissionRequest', decision } })); }
    else { e.res.writeHead(200); e.res.end(); }
  } catch { /* the session is gone */ }
  cfg.onChange();
}

// ---------- what the person deciding sees ----------

function buildView(e) {
  const parts = []; let used = 0; let truncated = false; let hidden = 0;
  const clip = (v) => {
    const r = visible(v); hidden += r.hidden;
    const room = Math.max(0, MAX_TEXT - used);
    if (r.text.length > room) truncated = true;
    const t = r.text.slice(0, room); used += t.length;
    return t;
  };
  const add1 = (label, style, v) => { if (v != null && v !== '') parts.push({ label, style, text: clip(v) }); };
  const diff = (label, a, b) => add1(label, 'diff', lineDiff(String(a ?? '').replace(/\r\n/g, '\n'), String(b ?? '').replace(/\r\n/g, '\n')).join('\n'));
  const i = { ...e.input };
  const take = (k) => { const v = i[k]; delete i[k]; return typeof v === 'string' ? v : v == null ? null : JSON.stringify(v, null, 2); };
  let kind = 'tool'; let summary = ''; let questions;

  switch (e.tool) {
    case 'Bash': case 'PowerShell': {
      const c = take('command') || ''; summary = c; add1('Command', 'code', c); add1("Claude's description", 'text', take('description')); break;
    }
    case 'Edit': case 'MultiEdit': {
      const f = take('file_path') || ''; summary = f; add1('File', 'path', f);
      if (Array.isArray(i.edits)) { i.edits.forEach((x, n) => diff(`Change ${n + 1}${x && x.replace_all ? ' (every match)' : ''}`, x && x.old_string, x && x.new_string)); delete i.edits; }
      else { diff(i.replace_all ? 'Change (every match)' : 'Change', i.old_string, i.new_string); delete i.old_string; delete i.new_string; delete i.replace_all; }
      break;
    }
    case 'Write': {
      const f = take('file_path') || ''; summary = f; add1('File', 'path', f);
      let old = null; try { if (fs.statSync(f).size < 1 << 20) old = fs.readFileSync(f, 'utf8'); } catch { /* new file */ }
      if (old != null) { diff('Replaces the existing file', old, i.content); delete i.content; } else add1('New file', 'code', take('content'));
      break;
    }
    case 'WebFetch': summary = take('url') || ''; add1('Address', 'code', summary); add1('Looking for', 'text', take('prompt')); break;
    case 'AskUserQuestion': {
      kind = 'question';
      questions = (Array.isArray(i.questions) ? i.questions : []).slice(0, 10).map((q) => ({
        question: String(q.question || ''), header: String(q.header || ''), multiSelect: !!q.multiSelect,
        options: (Array.isArray(q.options) ? q.options : []).map((o) => ({ label: String(o.label || ''), description: String(o.description || '') })),
      }));
      delete i.questions; summary = questions[0] ? questions[0].question : 'A question'; break;
    }
    case 'ExitPlanMode': kind = 'plan'; summary = 'Approve the plan and start working'; add1('Plan', 'markdown', take('plan')); add1('Plan file', 'path', take('planFilePath')); break;
    default: summary = Object.keys(i).length ? JSON.stringify(i) : e.tool;
  }
  // Whatever isn't shown above is shown as is, so nothing in the request stays unseen.
  if (Object.keys(i).length) add1(parts.length ? 'Other options' : 'Details', 'code', JSON.stringify(i, null, 2));
  return {
    kind, tool: visible(e.tool).text, summary: visible(summary).text.replace(/\s+/g, ' ').slice(0, 300), parts, questions, truncated, hidden,
    digest: sha(JSON.stringify([e.id, e.sessionId, e.cwd, e.tool, e.input])).toString('hex'),
  };
}

const brief = (e) => ({ id: e.id, sessionId: e.sessionId, cwd: e.cwd, kind: e.view.kind, tool: e.view.tool, summary: e.view.summary, createdAt: e.createdAt, expiresAt: e.expiresAt });
function list() { return [...pending.values()].sort((a, b) => a.createdAt - b.createdAt).map(brief); }
function get(id) { const e = pending.get(id); return e ? { ...brief(e), mode: e.mode, ...e.view } : null; }

const err = (status, msg) => Object.assign(new Error(msg), { status });

// by: 'pc' or 'phone'. A phone must send back the digest of what it showed.
function answer(id, { decision, message, answers, digest } = {}, by = 'pc') {
  const e = pending.get(id);
  if (!e) throw err(410, 'This was already answered or has expired');
  if (by !== 'pc' && digest !== e.view.digest) throw err(409, 'The request on the PC is not the one shown here. Open it again.');
  if (decision === 'deny') {
    const why = String(message || '').trim().slice(0, 2000);
    finish(e, { behavior: 'deny', message: why ? `The user denied this and said: ${why}` : 'The user denied this.' });
    return brief(e);
  }
  if (decision !== 'allow') throw err(400, 'Bad decision');
  if (by !== 'pc' && e.view.truncated) throw err(403, 'This request is too long to show in full on the phone. Answer it on the PC.');
  if (e.view.kind === 'question') {
    const out = {};
    for (const q of e.view.questions) {
      const a = answers && typeof answers === 'object' ? answers[q.question] : null;
      if (typeof a !== 'string' || !a.trim()) throw err(400, 'Answer every question first');
      out[q.question] = a.trim().slice(0, 4000);
    }
    finish(e, { behavior: 'allow', updatedInput: { ...e.input, answers: out } });
  } else if (e.view.kind === 'plan') finish(e, { behavior: 'allow', updatedInput: e.input });
  else finish(e, { behavior: 'allow' });
  return brief(e);
}

// Answered with the keyboard, or the session ended: Claude Code doesn't tell the hook, but
// the session stops being "waiting" (or its status changes again), so drop the request.
// isJob: background runs have no terminal prompt; they end through dropSession().
function retire(liveList, isJob = () => false) {
  const now = Date.now();
  const by = new Map(liveList.map((l) => [l.sessionId, l]));
  for (const e of [...pending.values()]) {
    if (isJob(e.sessionId)) continue;
    const l = by.get(e.sessionId);
    if (l && l.status === 'waiting') {
      if (e.waitSince == null) e.waitSince = l.updatedAt || 0;
      else if ((l.updatedAt || 0) !== e.waitSince) finish(e, null);
    } else if (e.waitSince != null || now - e.createdAt > 10000) finish(e, null);
  }
}
function dropSession(sessionId) { for (const e of [...pending.values()]) if (e.sessionId === sessionId) finish(e, null); }

module.exports = { configure, ensure, stop, list, get, answer, retire, dropSession, settingsFile };
