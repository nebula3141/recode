'use strict';
// Core service for the desktop app: derived views over the session index, plus a
// small request router the renderer calls over IPC. Paired phones reach the same router
// through lib/remote.js, which only passes on an allowlisted subset (hooks.remote set).
const fs = require('fs');
const path = require('path');

const P = require('./paths');
const indexer = require('./indexer');
const live = require('./live');
const store = require('./store');
const launcher = require('./launch');
const { readTranscript } = require('./transcript');
const newproject = require('./newproject');
const updater = require('./update');
const { completeDir } = require('./complete');
const focus = require('./focus');
const remote = require('./remote');
const approvals = require('./approvals');
const jobs = require('./jobs');
const queue = require('./queue');
const changes = require('./changes');
const usage = require('./usage');

// ---------- derived views over the index ----------

const norm = (p) => (p ? path.resolve(p) : ''); // leaves "C:\" alone: "C:" would mean the current folder on C
const key = (p) => (process.platform === 'win32' ? norm(p).toLowerCase() : norm(p));
const existsCache = new Map();
function dirInfo(p) {
  const k = key(p);
  const hit = existsCache.get(k);
  if (hit && Date.now() - hit.at < 60000) return hit;
  let exists = false; let git = false; let claudeMd = false;
  try { exists = fs.statSync(p).isDirectory(); } catch { /* gone */ }
  if (exists) {
    git = fs.existsSync(path.join(p, '.git'));
    claudeMd = fs.existsSync(path.join(p, 'CLAUDE.md')) || fs.existsSync(path.join(p, '.claude', 'CLAUDE.md'));
  }
  const v = { at: Date.now(), exists, git, claudeMd };
  existsCache.set(k, v);
  return v;
}

function activeMs(segs) {
  let t = 0;
  for (const [a, b] of segs || []) t += Math.max(b - a, 60 * 1000); // a burst counts as at least a minute
  return t;
}

function tokens(s) {
  const u = { ...s.usage };
  if (s.pending) { u.in += s.pending.in; u.out += s.pending.out; u.cr += s.pending.cr; u.cw += s.pending.cw; }
  return u;
}

function topModel(models) {
  let best = null; let n = -1;
  for (const [m, c] of Object.entries(models || {})) if (c > n) { best = m; n = c; }
  return best;
}

function firstRealPrompt(prompts) {
  const p = (prompts || []).find((x) => !x.c);
  return p ? p.t : (prompts && prompts[0] ? prompts[0].t : null);
}

function lastRealPrompt(prompts) {
  for (let i = (prompts || []).length - 1; i >= 0; i--) if (!prompts[i].c) return prompts[i];
  return null;
}

function summarize(s, meta, continuedFrom) {
  const lp = lastRealPrompt(s.prompts);
  return {
    id: s.id,
    archived: false,
    title: meta.alias || s.customTitle || s.agentName || s.aiTitle || (firstRealPrompt(s.prompts) || '').slice(0, 90) || 'Untitled session',
    aiTitle: s.aiTitle, customTitle: s.customTitle, agentName: s.agentName,
    cwd: s.cwd || s.lastCwd, lastCwd: s.lastCwd,
    projectKey: key(s.cwd || s.lastCwd || s.projectDir),
    gitBranch: s.gitBranch && s.gitBranch !== 'HEAD' ? s.gitBranch : null,
    version: s.version, entrypoint: s.entrypoint, permissionMode: s.permissionMode,
    firstTs: s.firstTs, lastTs: s.lastTs || s.mtimeMs, lastUserTs: s.lastUserTs,
    activeMs: activeMs(s.segments), segments: s.segments,
    prompts: s.promptTotal, userMsgs: s.userMsgs, assistantMsgs: s.assistantMsgs, toolUses: s.toolUses,
    tokens: tokens(s), contextTokens: s.contextTokens, model: topModel(s.models),
    firstPrompt: (firstRealPrompt(s.prompts) || '').slice(0, 400),
    lastPrompt: ((lp && lp.t) || s.lastPrompt || '').slice(0, 400),
    awaySummary: s.awaySummary, awayTs: s.awayTs,
    compactions: s.compactions, subagents: s.subagents, errors: s.errors,
    remoteUrl: s.remoteUrl, continuedIn: s.continuedIn, continuedFrom: continuedFrom || null,
    linesAdded: s.linesAdded, linesRemoved: s.linesRemoved,
    files: s.files.length, artifacts: s.artifacts.length,
    size: s.size,
    pinned: !!meta.pinned, hidden: !!meta.hidden, note: meta.note || '', tags: meta.tags || [], alias: meta.alias || '',
  };
}

function archivedSessions(knownIds, metaAll) {
  const groups = new Map();
  for (const e of indexer.index.history.entries) {
    if (!e.s || knownIds.has(e.s)) continue;
    let g = groups.get(e.s);
    if (!g) { g = { id: e.s, cwd: e.p, prompts: [] }; groups.set(e.s, g); }
    g.prompts.push(e);
  }
  const out = [];
  const gap = 15 * 60 * 1000;
  for (const g of groups.values()) {
    const ts = g.prompts.map((p) => p.ts).filter(Boolean).sort((a, b) => a - b);
    const segs = [];
    for (const t of ts) { const l = segs[segs.length - 1]; if (l && t - l[1] <= gap) l[1] = t; else segs.push([t, t]); }
    const real = g.prompts.filter((p) => !p.t.startsWith('/') && !/^(exit|quit|clear)$/i.test(p.t.trim()));
    if (!real.length) continue; // only slash commands (e.g. a /resume picker) — not a real session
    const meta = metaAll[g.id] || {};
    out.push({
      id: g.id, archived: true,
      title: meta.alias || ((real[0] || g.prompts[0]).t || 'Untitled').slice(0, 90),
      cwd: g.cwd, lastCwd: g.cwd, projectKey: key(g.cwd),
      firstTs: ts[0] || null, lastTs: ts[ts.length - 1] || null, lastUserTs: ts[ts.length - 1] || null,
      activeMs: activeMs(segs), segments: segs,
      prompts: g.prompts.length, userMsgs: g.prompts.length, assistantMsgs: 0, toolUses: 0,
      tokens: { in: 0, out: 0, cr: 0, cw: 0 }, contextTokens: 0, model: null,
      firstPrompt: ((real[0] || g.prompts[0]).t || '').slice(0, 400),
      lastPrompt: ((real[real.length - 1] || g.prompts[g.prompts.length - 1]).t || '').slice(0, 400),
      files: 0, artifacts: 0, compactions: 0, subagents: 0,
      pinned: !!meta.pinned, hidden: !!meta.hidden, note: meta.note || '', tags: meta.tags || [], alias: meta.alias || '',
    });
  }
  return out;
}

