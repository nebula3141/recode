'use strict';
// Task queue: prompts that run in the background one after another, at a set time, or once
// another session has finished. Kept on disk; only runs while ReCode runs.
const fs = require('fs');
const path = require('path');
const crypto = require('crypto');

const LATE_MS = 60 * 60 * 1000; // a timed task missed by more than this waits for you instead
const KEEP_DONE = 100;
const MAX_OPEN = 100;

const cfg = {
  dataDir: null,
  start: null,        // (task) -> job; throws if it can't start
  isOpen: () => false, // (sessionId) -> open in a terminal
  isBusy: () => false, // (sessionId) -> working or waiting for an answer, anywhere
  onChange: () => {},
};
function configure(o) { Object.assign(cfg, o); }

let state = null;
const file = () => path.join(cfg.dataDir, 'queue.json');
const err = (status, msg) => Object.assign(new Error(msg), { status });

function load() {
  if (state) return state;
  try { const raw = JSON.parse(fs.readFileSync(file(), 'utf8')); state = { tasks: Array.isArray(raw.tasks) ? raw.tasks : [], paused: !!raw.paused, pauseReason: raw.pauseReason || null }; }
  catch (e) {
    if (e.code !== 'ENOENT') { try { fs.copyFileSync(file(), `${file()}.unreadable-${Date.now()}`); } catch { /* ignore */ } }
    state = { tasks: [], paused: false, pauseReason: null };
  }
  for (const t of state.tasks) if (t.status === 'running') { t.status = 'interrupted'; t.endedAt = Date.now(); t.error = 'ReCode closed while this was running'; }
  return state;
}
function changed() {
  const done = state.tasks.filter((t) => t.endedAt);
  if (done.length > KEEP_DONE) { const drop = new Set(done.sort((a, b) => a.endedAt - b.endedAt).slice(0, done.length - KEEP_DONE)); state.tasks = state.tasks.filter((t) => !drop.has(t)); }
  try {
    fs.mkdirSync(cfg.dataDir, { recursive: true });
    fs.writeFileSync(file() + '.tmp', JSON.stringify(state, null, 2)); fs.renameSync(file() + '.tmp', file());
  } catch (e) { console.error('queue save failed:', e.message); }
  cfg.onChange();
}

function add(o) {
  load();
  const text = String(o.text || '').trim();
  if (!text) throw err(400, 'Write the task first');
  if (text.length > 20000) throw err(400, 'The task is too long');
  if (state.tasks.filter((t) => !t.endedAt).length >= MAX_OPEN) throw err(400, `At most ${MAX_OPEN} tasks can wait`);
  const when = o.when && o.when.kind ? o.when : { kind: 'next' };
  let w = { kind: 'next' };
  if (when.kind === 'at') {
    const at = Number(when.at);
    if (!Number.isFinite(at) || at < Date.now() - 60000 || at > Date.now() + 366 * 864e5) throw err(400, 'Pick a time in the future');
    w = { kind: 'at', at };
  } else if (when.kind === 'after') {
    const id = String(when.sessionId || '');
    if (!cfg.isBusy(id)) throw err(400, 'That session isn\'t working on anything right now');
    w = { kind: 'after', sessionId: id };
  } else if (when.kind !== 'next') throw err(400, 'Bad schedule');
  const t = {
    id: crypto.randomBytes(8).toString('hex'), text, sessionId: o.sessionId || null, cwd: o.cwd, model: o.model || '', permissionMode: o.permissionMode || '', effort: o.effort || '',
    when: w, status: 'queued', note: null, createdAt: Date.now(), startedAt: null, endedAt: null, error: null, result: null, jobId: null, ranIn: null, origin: o.origin || 'pc',
  };
  state.tasks.push(t); changed();
  return t;
}

const find = (id) => { const t = load().tasks.find((x) => x.id === id); if (!t) throw err(404, 'No such task'); return t; };

