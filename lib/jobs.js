'use strict';
// Background runs: send a message to a session (or start a new one) without a terminal and
// stream the answer. Runs `claude -p` with stream-json; the message goes in on stdin, so it
// never touches a command line. Permission prompts go through lib/approvals.js.
const fs = require('fs');
const path = require('path');
const crypto = require('crypto');
const launcher = require('./launch');
const approvals = require('./approvals');

const KEEP = 50;               // finished runs kept for display
const TEXT_KEEP = 24000;       // characters of the message being written
const EMIT_MS = 200;
const IMAGE_TYPES = new Set(['image/png', 'image/jpeg', 'image/webp', 'image/gif']);

const cfg = { settings: () => ({}), onEvent: () => {}, onDone: () => {}, onLimits: () => {} };
function configure(o) { Object.assign(cfg, o); }

const jobs = new Map(); // id -> job, oldest first
const err = (status, msg) => Object.assign(new Error(msg), { status });

const running = (sessionId) => [...jobs.values()].find((j) => j.sessionId === sessionId && !j.endedAt) || null;
const pub = (j) => ({
  id: j.id, sessionId: j.sessionId, isNew: j.isNew, cwd: j.cwd, prompt: j.prompt, status: j.status, activity: j.activity, text: j.text,
  startedAt: j.startedAt, endedAt: j.endedAt, error: j.error, costUSD: j.costUSD, origin: j.origin,
});
const list = () => [...jobs.values()].reverse().map(pub);
const get = (id) => (jobs.has(id) ? pub(jobs.get(id)) : null);

function emit(j, now) {
  if (now) { clearTimeout(j.timer); j.timer = null; cfg.onEvent(pub(j)); return; }
  if (!j.timer) j.timer = setTimeout(() => { j.timer = null; cfg.onEvent(pub(j)); }, EMIT_MS);
}

function cleanImages(images) {
  if (images == null) return [];
  if (!Array.isArray(images) || images.length > 4) throw err(400, 'At most 4 images');
  return images.map((i) => {
    if (!i || !IMAGE_TYPES.has(i.mediaType) || typeof i.data !== 'string' || !/^[A-Za-z0-9+/]+={0,2}$/.test(i.data)) throw err(400, 'Unsupported image');
    return { type: 'image', source: { type: 'base64', media_type: i.mediaType, data: i.data } };
  });
}

// o: { sessionId? , cwd, text, images?, model?, permissionMode?, effort?, name?, origin? }
async function start(o) {
  const text = String(o.text || '').trim();
  const images = cleanImages(o.images);
  if (!text && !images.length) throw err(400, 'Write a message first');
  if (o.sessionId && !launcher.UUID.test(o.sessionId)) throw err(400, 'Invalid session id');
  if (o.sessionId && running(o.sessionId)) throw err(409, 'Claude is still working on your last message in this session');
  let isDir = false; try { isDir = fs.statSync(o.cwd).isDirectory(); } catch { /* missing */ }
  if (!isDir) throw err(400, `Folder not found: ${o.cwd || '(none)'}`);

  const j = {
    id: crypto.randomBytes(8).toString('hex'), sessionId: o.sessionId || crypto.randomUUID(), isNew: !o.sessionId, cwd: o.cwd,
    prompt: text.slice(0, 2000) || '[image]', status: 'running', activity: 'Starting', text: '', startedAt: Date.now(), endedAt: null,
    error: null, costUSD: null, origin: o.origin || 'pc', child: null, timer: null, result: '',
  };
  jobs.set(j.id, j); // reserve the session before anything async
  try {
    const settings = await approvals.ensure();
    const flags = launcher.buildClaudeArgs({ mode: 'new', model: o.model, permissionMode: o.permissionMode || 'default', effort: o.effort, name: o.name });
    const args = ['-p', '--input-format', 'stream-json', '--output-format', 'stream-json', '--verbose', '--include-partial-messages',
      j.isNew ? '--session-id' : '--resume', j.sessionId, '--settings', settings, ...flags];
    if (j.stopped) throw err(410, 'Stopped');
    j.child = launcher.spawnClaude(cfg.settings().claudePath, args, { cwd: o.cwd });
  } catch (e) { jobs.delete(j.id); throw e; }
  wire(j);
  j.child.stdin.on('error', () => {});
  j.child.stdin.write(JSON.stringify({ type: 'user', message: { role: 'user', content: [...images, ...(text ? [{ type: 'text', text }] : [])] } }) + '\n');
  emit(j, true);
  for (const [id, x] of jobs) { if (jobs.size <= KEEP) break; if (x.endedAt) jobs.delete(id); }
  return pub(j);
}