// ---------- continuations ----------
// Claude Code sometimes carries a conversation on under a new session id: it writes a
// `continued-in` record into the old transcript and starts a new one. Usually the new
// transcript begins with a full copy of the old history (same messages, same timestamps);
// sometimes it starts from a summary instead. Either way it's one conversation, so the
// newest session (the "head") stands for the whole chain and earlier parts hang off it.

const hasMessages = (s) => s && s.userMsgs + s.assistantMsgs > 0;

// id -> head id, for every session that was continued into another indexed session.
function continuationHeads() {
  const idx = indexer.index.sessions;
  const heads = {};
  for (const s of Object.values(idx)) {
    if (!s.continuedIn) continue;
    let id = s.id; const seen = new Set();
    while (!seen.has(id) && idx[id] && idx[id].continuedIn && hasMessages(idx[idx[id].continuedIn])) { seen.add(id); id = idx[id].continuedIn; }
    if (id !== s.id) heads[s.id] = id;
  }
  return heads;
}

const headOf = (id) => continuationHeads()[id] || id;

// A part whose head starts no later than it did was copied into the head wholesale.
function isCopyOf(part, head) { return !!(head && head.firstTs && part.firstTs && head.firstTs <= part.firstTs); }

function mergeSegments(a, b) {
  const all = [...(a || []), ...(b || [])].map((x) => [x[0], x[1]]).sort((x, y) => x[0] - y[0]);
  const out = [];
  for (const sg of all) { const l = out[out.length - 1]; if (l && sg[0] <= l[1]) l[1] = Math.max(l[1], sg[1]); else out.push(sg); }
  return out;
}

// Fold an earlier part's own (non-copied) history into its head's summary.
function foldInto(head, part) {
  head.segments = mergeSegments(head.segments, part.segments);
  head.activeMs = activeMs(head.segments);
  if (part.firstTs && (!head.firstTs || part.firstTs < head.firstTs)) head.firstTs = part.firstTs;
  for (const k of ['prompts', 'userMsgs', 'assistantMsgs', 'toolUses', 'files', 'artifacts', 'compactions', 'subagents', 'errors']) head[k] = (head[k] || 0) + (part[k] || 0);
  for (const k of ['linesAdded', 'linesRemoved']) head[k] = (head[k] || 0) + (part[k] || 0);
  head.tokens = Object.fromEntries(Object.keys(head.tokens).map((k) => [k, (head.tokens[k] || 0) + (part.tokens[k] || 0)]));
  if (head.firstPrompt === '' && part.firstPrompt) head.firstPrompt = part.firstPrompt;
}

function buildSessions() {
  const metaAll = store.load().sessions;
  const idx = indexer.index.sessions;
  const all = Object.values(idx);
  const from = {};
  for (const s of all) if (s.continuedIn) from[s.continuedIn] = s.id;
  const heads = continuationHeads();
  // Skip transcripts with no conversation at all (e.g. a session opened and closed immediately).
  const summaries = new Map(all.filter(hasMessages).map((s) => [s.id, summarize(s, metaAll[s.id] || {}, from[s.id])]));

  const sessions = []; const earlier = [];
  for (const sm of summaries.values()) {
    const headId = heads[sm.id];
    if (!headId) { sessions.push(sm); continue; }
    sm.supersededBy = headId;
    sm.copied = isCopyOf(idx[sm.id], idx[headId]);
    earlier.push(sm);
  }
  for (const part of earlier) {
    const head = summaries.get(part.supersededBy);
    if (!head) continue;
    (head.parts = head.parts || []).push(part.id);
    if (!part.copied) foldInto(head, part);
  }
  const archived = archivedSessions(new Set(all.map((s) => s.id)), metaAll);
  return {
    sessions: sessions.concat(archived).sort((a, b) => (b.lastTs || 0) - (a.lastTs || 0)),
    earlier: earlier.sort((a, b) => (b.lastTs || 0) - (a.lastTs || 0)),
  };
}

// ~/.claude.json can be hundreds of KB; re-parse it only when it changes.
let knownProjects = { mtimeMs: -1, list: [] };
function readKnownProjects() {
  try {
    const st = fs.statSync(P.CLAUDE_JSON);
    if (st.mtimeMs !== knownProjects.mtimeMs) {
      const j = JSON.parse(fs.readFileSync(P.CLAUDE_JSON, 'utf8'));
      knownProjects = { mtimeMs: st.mtimeMs, list: Object.keys(j.projects || {}).map((p) => norm(p)) };
    }
  } catch { /* missing or mid-write: keep the last good list */ }
  return knownProjects.list;
}