// action: 'run' (next, ignoring its schedule) | 'retry' | 'up' | 'down' | 'remove'
function act(id, action) {
  const t = find(id);
  const i = state.tasks.indexOf(t);
  if (action === 'remove') { if (t.status === 'running') throw err(409, 'Stop it first'); state.tasks.splice(i, 1); }
  else if (action === 'run') { if (t.status !== 'queued' && t.status !== 'missed') throw err(409, 'That task already ran'); t.when = { kind: 'next' }; t.status = 'queued'; t.endedAt = null; t.error = null; state.tasks.splice(i, 1); state.tasks.unshift(t); }
  else if (action === 'retry') { if (!t.endedAt) throw err(409, 'That task hasn\'t run yet'); Object.assign(t, { status: 'queued', when: { kind: 'next' }, endedAt: null, startedAt: null, error: null, result: null, jobId: null, note: null }); }
  else if (action === 'up' || action === 'down') {
    const open = state.tasks.map((x, n) => (x.status === 'queued' ? n : -1)).filter((n) => n >= 0);
    const at = open.indexOf(i); const other = open[at + (action === 'up' ? -1 : 1)];
    if (at >= 0 && other != null) { state.tasks[i] = state.tasks[other]; state.tasks[other] = t; }
  } else throw err(400, 'Bad action');
  changed();
  return t;
}

function pause(paused, reason = null) { load(); state.paused = !!paused; state.pauseReason = paused ? reason : null; changed(); }

// Timed tasks that came due while ReCode was here. If they still have to wait (another task is
// running, the queue is on hold, their session is open), they run late instead of being missed.
const due = new Set();

let busy = false;
async function tick(now = Date.now()) {
  load();
  if (busy) return;
  let dirty = false;
  for (const t of state.tasks) {
    if (t.status !== 'queued' || t.when.kind !== 'at' || now < t.when.at || due.has(t.id)) continue;
    if (now - t.when.at <= LATE_MS) due.add(t.id);
    else { t.status = 'missed'; t.endedAt = now; t.error = 'The PC was off or asleep, or ReCode was closed, at that time'; dirty = true; }
  }
  if (!state.paused && !state.tasks.some((t) => t.status === 'running')) {
    for (const t of state.tasks) {
      if (t.status !== 'queued') continue;
      if (t.when.kind === 'at' && now < t.when.at) continue;
      if (t.when.kind === 'after' && cfg.isBusy(t.when.sessionId)) continue;
      const note = t.sessionId && cfg.isOpen(t.sessionId) ? 'Waiting: this session is open in a terminal' : t.sessionId && cfg.isBusy(t.sessionId) ? 'Waiting: this session is still working' : null;
      if (note !== t.note) { t.note = note; dirty = true; }
      if (note) continue;
      busy = true; t.status = 'running'; t.startedAt = now; dirty = true;
      try { const j = await cfg.start(t); t.jobId = j.id; t.ranIn = j.sessionId; } catch (e) {
        // Its session was opened or got busy this very moment: wait for it like any other time.
        if (e.status === 409) Object.assign(t, { status: 'queued', startedAt: null, note: 'Waiting: this session is in use' }); else fail(t, e.message);
      }
      busy = false;
      break;
    }
  }
  if (dirty) changed();
}
function fail(t, msg) { t.status = 'failed'; t.error = msg; t.endedAt = Date.now(); state.paused = true; state.pauseReason = 'A task failed, so the rest are on hold'; }

function jobDone(job, result) {
  const t = load().tasks.find((x) => x.jobId === job.id && x.status === 'running');
  if (!t) return;
  if (job.status === 'failed') fail(t, job.error || 'Failed');
  else { t.status = job.status; t.endedAt = Date.now(); }
  t.result = String(result || '').slice(0, 2000) || null;
  changed();
}

const view = () => { const s = load(); return { paused: s.paused, pauseReason: s.pauseReason, tasks: s.tasks }; };
const waiting = () => load().tasks.filter((t) => t.status === 'queued').length;

module.exports = { configure, add, act, pause, tick, jobDone, view, waiting, _reset: () => { state = null; due.clear(); } };