function wire(j) {
  let buf = ''; let stderr = '';
  j.child.stdout.setEncoding('utf8'); j.child.stderr.setEncoding('utf8');
  j.child.stdout.on('data', (d) => {
    buf += d; let n;
    while ((n = buf.indexOf('\n')) >= 0) { const line = buf.slice(0, n); buf = buf.slice(n + 1); if (line.trim()) { let o; try { o = JSON.parse(line); } catch { continue; } onLine(j, o); } }
  });
  j.child.stderr.on('data', (d) => { stderr = (stderr + d).slice(-4000); });
  j.child.on('error', (e) => end(j, e.code === 'ENOENT' ? 'Claude Code was not found. Check the Claude command in Settings.' : e.message));
  // Something Claude started can hold the output open after Claude has exited, and then "close"
  // doesn't come.
  j.child.on('exit', () => { setTimeout(() => finished(j.child.exitCode), 3000).unref(); });
  const finished = (code) => end(j, j.gotResult ? null : stderr.trim().split('\n').pop() || `Claude Code stopped early (exit code ${code})`);
  j.child.on('close', finished);
}

function onLine(j, o) {
  if (o.parent_tool_use_id) return; // a subagent's own messages
  if (o.type === 'stream_event') {
    const ev = o.event || {};
    if (ev.type === 'message_start') { j.text = ''; j.activity = 'Thinking'; emit(j); }
    else if (ev.type === 'content_block_delta' && ev.delta && ev.delta.type === 'text_delta') { j.text = (j.text + ev.delta.text).slice(-TEXT_KEEP); j.activity = 'Writing'; emit(j); }
  } else if (o.type === 'assistant') {
    for (const b of (o.message && o.message.content) || []) if (b.type === 'tool_use') { j.activity = `Using ${b.name}`; emit(j); }
  } else if (o.type === 'rate_limit_event') {
    if (o.rate_limit_info) cfg.onLimits(o.rate_limit_info);
  } else if (o.type === 'result') {
    j.gotResult = true;
    if (typeof o.total_cost_usd === 'number') j.costUSD = o.total_cost_usd;
    j.result = String(o.result || '');
    if (o.is_error || (o.subtype && o.subtype !== 'success')) j.failure = (j.result || (o.errors || []).join('; ') || o.subtype || 'Claude Code reported an error').slice(0, 1000);
    try { j.child.stdin.end(); } catch { /* closed */ }
    const c = j.child; setTimeout(() => { if (!j.endedAt) kill(c); }, 20000).unref(); // e.g. a server Claude left running
  }
}

function end(j, problem) {
  if (j.endedAt) return;
  j.endedAt = Date.now();
  j.error = j.stopped ? null : j.failure || problem || null;
  j.status = j.stopped ? 'stopped' : j.error ? 'failed' : 'done';
  j.activity = null;
  approvals.dropSession(j.sessionId);
  emit(j, true);
  cfg.onDone(pub(j), j.result);
}

const kill = (c) => { if (c && c.pid && c.exitCode == null) launcher.stopProcess(c.pid).catch(() => { try { c.kill(); } catch { /* gone */ } }); };
function stop(id) {
  const j = jobs.get(id);
  if (!j) throw err(404, 'No such run');
  if (!j.endedAt) { j.stopped = true; kill(j.child); }
  return pub(j);
}

function stopAll() { for (const j of jobs.values()) if (!j.endedAt) { j.stopped = true; kill(j.child); } }
const active = () => [...jobs.values()].filter((j) => !j.endedAt).length;

module.exports = { configure, start, stop, stopAll, list, get, running, active };