function buildProjects(sessions, liveList) {
  const map = new Map();
  const ensure = (p) => {
    const k = key(p);
    if (!k) return null;
    let pr = map.get(k);
    if (!pr) { pr = { key: k, path: norm(p), name: path.basename(norm(p)) || norm(p), sessions: 0, resumable: 0, lastTs: 0, firstTs: 0, activeMs: 0, tokens: 0, prompts: 0, live: 0, lastSessionId: null }; map.set(k, pr); }
    return pr;
  };
  for (const s of sessions) {
    const pr = ensure(s.cwd);
    if (!pr) continue;
    pr.sessions++;
    if (!s.archived) pr.resumable++;
    if ((s.lastTs || 0) > pr.lastTs) { pr.lastTs = s.lastTs; pr.path = norm(s.cwd); if (!s.archived) pr.lastSessionId = s.id; }
    if (!pr.lastSessionId && !s.archived) pr.lastSessionId = s.id;
    if (s.firstTs && (!pr.firstTs || s.firstTs < pr.firstTs)) pr.firstTs = s.firstTs;
    pr.activeMs += s.activeMs || 0;
    pr.tokens += (s.tokens.out || 0) + (s.tokens.in || 0) + (s.tokens.cw || 0);
    pr.prompts += s.prompts || 0;
  }
  for (const l of liveList) { const pr = ensure(l.cwd); if (pr) pr.live++; }
  for (const p of readKnownProjects()) ensure(p);
  for (const c of store.load().created || []) { const pr = ensure(c.path); if (pr) { pr.created = true; if (!pr.lastTs) pr.lastTs = c.at; } }
  for (const e of indexer.index.history.entries) if (e.p) { const pr = ensure(e.p); if (pr && e.ts > pr.lastTs && !pr.sessions) pr.lastTs = e.ts; }
  const out = [...map.values()];
  for (const pr of out) Object.assign(pr, (({ exists, git, claudeMd }) => ({ exists, git, claudeMd }))(dirInfo(pr.path)));
  return out.sort((a, b) => (b.lastTs || 0) - (a.lastTs || 0));
}

function buildActivity() {
  const days = {};
  const hours = new Array(24).fill(0);
  const tools = {};
  const models = {};
  const idx = indexer.index.sessions;
  const heads = continuationHeads();
  for (const s of Object.values(idx)) {
    if (heads[s.id] && isCopyOf(s, idx[heads[s.id]])) continue; // its head already counts this history
    for (const [d, n] of Object.entries(s.days)) days[d] = (days[d] || 0) + n;
    for (const [h, n] of Object.entries(s.hours || {})) hours[h] += n;
    for (const [t, n] of Object.entries(s.tools || {})) tools[t] = (tools[t] || 0) + n;
    for (const [m, n] of Object.entries(s.models || {})) models[m] = (models[m] || 0) + n;
  }
  // Prompt history covers sessions whose transcripts were cleaned up.
  const histDays = {};
  for (const e of indexer.index.history.entries) if (e.ts) { const d = indexer.dayKey(e.ts); histDays[d] = (histDays[d] || 0) + 1; }
  return { days, histDays, hours, tools, models };
}

const isBackground = (l) => !!jobs.running(l.sessionId);
let liveCache = { at: 0, list: [] };
async function getLive() {
  if (Date.now() - liveCache.at < 1500) return liveCache.list;
  // A background run also registers as a running session; it is tracked in lib/jobs.js.
  liveCache = { at: Date.now(), list: (await live.liveSessions()).filter((l) => !isBackground(l)) };
  return liveCache.list;
}

async function fullState() {
  await indexer.scan();
  const liveList = await getLive();
  const { sessions, earlier } = buildSessions();
  const st = store.load();
  return {
    sessions,
    live: liveList,
    projects: buildProjects(sessions, liveList),
    earlier,
    activity: buildActivity(),
    settings: st.settings,
    presets: st.presets,
    launches: st.launches.slice(0, 30),
    meta: {
      rev: indexer.index.rev + store.rev(),
      claudeDir: P.CLAUDE_DIR,
      // Cached per command; never hold up the UI for more than a moment.
      claudeVersion: await Promise.race([launcher.getClaudeVersion(st.settings.claudePath), new Promise((r) => setTimeout(() => r(null), 1500))]),
      historyCount: indexer.index.history.entries.length,
      update: updater.status(),
      tools: { wt: !!launcher.tools.wt, pwsh: !!launcher.tools.pwsh, code: !!launcher.tools.code },
      platform: process.platform,
      now: Date.now(),
    },
    recovery: interruptedSessions(liveList),
    attention: attention(liveList),
    approvals: approvals.list(), jobs: jobs.list(), queue: queue.view(),
  };
}

function sessionDetail(id) {
  const s = indexer.index.sessions[id];
  const meta = store.load().sessions[id] || {};
  if (!s) {
    const prompts = indexer.index.history.entries.filter((e) => e.s === id).map((e) => ({ t: e.t, ts: e.ts, c: e.t.startsWith('/') ? 1 : 0 }));
    if (!prompts.length) return null;
    return { id, archived: true, prompts, files: [], artifacts: [], tools: {}, models: {}, commands: {}, meta };
  }
  return {
    id, archived: false, file: s.file, prompts: s.prompts, promptTotal: s.promptTotal, files: s.files, artifacts: s.artifacts,
    tools: s.tools, models: s.models, commands: s.commands, days: s.days, turnMs: s.turnMs, turns: s.turns,
    costUSD: s.costUSD, meta,
  };
}

function search(q) {
  const terms = String(q || '').toLowerCase().split(/\s+/).filter(Boolean);
  if (!terms.length) return [];
  const metaAll = store.load().sessions;
  const results = [];
  const test = (txt) => { const l = txt.toLowerCase(); return terms.every((t) => l.includes(t)); };
  const snippet = (txt) => {
    const l = txt.toLowerCase(); const i = l.indexOf(terms[0]);
    const a = Math.max(0, i - 60);
    return (a > 0 ? '…' : '') + txt.slice(a, a + 200).replace(/\s+/g, ' ') + (a + 200 < txt.length ? '…' : '');
  };
  for (const s of Object.values(indexer.index.sessions)) {
    const m = metaAll[s.id] || {};
    const head = [m.alias, s.customTitle, s.agentName, s.aiTitle, s.cwd, s.gitBranch, m.note, (m.tags || []).join(' '), s.awaySummary, s.id].filter(Boolean).join(' \n ');
    let score = 0; let snip = null; let hits = 0;
    if (test(head)) { score += 10; snip = test(s.awaySummary || '') ? snippet(s.awaySummary) : null; }
    for (const p of s.prompts) if (test(p.t)) { hits++; if (!snip) snip = snippet(p.t); }
    for (const f of s.files) if (test(f)) { hits++; if (!snip) snip = f; }
    score += hits;
    if (score) results.push({ id: s.id, score, hits, snippet: snip });
  }
  const groups = new Map();
  for (const e of indexer.index.history.entries) {
    if (!e.s || indexer.index.sessions[e.s] || !test(e.t + ' ' + (e.p || ''))) continue;
    const g = groups.get(e.s) || { id: e.s, score: 0, hits: 0, snippet: snippet(e.t) };
    g.score++; g.hits++; groups.set(e.s, g);
  }
  // A match in an earlier part of a continued conversation surfaces the conversation's head.
  const heads = continuationHeads();
  const best = new Map();
  for (const r of results) {
    const id = heads[r.id] || r.id;
    const cur = best.get(id);
    if (!cur || r.score > cur.score) best.set(id, { ...r, id, hits: (cur ? cur.hits : 0) + r.hits, score: Math.max(r.score, cur ? cur.score : 0) });
    else cur.hits += r.hits;
  }
  return [...best.values()].concat([...groups.values()]).sort((a, b) => b.score - a.score).slice(0, 200);
}

// ---------- attention (for the floating bubble) ----------
// "waiting": Claude is blocked on you (a permission prompt or dialog).
// "finished": Claude went from working to idle — your turn — until you open it or it works again.
// Only transitions seen while ReCode runs count, so sessions idle at startup aren't flagged.

const lastStatus = new Map(); // pid -> status
const finished = new Map();   // sessionId -> time it finished
const doneInBackground = new Map(); // sessionId -> { cwd, failed }: finished without a terminal

function sessionTitle(id, l) {
  const s = indexer.index.sessions[id];
  const meta = store.load().sessions[id] || {};
  const run = jobs.list().find((j) => j.sessionId === id && j.isNew); // a new session has no title yet
  const said = (s && firstRealPrompt(s.prompts)) || (run && run.prompt) || '';
  return meta.alias || (s && (s.customTitle || s.agentName || s.aiTitle)) || said.split('\n')[0].slice(0, 90) || (l && l.name) || path.basename((l && l.cwd) || '') || 'Claude Code';
}

function trackAttention(liveList) {
  const seen = new Set();
  for (const l of liveList) {
    seen.add(l.pid);
    const prev = lastStatus.get(l.pid);
    if (prev === 'busy' && l.status === 'idle') finished.set(l.sessionId, Date.now());
    if (l.status === 'busy' || l.status === 'waiting') finished.delete(l.sessionId);
    lastStatus.set(l.pid, l.status);
  }
  for (const pid of [...lastStatus.keys()]) if (!seen.has(pid)) lastStatus.delete(pid);
  const liveIds = new Set(liveList.map((l) => l.sessionId));
  const stale = Date.now() - 3 * 3600e3;
  for (const [id, t] of [...finished]) if ((!liveIds.has(id) && !doneInBackground.has(id)) || t < stale) { finished.delete(id); doneInBackground.delete(id); }
}

function attention(liveList, { includeFinished = true } = {}) {
  const items = [];
  for (const l of liveList) {
    const kind = l.status === 'waiting' ? 'waiting' : includeFinished && finished.has(l.sessionId) ? 'finished' : null;
    if (!kind) continue;
    items.push({
      kind, sessionId: l.sessionId, pid: l.pid, cwd: l.cwd, waitingFor: l.waitingFor,
      since: kind === 'finished' ? finished.get(l.sessionId) : l.updatedAt, title: sessionTitle(l.sessionId, l),
    });
  }
  // Background runs have no terminal: waiting while an approval is open, finished when done.
  const asks = approvals.list();
  const have = new Set(items.map((i) => i.sessionId));
  for (const a of asks) {
    if (have.has(a.sessionId)) continue;
    have.add(a.sessionId);
    items.push({ kind: 'waiting', sessionId: a.sessionId, pid: 0, cwd: a.cwd, waitingFor: a.kind === 'question' ? 'a question' : a.kind === 'plan' ? 'plan approval' : 'permission prompt', since: a.createdAt, title: sessionTitle(a.sessionId, { cwd: a.cwd }) });
  }
  if (includeFinished) for (const [id, d] of doneInBackground) {
    if (have.has(id) || !finished.has(id) || jobs.running(id)) continue;
    items.push({ kind: 'finished', sessionId: id, pid: 0, cwd: d.cwd, waitingFor: d.failed ? 'stopped with an error' : null, since: finished.get(id), title: sessionTitle(id, { cwd: d.cwd }) });
  }
  for (const i of items) { const mine = asks.filter((a) => a.sessionId === i.sessionId); if (mine.length) { i.approval = mine[0]; i.approvals = mine.length; } }
  // Blocked sessions first, then the longest-waiting.
  return items.sort((a, b) => (a.kind === b.kind ? (a.since || 0) - (b.since || 0) : a.kind === 'waiting' ? -1 : 1));
}

function acknowledge(sessionId) { finished.delete(sessionId); doneInBackground.delete(sessionId); kick(); }

async function focusLive(sessionId) {
  const l = (await getLive()).find((x) => x.sessionId === sessionId);
  if (!l) return 'none';
  acknowledge(sessionId);
  const s = indexer.index.sessions[sessionId] || {};
  const meta = store.load().sessions[sessionId] || {};
  return focus.focusSession(l.pid, { titles: [meta.alias, s.customTitle, s.agentName, s.aiTitle, l.name] });
}

// ---------- crash recovery ----------
// Sessions that were open when Claude Code, the terminal, ReCode or the PC went down.
// Two sources: session files Claude Code never got to remove (its process is gone), and
// ReCode's own snapshot of running sessions when ReCode itself didn't shut down cleanly.

const RECOVERY_DAYS = 14;
let previousSnapshot = null; // the snapshot from the previous run, captured at startup

function recoveryKey(e) { return `${e.sessionId}@${e.startedAt || e.pid || 0}`; }

function interruptedSessions(liveList) {
  const st = store.load();
  const dismissed = st.recovery.dismissed || {};
  const idx = indexer.index.sessions;
  const heads = continuationHeads();
  const liveIds = new Set(liveList.map((l) => l.sessionId));
  const cutoff = Date.now() - RECOVERY_DAYS * 86400000;
  const out = new Map();
  const consider = (e, at, source) => {
    if (!e || !e.sessionId || !at || at < cutoff) return;
    const id = heads[e.sessionId] || e.sessionId;
    const s = idx[id];
    if (!hasMessages(s)) return;                         // nothing to resume
    if (liveIds.has(id) || liveIds.has(e.sessionId) || jobs.running(id)) return; // already running again
    if ((stoppedAt.get(e.sessionId) || 0) >= at) return; // stopped on purpose a moment ago
    const key = recoveryKey(e);
    if (dismissed[key]) return;
    // You typed in it after it went down, so it was already picked up again.
    if (s.lastUserTs && s.lastUserTs > at + 60000) return;
    const cur = out.get(id);
    if (cur && cur.at >= at) { cur.keys.push(key); return; }
    out.set(id, { sessionId: id, keys: cur ? [...cur.keys, key] : [key], at, source, status: e.status || null, waitingFor: e.waitingFor || null, cwd: s.cwd || s.lastCwd || e.cwd, title: sessionTitle(id, e) });
  };
  for (const e of live.staleSessions()) consider(e, e.updatedAt || e.startedAt, 'stale');
  if (previousSnapshot && !previousSnapshot.clean) for (const e of previousSnapshot.sessions || []) consider(e, previousSnapshot.at, 'snapshot');
  return [...out.values()].sort((a, b) => b.at - a.at);
}

// ---------- live updates ----------

let lastSig = '';
let lastLiveSig = null;
let ticker = null;
let kick = () => {}; // run a tick soon, e.g. when an approval arrives
let emitJob = () => {};
function startTicker(emit, ms = 3000) {
  if (ticker) return;
  // One at a time: a slow scan must not overlap the next tick.
  let soon = null; let ticking = null; let again = false;
  const run = () => {
    if (ticking) { again = true; return; }
    ticking = tick().finally(() => { ticking = null; if (again) { again = false; kick(); } });
  };
  kick = () => { if (!soon) soon = setTimeout(() => { soon = null; run(); }, 60); };
  emitJob = (job) => emit({ job });
  const tick = async () => {
    try {
      const { changed } = await indexer.scan();
      liveCache.at = 0;
      const readAt = Date.now();
      const liveList = await getLive();
      await approvals.retire(liveList, (id) => !!jobs.running(id), readAt);
      await queue.tick();
      trackAttention(liveList);
      for (const l of liveList) { const id = headOf(l.sessionId); if (opening.get(id) < readAt) opening.delete(id); }
      const up = updater.status();
      const upd = up.available ? up.latest.version : '';
      const liveSig = JSON.stringify(liveList.map((l) => [l.pid, l.sessionId, l.status, l.waitingFor, l.name, l.updatedAt, l.remote, l.remoteUrl, l.extra]));
      const extra = pushed();
      const sig = JSON.stringify([upd, store.rev(), liveSig, [...finished.keys()], extra]);
      if (liveSig !== lastLiveSig) {
        lastLiveSig = liveSig;
        store.setLiveSnapshot(liveList.map(({ pid, sessionId, cwd, name, status, waitingFor, startedAt, updatedAt }) => ({ pid, sessionId, cwd, name, status, waitingFor, startedAt, updatedAt })));
      }
      if (changed || sig !== lastSig) {
        lastSig = sig;
        emit({ rev: indexer.index.rev + store.rev(), live: liveList, upd, attention: attention(liveList), ...extra });
      }
    } catch (e) { console.error('tick', e.message); }
  };
  ticker = setInterval(() => { if (!soon && !ticking) run(); }, ms);
}
function pushed() {
  return {
    approvals: approvals.list(),
    jobs: jobs.list().filter((j) => !j.endedAt).map(({ text, ...j }) => ({ ...j, text: '' })),
    queue: { waiting: queue.waiting(), rev: queueRev },
  };
}
let queueRev = 0;

function stopTicker() { if (ticker) clearInterval(ticker); ticker = null; }

// ---------- background runs ----------

// Claude Code asks "Trust this folder?" the first time it is used somewhere, but not in
// background runs. So those only work in folders where that has been settled already.
function assertKnownFolder(cwd) {
  if (!isKnownFolder(cwd)) throw new HttpError(400, 'Claude Code hasn\'t been used in this folder yet. Start a session there in a terminal once, so you can confirm you trust it.');
}
function isKnownFolder(cwd) {
  const k = key(cwd);
  if ((store.load().created || []).some((c) => key(c.path) === k)) return true; // ReCode made it, empty, because the user asked
  if (Object.values(indexer.index.sessions).some((s) => key(s.cwd || s.lastCwd) === k && hasMessages(s))) return true;
  try {
    const j = JSON.parse(fs.readFileSync(P.CLAUDE_JSON, 'utf8'));
    if (Object.entries(j.projects || {}).some(([p, v]) => key(p) === k && v && v.hasTrustDialogAccepted)) return true;
  } catch { /* none */ }
  return false;
}

async function openInTerminal(sessionId) { liveCache.at = 0; return (await getLive()).some((l) => headOf(l.sessionId) === sessionId) || isOpening(sessionId); }

// ---------- one terminal per session ----------
// Two copies of Claude Code on one session write over each other, and the second takes the
// Remote Control connection from the first ("another connection took over", code 4090). So a
// session that is open, or on its way, is never opened again unless asked for on this PC.

const OPENING_MS = 30000;      // from opening the terminal until Claude Code registers itself
const opening = new Map();     // head session id -> when its terminal was opened
const launchLocks = new Map(); // head session id -> the launch being worked on
const isOpening = (id) => { const t = opening.get(id); if (t && Date.now() - t < OPENING_MS) return true; opening.delete(id); return false; };

// What `claude --continue` would pick up in this folder.
function latestIn(cwd) {
  let best = null;
  for (const s of Object.values(indexer.index.sessions)) if (hasMessages(s) && key(s.cwd || s.lastCwd) === key(cwd) && (!best || (s.lastTs || 0) > (best.lastTs || 0))) best = s;
  return best && best.id;
}

async function stopCopies(l) {
  const pids = [l.pid, ...(l.extra || [])];
  const shells = await launcher.ownShells(pids);
  for (const pid of [...pids, ...shells]) await launcher.stopProcess(pid).catch(() => {});
  for (let i = 0; i < 25; i++) {
    liveCache.at = 0;
    if (!(await getLive()).some((x) => x.sessionId === l.sessionId)) { forgetStopped(l); return; }
    await new Promise((r) => setTimeout(r, 200));
  }
  throw new HttpError(500, 'Couldn\'t close the terminal this session is open in');
}

async function launchSession(o, settings) {
  const open = async () => {
    const r = await launcher.launch(o, settings);
    store.logLaunch({ mode: o.mode, sessionId: o.sessionId || null, cwd: o.cwd, how: r.how, title: o.title || null });
    return { ok: true, ...r };
  };
  const asked = o.mode === 'resume' ? o.sessionId : o.mode === 'continue' ? latestIn(o.cwd) : null;
  if (!asked) return open();
  const id = headOf(asked);
  const before = launchLocks.get(id);
  const work = (async () => {
    if (before) await before.catch(() => {});
    if (jobs.running(asked) || jobs.running(id)) throw new HttpError(409, 'Claude is still answering in this session in the background. Wait for it to finish or stop it first.');
    if (!o.copy) {
      liveCache.at = 0;
      const l = (await getLive()).find((x) => x.sessionId === asked || headOf(x.sessionId) === id);
      if (l && !o.restart) return { ok: true, already: 'running', how: 'open', sessionId: l.sessionId, pid: l.pid };
      if (l) await stopCopies(l);
      else if (isOpening(id)) return { ok: true, already: 'starting', how: 'open', sessionId: asked };
    }
    opening.set(id, Date.now()); // from here on a background reply is refused
    try {
      if (jobs.running(asked) || jobs.running(id)) throw new HttpError(409, 'Claude has just started answering in this session in the background. Wait for it to finish or stop it first.');
      const r = await open();
      opening.set(id, Date.now());
      return { ...r, sessionId: asked };
    } catch (e) { opening.delete(id); throw e; }
  })();
  launchLocks.set(id, work);
  try { return await work; } finally { if (launchLocks.get(id) === work) launchLocks.delete(id); }
}

async function startJob(o, origin) {
  let sessionId = o.sessionId || null; let cwd = o.cwd;
  if (sessionId) {
    sessionId = continuationHeads()[sessionId] || sessionId;
    cwd = sessionCwd(sessionId);
    if (!cwd) throw new HttpError(404, 'Session not found');
    if (await openInTerminal(sessionId)) throw new HttpError(409, 'This session is open in a terminal. Reply there, or use Remote Control, so two copies don\'t write to it.');
  }
  if (!cwd) throw new HttpError(400, 'Choose a folder');
  assertKnownFolder(cwd);
  const st = store.load().settings;
  const j = await jobs.start({
    sessionId, cwd, text: o.text, images: o.images, name: sessionId ? '' : o.name, origin,
    model: o.model || (sessionId ? '' : st.defaultModel), effort: o.effort || (sessionId ? '' : st.defaultEffort), permissionMode: o.permissionMode || 'default',
  });
  acknowledge(j.sessionId);
  return j;
}

// Stopping a run leaves its session file behind, which would look like a crash later on.
// (When ReCode itself quits during a run it is a real interruption, so that one stays.)
const stoppedAt = new Map(); // sessionId -> when it was stopped on purpose
function forgetStopped(l) {
  const { sessionId } = l;
  stoppedAt.set(sessionId, Date.now());
  if (l.startedAt || l.pid) store.dismissRecovery([recoveryKey(l)]);
  setTimeout(async () => {
    liveCache.at = 0; await getLive();
    const keys = live.staleSessions().filter((e) => e.sessionId === sessionId).map(recoveryKey);
    if (keys.length) store.dismissRecovery(keys);
  }, 5000).unref();
}

const liveStatus = (id) => (liveCache.list.find((l) => l.sessionId === id) || {}).status;
// Tasks may name an earlier part of a conversation that has continued under a new id since.
const eitherId = (id, test) => test(id) || test(headOf(id));
const sessionBusy = (id) => eitherId(id, (x) => !!jobs.running(x) || ['busy', 'waiting'].includes(liveStatus(x)));
function setupBackground() {
  approvals.configure({
    dataDir: P.DATA_DIR, onChange: () => kick(),
    accepts: (id) => !!jobs.running(id) || !!store.load().settings.remoteApprove,
  });
  jobs.configure({
    settings: () => store.load().settings,
    onEvent: (j) => { emitJob(j); if (j.endedAt) kick(); },
    onDone: (j, result) => {
      if (j.status !== 'stopped') { finished.set(j.sessionId, Date.now()); doneInBackground.set(j.sessionId, { cwd: j.cwd, failed: j.status === 'failed' }); }
      queue.jobDone(j, result);
      if (j.status === 'stopped') forgetStopped({ sessionId: j.sessionId });
      kick();
    },
    onLimits: (l) => {
      const w = l.unifiedWindows || {}; const pick = (x) => (x && typeof x.utilization === 'number' ? { utilization: x.utilization, resetsAt: x.resetsAt || null } : null);
      const v = { fiveHour: pick(w.five_hour), sevenDay: pick(w.seven_day), at: Date.now() };
      if (v.fiveHour || v.sevenDay) store.setLimits(v);
    },
  });
  queue.configure({
    dataDir: P.DATA_DIR,
    start: (t) => startJob({ ...t, name: '' }, 'queue'),
    isOpen: (id) => eitherId(id, (x) => !!liveStatus(x) || isOpening(x)),
    isBusy: sessionBusy,
    onChange: () => { queueRev++; kick(); },
  });
}

// Keeps the hook server up while phones may approve, so sessions opened earlier can use it.
function applySettings(st) { if (st.remoteApprove) approvals.ensure().catch((e) => console.error('approvals', e.message)); }

function usageReport(days) {
  const idx = indexer.index.sessions; const heads = continuationHeads();
  function* rows() {
    for (const s of Object.values(idx)) {
      if (heads[s.id] && isCopyOf(s, idx[heads[s.id]])) continue; // counted in its head
      const cwd = norm(s.cwd || s.lastCwd || s.projectDir); const k = key(cwd);
      for (const [day, m, t] of indexer.billRows(s)) yield { day, key: m, t, project: k, name: path.basename(cwd) || cwd };
    }
  }
  const n = Math.min(365, Math.max(1, Math.round(Number(days)) || 30));
  return { ...usage.report(rows(), { days: n, today: indexer.dayKey(Date.now()) }), limits: store.load().limits };
}

function sessionForReview(id) {
  const s = indexer.index.sessions[id];
  if (!s) throw new HttpError(404, 'Transcript not available');
  return { file: s.file, cwd: s.cwd || s.lastCwd };
}

// ---------- router ----------

function sessionCwd(id) {
  const s = indexer.index.sessions[id];
  return s ? (s.cwd || s.lastCwd) : null;
}

class HttpError extends Error { constructor(status, msg) { super(msg); this.status = status; } }

// hooks: { pickFolder(initial) -> path|null, quit() }
async function handle(method, pathname, query = {}, body = {}, hooks = {}) {
  const p = pathname; const m = method;
  let mm;
  if (m === 'GET') {
    if (p === '/api/state') return fullState();
    if ((mm = p.match(/^\/api\/session\/([\w-]+)$/))) {
      await indexer.scan();
      const d = sessionDetail(mm[1]);
      if (!d) throw new HttpError(404, 'Session not found');
      return d;
    }
    if ((mm = p.match(/^\/api\/session\/([\w-]+)\/transcript$/))) {
      const s = indexer.index.sessions[mm[1]];
      if (!s) throw new HttpError(404, 'Transcript not available');
      const data = await readTranscript(s.file);
      const limit = Number(query.limit || 0);
      const entries = limit && data.entries.length > limit ? data.entries.slice(-limit) : data.entries;
      return { total: data.entries.length, entries };
    }
    if ((mm = p.match(/^\/api\/session\/([\w-]+)\/(changes|diff|git|git-diff)$/))) {
      const s = sessionForReview(mm[1]); const opt = { hideSecrets: !!hooks.remote };
      if (mm[2] === 'changes') return changes.sessionChanges(s);
      if (mm[2] === 'diff') return changes.sessionDiff(s, query.file, opt);
      if (!s.cwd || !fs.existsSync(s.cwd)) return { repo: false, files: [], missing: true };
      return mm[2] === 'git' ? changes.gitStatus(s.cwd) : changes.gitDiff(s.cwd, query.file, opt);
    }
    if (p === '/api/approvals') return { items: approvals.list() };
    if ((mm = p.match(/^\/api\/approvals\/([0-9a-f]{32})$/))) {
      const a = approvals.get(mm[1]);
      if (!a) throw new HttpError(410, 'This was already answered or has expired');
      return { ...a, title: sessionTitle(a.sessionId, { cwd: a.cwd }) };
    }
    if (p === '/api/jobs') return { items: jobs.list() };
    if (p === '/api/queue') return queue.view();
    if (p === '/api/usage') { await indexer.scan(); return usageReport(query.days); }
    if (p === '/api/history') return { entries: indexer.index.history.entries };
    if (p === '/api/search') return { results: search(query.q) };
    if (p === '/api/complete-dir') {
      const projects = buildProjects(buildSessions().sessions, []).filter((x) => x.exists && x.sessions).map((x) => ({ path: x.path, name: x.name, sessions: x.sessions, lastTs: x.lastTs }));
      return completeDir(query.q, projects);
    }
    if (p === '/api/folders') {
      const { names, ...r } = await newproject.list(store.load().settings.projectsDir, query.path);
      const used = new Map(buildProjects(buildSessions().sessions, []).map((x) => [x.key, x.sessions]));
      return { ...r, known: isKnownFolder(r.full), sessions: used.get(key(r.full)) || 0, items: names.map((name) => { const f = path.join(r.full, name); return { name, sessions: used.get(key(f)) || 0, git: fs.existsSync(path.join(f, '.git')) }; }) };
    }
    if (p === '/api/update') return updater.status();
    if (p === '/api/recovery') return { items: interruptedSessions(await getLive()) };
    if (p === '/api/attention') return { items: attention(await getLive()) };
    if (p === '/api/remote' && !hooks.remote) return remote.status();
    throw new HttpError(404, 'Not found');
  }

  // Managing phone access is for this PC's own window only, never for a phone.
  if (p.startsWith('/api/remote')) {
    if (hooks.remote) throw new HttpError(403, 'Not available from a phone');
    return remoteAdmin(m, p, body);
  }

  const settings = store.load().settings;
  const by = hooks.remote ? 'phone' : 'pc';
  if ((mm = p.match(/^\/api\/approvals\/([0-9a-f]{32})$/))) return approvals.answer(mm[1], body, by);
  if (p === '/api/jobs') return startJob(body, by);
  if ((mm = p.match(/^\/api\/jobs\/([0-9a-f]{16})\/stop$/))) return jobs.stop(mm[1]);
  if (p === '/api/queue') {
    const t = { ...body, origin: by };
    if (t.sessionId) { t.sessionId = continuationHeads()[t.sessionId] || t.sessionId; t.cwd = sessionCwd(t.sessionId); if (!t.cwd) throw new HttpError(404, 'Session not found'); }
    if (!t.cwd) throw new HttpError(400, 'Choose a folder');
    assertKnownFolder(t.cwd);
    launcher.buildClaudeArgs({ model: t.model, permissionMode: t.permissionMode, effort: t.effort }); // throws on bad options
    await getLive();
    // It finished while you were writing the task: nothing left to wait for.
    if (t.when && t.when.kind === 'after' && !sessionBusy(t.when.sessionId) && (sessionCwd(t.when.sessionId) || jobs.list().some((j) => j.sessionId === t.when.sessionId))) t.when = { kind: 'next' };
    queue.add(t); return queue.view();
  }
  if (p === '/api/queue/pause') { queue.pause(!!body.paused); return queue.view(); }
  if ((mm = p.match(/^\/api\/queue\/([0-9a-f]{16})$/))) {
    if (body.action === 'stop') { const t = queue.view().tasks.find((x) => x.id === mm[1]); if (t && t.jobId) jobs.stop(t.jobId); } else queue.act(mm[1], String(body.action || ''));
    return queue.view();
  }
  if (p === '/api/launch' || p === '/api/command') {
    const o = { ...body };
    delete o.settingsFile;
    if (settings.remoteApprove && o.target !== 'desktop' && !/--settings\b/.test(String(o.extraArgs || ''))) o.settingsFile = await approvals.ensure();
    if ((o.mode === 'resume' || o.mode === 'fork') && !o.cwd) o.cwd = sessionCwd(o.sessionId);
    if (p === '/api/command') return { command: launcher.commandLine(o, settings), known: !o.cwd || isKnownFolder(o.cwd) };
    return launchSession(o, settings);
  }
  if (p === '/api/open') {
    if (body.kind === 'folder') await launcher.openFolder(body.path);
    else if (body.kind === 'editor') await launcher.openInEditor(body.path, settings.editor);
    else if (body.kind === 'reveal') await launcher.revealFile(body.path);
    else if (body.kind === 'claude-dir') await launcher.openFolder(P.CLAUDE_DIR);
    else throw new HttpError(400, 'Unknown kind');
    return { ok: true };
  }
  // A name and a place inside the projects folder, which only this PC can choose.
  if (p === '/api/projects') { const dir = newproject.create(settings.projectsDir, body.parent, body.name); existsCache.delete(key(dir)); store.addCreated(dir); return { path: dir, name: path.basename(dir) }; }
  if (p === '/api/pick-folder') return { path: hooks.pickFolder ? await hooks.pickFolder(body.initial) : await launcher.pickFolder(body.initial) };
  if (p === '/api/stop') {
    const pid = Number(body.pid);
    liveCache.at = 0;
    const l = (await getLive()).find((x) => x.pid === pid || (x.extra || []).includes(pid));
    if (!l) throw new HttpError(400, 'That process is not a running Claude Code session');
    await launcher.stopProcess(pid);
    liveCache.at = 0;
    forgetStopped(l); // stopped on purpose: not a crash to recover from
    return { ok: true };
  }
  if ((mm = p.match(/^\/api\/meta\/([\w-]+)$/))) return { meta: store.updateSessionMeta(mm[1], body) };
  if (p === '/api/open-url') {
    const url = String(body.url || '');
    if (!url.startsWith('https://')) throw new HttpError(400, 'Only https links can be opened');
    if (hooks.openExternal) hooks.openExternal(url);
    return { ok: true };
  }
  if (p === '/api/settings') {
    if (body && 'bubblePos' in body) store.setBubblePos(body.bubblePos);
    if (body && typeof body.projectsDir === 'string') body = { ...body, projectsDir: newproject.checkBase(body.projectsDir) };
    const s = store.updateSettings(body);
    indexer.setGapMinutes(s.gapMinutes);
    applySettings(s);
    if (hooks.onSettings) hooks.onSettings(s);
    return { settings: s };
  }
  if (p === '/api/presets' && m === 'POST') return { preset: store.savePreset(body) };
  if ((mm = p.match(/^\/api\/presets\/([\w-]+)$/)) && m === 'DELETE') { store.deletePreset(mm[1]); return { ok: true }; }
  if (p === '/api/rebuild') return { ok: true, ...(await indexer.rebuild()) };
  if (p === '/api/recovery/dismiss') {
    const keys = Array.isArray(body.keys) ? body.keys.map(String).slice(0, 500) : [];
    store.dismissRecovery(keys);
    return { items: interruptedSessions(await getLive()) };
  }
  if (p === '/api/focus') {
    const id = String(body.sessionId || '');
    if (!launcher.UUID.test(id)) throw new HttpError(400, 'Invalid session id');
    return { result: await focusLive(id) };
  }
  if (p === '/api/attention/ack') { acknowledge(String(body.sessionId || '')); return { ok: true }; }
  if (p === '/api/update/check') return updater.check(store.load().settings.updateChannel);
  if (p === '/api/update/install') {
    const r = await updater.install();
    if (r.action === 'open' && hooks.openExternal) hooks.openExternal(r.url);
    if (r.action === 'quit' && hooks.quit) setTimeout(hooks.quit, 400); // the installer takes over from here
    return r;
  }
  if (p === '/api/quit') { if (hooks.quit) setTimeout(hooks.quit, 100); return { ok: true }; }
  throw new HttpError(404, 'Not found');
}

function remoteAdmin(m, p, body) {
  if (p === '/api/remote/pair') return remote.startPairing();
  if (p === '/api/remote/pair/cancel') { remote.cancelPairing(); return { ok: true }; }
  if (p === '/api/remote/revoke') { if (!remote.revoke(String(body.id || ''))) throw new HttpError(404, 'No such phone'); return remote.status(); }
  if (p === '/api/remote/reset') { remote.resetIdentity(); return remote.status(); }
  throw new HttpError(404, 'Not found');
}

function init() {
  const st = store.load();
  // Keep last run's snapshot before this run starts overwriting it.
  previousSnapshot = st.recovery.snapshot ? JSON.parse(JSON.stringify(st.recovery.snapshot)) : null;
  indexer.setGapMinutes(st.settings.gapMinutes);
  setupBackground();
  applySettings(st.settings);
  return indexer.scan();
}

function shutdown() { stopTicker(); jobs.stopAll(); approvals.stop(); focus.stop(); store.markCleanExit(); }

module.exports = { activeJobs: jobs.active, handle, init, startTicker, stopTicker, shutdown, warmUpFocus: focus.warmUp, HttpError, updater, attention, getLive, focusLive, acknowledge };
