'use strict';
/* Working with Claude from inside ReCode: approvals, replies, change review, tasks, usage.
   Loaded before app.js; uses its state (S) and helpers only from functions called later. */

const A = { drafts: {}, images: {}, modes: {}, changes: {}, diffs: {}, usage: {}, sending: new Set(), diffing: new Set() };
const REPLY_MODES = [['default', 'Ask before acting'], ['acceptEdits', 'Accept file edits'], ['plan', 'Plan only']];

const jobOf = (id) => (S.data.jobs || []).find((j) => j.sessionId === id && !j.endedAt);
const isRunning = (id) => !!(liveOf(id) || jobOf(id));
const lastJobOf = (id) => (S.data.jobs || []).find((j) => j.sessionId === id);
const asksOf = (id) => (S.data.approvals || []).filter((a) => a.sessionId === id);
const titleOf = (id, cwd) => (S.byId.get(id) || {}).title || baseName(cwd) || 'New session';

function money(v) { return v >= 100 ? '$' + Math.round(v).toLocaleString() : v > 0 && v < 0.01 ? '<$0.01' : '$' + (v || 0).toFixed(2); }

// ---------- approvals ----------

const ASK_LABEL = { question: 'Claude has a question', plan: 'Claude has a plan ready' };
function askTitle(a) { return ASK_LABEL[a.kind] || { Bash: 'Run a command', PowerShell: 'Run a command', Edit: 'Edit a file', MultiEdit: 'Edit a file', Write: 'Write a file', WebFetch: 'Fetch a web page', NotebookEdit: 'Edit a notebook' }[a.tool] || `Use ${a.tool}`; }

function askCard(a, { inSession = false } = {}) {
  return `<div class="card ask">
    <div class="row" style="gap:8px"><span class="pill waiting"><span class="dot waiting"></span>${esc(askTitle(a))}</span>${inSession ? '' : `<button class="link ellipsis" data-act="open-convo" data-sid="${attr(a.sessionId)}">${esc(titleOf(a.sessionId, a.cwd))}</button>`}<span class="muted nowrap" style="margin-left:auto;font-size:12px">${esc(ago(a.createdAt))}</span></div>
    <div class="ask-sum ${a.kind === 'tool' ? 'mono' : ''}">${esc(a.summary)}</div>
    <div class="row" style="gap:8px">
      <button class="btn primary sm" data-act="ask-open" data-id="${a.id}">${a.kind === 'question' ? 'Answer' : 'Review'}</button>
      <button class="btn sm" data-act="ask-deny" data-id="${a.id}">Deny</button>
      ${liveOf(a.sessionId) ? `<button class="btn sm ghost" data-act="focus-term" data-sid="${attr(a.sessionId)}">${icon('terminal', 'sm')}Go to terminal</button>` : ''}
    </div></div>`;
}

function needsYou() {
  const asks = S.data.approvals || [];
  const has = new Set(asks.map((a) => a.sessionId));
  const waiting = S.data.live.filter((l) => l.status === 'waiting' && !has.has(l.sessionId));
  if (!asks.length && !waiting.length) return '';
  return `<section><h2 class="sec">Needs you <span class="muted">${asks.length + waiting.length}</span></h2><div class="stack" style="gap:10px">${asks.map((a) => askCard(a)).join('')}</div>${waiting.length ? `<div class="live-grid" style="margin-top:${asks.length ? 10 : 0}px">${waiting.map(liveCard).join('')}</div>` : ''}</section>`;
}

function workingNow() {
  const js = (S.data.jobs || []).filter((j) => !j.endedAt && !asksOf(j.sessionId).length);
  if (!js.length) return '';
  return `<section><h2 class="sec">Working in the background <span class="muted">${js.length}</span></h2><div class="card recent-list">${js.map((j) => `<div class="li-job" data-act="open-convo" data-sid="${attr(j.sessionId)}" role="button" tabindex="0"><span class="dot busy"></span><span class="ellipsis"><b>${esc(titleOf(j.sessionId, j.cwd))}</b> <span class="muted">› ${esc(j.prompt)}</span></span><span class="muted nowrap">${esc(j.activity || '')}</span><button class="btn sm" data-act="job-stop" data-id="${j.id}">${icon('stop', 'sm')}Stop</button></div>`).join('')}</div></section>`;
}

function diffHtml(lines) {
  return `<div class="diff">${lines.map((l) => `<div class="${l[0] === '+' ? 'add' : l[0] === '-' ? 'del' : l.startsWith('@@') ? 'hunk' : ''}">${esc(l) || ' '}</div>`).join('')}</div>`;
}

function askPart(p) {
  const body = p.style === 'diff' ? diffHtml(p.text.split('\n')) : p.style === 'markdown' ? `<div class="md">${md(p.text)}</div>` : p.style === 'text' ? `<div>${esc(p.text)}</div>` : `<pre class="ask-code">${esc(p.text)}</pre>`;
  return `<div><div class="lab ask-lab">${esc(p.label)}</div>${body}</div>`;
}

async function askDialog(id) {
  let a;
  try { a = await api('/api/approvals/' + id); } catch (e) { toast(e.message, 'err'); return; }
  const qs = a.questions || [];
  const m = openModal(`
    <div class="mh"><div style="min-width:0"><h3>${esc(askTitle(a))}</h3><p class="ellipsis">${esc(a.title)} · ${esc(a.cwd)}</p></div><button class="btn ghost icon x" data-close aria-label="Close">${icon('x')}</button></div>
    <div class="mb">
      ${a.hidden ? `<div class="err-box">This request contains ${plural(a.hidden, 'invisible character')}, shown as ⟨U+…⟩. That can be used to disguise what it does, so read it closely.</div>` : ''}
      ${a.truncated ? '<div class="err-box">This request is very long and is not shown in full. Check it in the terminal if you are unsure.</div>' : ''}
      ${qs.map((q, i) => `<fieldset class="ask-q" data-q="${i}"><legend>${esc(q.question)}</legend>
        ${q.options.map((o) => `<label class="check"><input type="${q.multiSelect ? 'checkbox' : 'radio'}" name="q${i}" value="${attr(o.label)}"><span><b>${esc(o.label)}</b>${o.description ? `<span class="muted"> ${esc(o.description)}</span>` : ''}</span></label>`).join('')}
        <input class="input" data-other placeholder="Or type your own answer" aria-label="Your own answer"></fieldset>`).join('')}
      ${a.parts.map(askPart).join('')}
      ${a.kind === 'question' ? '' : `<div class="field"><label for="ask-why">If you deny it, tell Claude why (optional)</label><input id="ask-why" class="input" placeholder="Use the staging database instead"></div>`}
    </div>
    <div class="mf"><span class="muted" style="font-size:12px">${a.kind === 'question' ? '' : 'Allows this one request only.'}</span><span class="sp"></span><button class="btn" id="ask-no">${a.kind === 'plan' ? 'Keep planning' : a.kind === 'question' ? 'Skip' : 'Deny'}</button><button class="btn primary" id="ask-yes">${a.kind === 'question' ? 'Send answer' : a.kind === 'plan' ? 'Approve plan' : 'Allow once'}</button></div>`);
  let sending = false;
  const send = async (body) => {
    if (sending) return;
    sending = true; const bs = m.el.querySelectorAll('#ask-no, #ask-yes'); bs.forEach((b) => { b.disabled = true; });
    try { await api('/api/approvals/' + id, { body: { digest: a.digest, ...body } }); m.close(); dropAsk(id); } catch (e) { toast(e.message, 'err'); if (/already/.test(e.message)) { m.close(); dropAsk(id); } }
    finally { sending = false; bs.forEach((b) => { b.disabled = false; }); }
  };
  m.el.querySelector('#ask-no').onclick = () => { const w = m.el.querySelector('#ask-why'); send({ decision: 'deny', message: w ? w.value : '' }); };
  m.el.querySelector('#ask-yes').onclick = () => {
    if (a.kind !== 'question') return send({ decision: 'allow' });
    const answers = {};
    for (const f of m.el.querySelectorAll('.ask-q')) {
      const own = f.querySelector('[data-other]').value.trim();
      const v = own || [...f.querySelectorAll('input:checked')].map((x) => x.value).join(', ');
      if (!v) { toast('Answer every question first', 'err'); return; }
      answers[qs[Number(f.dataset.q)].question] = v;
    }
    send({ decision: 'allow', answers });
  };
  // Focus must not land on "Allow", so a stray Enter can't approve something unread.
  setTimeout(() => { const x = m.el.querySelector(qs.length ? '.ask-q input' : '#ask-why'); if (x) x.focus(); else m.el.querySelector('#ask-no').focus(); }, 10);
}
function dropAsk(id) { S.data.approvals = S.data.approvals.filter((a) => a.id !== id); render(); }

// ---------- replying ----------

function composer(s) {
  const l = liveOf(s.id); const j = jobOf(s.id); const asks = asksOf(s.id);
  const askHtml = asks.length ? `<div class="stack" style="gap:8px">${asks.map((a) => askCard(a, { inSession: true })).join('')}</div>` : '';
  if (l) return `<div class="composer">${askHtml}<div class="row muted" style="gap:10px;font-size:13px"><span class="grow">This session is open in a terminal, so write to it there.</span>${s.remoteUrl ? `<a class="btn sm" href="${attr(s.remoteUrl)}" target="_blank" rel="noopener">${icon('globe', 'sm')}Remote Control</a>` : ''}<button class="btn sm primary" data-act="focus-term" data-sid="${s.id}">${icon('terminal', 'sm')}Go to terminal</button></div></div>`;
  if (j) return `<div class="composer">${askHtml}<div class="row" style="gap:10px"><span class="dot busy"></span><span class="grow muted" id="job-act">${esc(asks.length ? 'Waiting for your answer' : j.activity || 'Working')}</span><button class="btn sm" data-act="job-stop" data-id="${j.id}">${icon('stop', 'sm')}Stop</button></div></div>`;
  const last = lastJobOf(s.id); const imgs = A.images[s.id] || []; const mode = A.modes[s.id] || 'default';
  return `<div class="composer">
    ${last && last.error ? `<div class="err-box">${esc(last.error)}</div>` : ''}
    ${imgs.length ? `<div class="row" style="gap:6px">${imgs.map((im, i) => `<button class="thumb" data-act="img-drop" data-sid="${s.id}" data-i="${i}" data-tip="Remove"><img alt="Attached picture" src="data:${im.mediaType};base64,${im.data}"></button>`).join('')}</div>` : ''}
    <textarea id="reply-${s.id}" class="input" rows="3" data-reply="${s.id}" placeholder="Reply to Claude… (paste a picture to attach it)">${esc(A.drafts[s.id] || '')}</textarea>
    <div class="row" style="gap:8px"><select id="reply-mode" class="select" data-reply-mode="${s.id}" aria-label="What Claude may do">${REPLY_MODES.map(([v, t]) => `<option value="${v}" ${mode === v ? 'selected' : ''}>${t}</option>`).join('')}</select><span class="muted" style="font-size:12px">Runs in the background, no terminal.</span><span class="sp" style="flex:1"></span><button class="btn" data-act="reply-queue" data-sid="${s.id}">Add to tasks</button><button class="btn primary" data-act="reply-send" data-sid="${s.id}" ${A.sending.has(s.id) ? 'disabled' : ''}>Send <kbd>Ctrl ↵</kbd></button></div>
  </div>`;
}

// What the run has said so far, until the transcript on disk catches up.
function streamHtml(s, entries) {
  const j = lastJobOf(s.id);
  if (!j || (j.endedAt && Date.now() - j.endedAt > 15000)) return '';
  const tail = entries.slice(-12); let html = '';
  if (!tail.some((e) => e.k === 'user' && (e.ts || 0) >= j.startedAt - 2000)) html += `<div class="msg user"><div class="mh"><span>You</span></div>${esc(j.prompt)}</div>`;
  const said = (j.text || '').trim();
  const shown = said && tail.some((e) => e.k === 'assistant' && e.text.trim().endsWith(said));
  html += `<div id="stream" data-sid="${s.id}" ${!said || shown ? 'hidden' : ''} class="msg assistant"><div class="mh"><span>Claude</span></div><div class="md">${md(said)}</div></div>`;
  return html;
}

async function sendReply(id) {
  const draft = A.drafts[id] || ''; const text = draft.trim(); const images = A.images[id] || [];
  if ((!text && !images.length) || A.sending.has(id)) return;
  A.sending.add(id); const sent = new Set(images);
  try {
    const j = await api('/api/jobs', { body: { sessionId: id, text, images: [...images], permissionMode: A.modes[id] || 'default' } });
    // Keep what was typed or attached while this was being sent.
    if ((A.drafts[id] || '') === draft) { delete A.drafts[id]; const el = document.getElementById('reply-' + id); if (el) el.value = ''; }
    if (A.images[id]) A.images[id] = A.images[id].filter((x) => !sent.has(x));
    upsertJob(j); S.tab = 'convo'; S.scrolledConvo = null;
  } catch (e) { toast(e.message, 'err'); } finally { A.sending.delete(id); render(); }
}

function upsertJob(j) { const list = S.data.jobs || (S.data.jobs = []); const i = list.findIndex((x) => x.id === j.id); if (i >= 0) list[i] = j; else list.unshift(j); }

// A run moved on: patch the streaming message in place, re-render only when its state changes.
function onJob(j) {
  const old = (S.data.jobs || []).find((x) => x.id === j.id);
  upsertJob(j);
  if (!old || old.status !== j.status) { render(); return; }
  const el = document.getElementById('stream'); const act = document.getElementById('job-act');
  if (S.route.arg !== j.sessionId || !el) return;
  const pane = document.querySelector('.pane.detail'); const atEnd = pane && pane.scrollHeight - pane.scrollTop - pane.clientHeight < 80;
  if (act && !asksOf(j.sessionId).length) act.textContent = j.activity || 'Working';
  el.hidden = !j.text.trim(); el.querySelector('.md').innerHTML = md(j.text);
  if (atEnd) pane.scrollTop = pane.scrollHeight;
}

function addImages(id, files) {
  for (const f of files) {
    if (!/^image\/(png|jpeg|webp|gif)$/.test(f.type)) continue;
    if (f.size > 4 << 20) { toast('Pictures can be at most 4 MB', 'err'); continue; }
    const r = new FileReader();
    r.onload = () => { const list = A.images[id] = A.images[id] || []; if (list.length < 4) list.push({ mediaType: f.type, data: String(r.result).split(',')[1] }); render(); };
    r.readAsDataURL(f);
  }
}

// ---------- changes ----------

function loadChanges(s) {
  const c = A.changes[s.id];
  if (c && (c.loading || (c.size === s.size && Date.now() - c.at < 15000))) return;
  A.changes[s.id] = { ...(c || {}), loading: true };
  Promise.all([api(`/api/session/${s.id}/changes`), api(`/api/session/${s.id}/git`).catch((e) => ({ error: e.message, files: [] }))])
    .then(([edits, git]) => { for (const [k, d] of Object.entries(A.diffs)) if (k.startsWith(s.id + ':git:') || (k.startsWith(s.id) && c && c.size !== s.size)) d.stale = true; A.changes[s.id] = { edits, git, size: s.size, at: Date.now() }; })
    .catch((e) => { A.changes[s.id] = { error: e.message, size: s.size, at: Date.now() }; })
    .finally(() => { if (S.route.arg === s.id && S.tab === 'files') render(); });
}

function changeRow(s, kind, f, label, meta) {
  const k = `${s.id}:${kind}:${f.path}`; const d = A.diffs[k];
  const full = kind === 'edit' ? f.path : `${A.changes[s.id].git.root}\\${f.path.replace(/\//g, '\\')}`;
  return `<details class="tool change" data-k="${attr(k)}" data-diff="${kind}" data-file="${attr(f.path)}" data-sid="${s.id}"><summary>${icon('file', 'xs')}<span class="sum" style="color:var(--text)" data-tip="${attr(full)}">${esc(label)}</span>${meta}
      <span class="acts">${S.data.meta.tools.code ? `<button class="btn ghost sm icon" data-act="open-editor" data-path="${attr(full)}" data-tip="Open in editor">${icon('code', 'sm')}</button>` : ''}<button class="btn ghost sm icon" data-act="reveal" data-path="${attr(full)}" data-tip="Show in Explorer">${icon('folder', 'sm')}</button></span></summary>
    ${!d ? '<div class="muted" style="padding:10px">Loading…</div>' : d.error ? `<div class="muted" style="padding:10px">${esc(d.error)}</div>` : `${d.note ? `<div class="muted" style="padding:10px">${esc(d.note)}</div>` : ''}${diffHtml(d.lines)}${d.truncated ? '<div class="muted" style="padding:10px">Too long to show in full.</div>' : ''}`}</details>`;
}

function detailChanges(s) {
  loadChanges(s);
  const c = A.changes[s.id];
  if (!c || (!c.edits && !c.error)) return '<div class="muted">Loading changes…</div>';
  if (c.error) return `<div class="muted">${esc(c.error)}</div>`;
  const pm = (f) => `<span class="tnum nowrap"><span style="color:var(--live)">+${f.adds}</span> <span style="color:var(--danger)">−${f.dels}</span></span>`;
  const g = c.git; const ST = { new: 'New', changed: 'Changed', deleted: 'Deleted', renamed: 'Renamed', conflict: 'Conflict' };
  return `<section><h2 class="sec">Edited by Claude in this session <span class="muted">${c.edits.files.length}</span></h2>
      ${c.edits.files.length ? `<div class="tool-group">${c.edits.files.map((f) => changeRow(s, 'edit', f, f.name, `${f.created ? '<span class="chip">New</span>' : ''}${pm(f)}`)).join('')}</div>` : '<div class="muted">No file edits recorded. Changes made by shell commands show up under Git.</div>'}</section>
    <section><h2 class="sec">Git, right now ${g.repo ? `<span class="muted">${esc(g.branch || '')}${g.ahead ? ` · ${g.ahead} to push` : ''}${g.behind ? ` · ${g.behind} to pull` : ''}</span>` : ''}</h2>
      ${g.error ? `<div class="muted">${esc(g.error)}</div>` : !g.repo ? '<div class="muted">This folder isn\'t a Git repository.</div>' : g.files.length ? `<div class="tool-group">${g.files.map((f) => changeRow(s, 'git', f, (f.from ? f.from + ' → ' : '') + f.path, `${f.staged ? '<span class="chip">Staged</span>' : ''}<span class="chip">${ST[f.state]}</span>`)).join('')}</div>${g.more ? `<div class="muted">and ${g.more} more</div>` : ''}` : '<div class="muted">No uncommitted changes.</div>'}</section>`;
}

document.addEventListener('toggle', async (e) => {
  const d = e.target;
  if (!d.matches || !d.matches('details[data-diff]') || !d.open) return;
  const { k, sid, file, diff } = d.dataset;
  // An out-of-date diff stays on screen until the new one is here.
  if ((A.diffs[k] && !A.diffs[k].stale) || A.diffing.has(k)) return;
  A.diffing.add(k);
  try { A.diffs[k] = await api(`/api/session/${sid}/${diff === 'git' ? 'git-diff' : 'diff'}?file=${encodeURIComponent(file)}`); } catch (err) { A.diffs[k] = { error: err.message }; }
  A.diffing.delete(k);
  render();
}, true);

// ---------- tasks ----------

const TASK_LABEL = { queued: 'Waiting', running: 'Running', done: 'Done', failed: 'Failed', stopped: 'Stopped', interrupted: 'Interrupted', missed: 'Missed' };
function whenText(t) { return t.when.kind === 'at' ? `at ${fmtDateTime(t.when.at)}` : t.when.kind === 'after' ? `after "${titleOf(t.when.sessionId)}" finishes` : 'next in line'; }

function viewTasks() {
  const q = S.data.queue || { tasks: [] };
  const open = q.tasks.filter((t) => !t.endedAt); const done = q.tasks.filter((t) => t.endedAt).sort((a, b) => b.endedAt - a.endedAt);
  const row = (t) => `<div class="card task">
    <div class="row" style="gap:8px"><span class="pill ${t.status === 'running' ? 'busy' : t.status === 'done' ? 'idle' : ''}">${TASK_LABEL[t.status]}</span><span class="muted ellipsis">${t.sessionId ? esc(titleOf(t.sessionId, t.cwd)) : `New session in ${esc(baseName(t.cwd))}`} · ${esc(t.endedAt ? ago(t.endedAt) : t.status === 'running' ? 'started ' + ago(t.startedAt) : whenText(t))}</span>
      <span class="row" style="margin-left:auto;gap:4px">
        ${t.status === 'queued' ? `<button class="btn sm ghost" data-act="task" data-do="up" data-id="${t.id}">Move up</button><button class="btn sm" data-act="task" data-do="run" data-id="${t.id}">Run next</button>` : ''}
        ${t.status === 'running' ? `<button class="btn sm" data-act="task" data-do="stop" data-id="${t.id}">${icon('stop', 'sm')}Stop</button>` : ''}
        ${t.ranIn ? `<button class="btn sm" data-act="open-convo" data-sid="${t.ranIn}">Open</button>` : ''}
        ${t.endedAt && t.status !== 'done' ? `<button class="btn sm" data-act="task" data-do="retry" data-id="${t.id}">Run again</button>` : ''}
        ${t.status !== 'running' ? `<button class="btn sm ghost icon" data-act="task" data-do="remove" data-id="${t.id}" data-tip="Remove" aria-label="Remove">${icon('trash', 'sm')}</button>` : ''}
      </span></div>
    <div class="task-t">${esc(t.text)}</div>
    ${t.note ? `<div class="muted" style="font-size:12px">${esc(t.note)}</div>` : ''}${t.error ? `<div class="err-box">${esc(t.error)}</div>` : ''}${t.result ? `<div class="muted task-r">${esc(t.result)}</div>` : ''}</div>`;
  return `<div class="page">
    <div class="page-h"><div><h1>Tasks</h1><p>Prompts Claude works through in the background, one at a time. ReCode has to be running.</p></div>
      <div class="actions"><button class="btn" data-act="tasks-pause" data-v="${q.paused ? '' : '1'}">${q.paused ? `${icon('play', 'sm')}Resume` : 'Pause'}</button><button class="btn primary" data-act="task-new">${icon('plus')}New task</button></div></div>
    ${q.paused ? `<div class="banner" style="margin:0 0 16px">${icon('clock')}<span class="grow">${esc(q.pauseReason || 'Paused. Nothing new starts until you resume.')}</span><button class="btn sm" data-act="tasks-pause">Resume</button></div>` : ''}
    <div class="stack" style="gap:10px">${open.length ? open.map(row).join('') : emptyBox('No tasks waiting', '<div>Add one now, or schedule it for tonight.</div>')}</div>
    ${done.length ? `<h2 class="sec" style="margin-top:28px">Finished <span class="muted">${done.length}</span></h2><div class="stack" style="gap:10px">${done.map(row).join('')}</div>` : ''}
  </div>`;
}

function taskDialog(init = {}) {
  const busy = [...S.data.live.filter((l) => l.status === 'busy' || l.status === 'waiting').map((l) => l.sessionId), ...(S.data.jobs || []).filter((j) => !j.endedAt).map((j) => j.sessionId)];
  const s = init.sessionId ? S.byId.get(init.sessionId) : null;
  const later = new Date(Date.now() + HOUR); later.setMinutes(0, 0, 0); const local = new Date(later - later.getTimezoneOffset() * MIN).toISOString().slice(0, 16);
  const m = openModal(`
    <div class="mh"><div><h3>New task</h3><p>${s ? 'Continues ' + esc(s.title) : 'Starts a new session in the folder you choose.'}</p></div><button class="btn ghost icon x" data-close aria-label="Close">${icon('x')}</button></div>
    <div class="mb">
      ${s ? '' : `<div class="field"><label for="t-cwd">Project</label><select id="t-cwd" class="select">${S.data.projects.filter((p) => p.exists && p.sessions).map((p) => `<option value="${attr(p.path)}">${esc(p.name)} — ${esc(p.path)}</option>`).join('')}</select></div>`}
      <div class="field"><label for="t-text">What should Claude do?</label><textarea id="t-text" class="input" rows="5" autofocus>${esc(init.text || '')}</textarea></div>
      <div class="fields-2">
        <div class="field"><label for="t-when">When</label><select id="t-when" class="select"><option value="next">Next in line</option><option value="at">At a set time</option>${busy.length ? '<option value="after">After a session finishes</option>' : ''}</select></div>
        <div class="field" id="t-at-f" hidden><label for="t-at">Time</label><input id="t-at" type="datetime-local" class="input" value="${local}"></div>
        <div class="field" id="t-after-f" hidden><label for="t-after">Session</label><select id="t-after" class="select">${[...new Set(busy)].map((id) => `<option value="${attr(id)}">${esc(titleOf(id))}</option>`).join('')}</select></div>
        <div class="field"><label for="t-mode">What Claude may do</label><select id="t-mode" class="select">${REPLY_MODES.map(([v, t]) => `<option value="${v}" ${s && A.modes[s.id] === v ? 'selected' : ''}>${t}</option>`).join('')}</select></div>
      </div>
      ${s && (A.images[s.id] || []).length ? '<div class="err-box">Tasks can\'t include pictures. The ones you attached stay with your reply.</div>' : ''}
      <span class="hint">If Claude asks for permission while a task runs, it waits for you up to 30 minutes, then takes it as a no.</span>
    </div>
    <div class="mf"><span class="sp"></span><button class="btn ghost" data-close>Cancel</button><button class="btn primary" id="t-go">Add task</button></div>`, { guard: true });
  const $ = (id) => m.el.querySelector('#' + id);
  $('t-when').onchange = () => { $('t-at-f').hidden = $('t-when').value !== 'at'; $('t-after-f').hidden = $('t-when').value !== 'after'; };
  $('t-go').onclick = async () => {
    const kind = $('t-when').value; const text = $('t-text').value;
    if (!text.trim()) { toast('Write the task first', 'err'); $('t-text').focus(); return; }
    if (!s && !$('t-cwd').value) { toast('Start a session in a project first', 'err'); return; }
    $('t-go').disabled = true;
    try {
      S.data.queue = await api('/api/queue', { body: { sessionId: s ? s.id : undefined, cwd: s ? undefined : $('t-cwd').value, text, permissionMode: $('t-mode').value,
        when: { kind, at: kind === 'at' ? new Date($('t-at').value).getTime() : undefined, sessionId: kind === 'after' ? $('t-after').value : undefined } } });
      if (s) { delete A.drafts[s.id]; const el = document.getElementById('reply-' + s.id); if (el) el.value = ''; }
      m.close(); toast('Task added'); render();
    } catch (e) { toast(e.message, 'err'); $('t-go').disabled = false; }
  };
}

// ---------- usage ----------

function usageSection(width) {
  const days = S.insightsRange || 365; const u = A.usage[days];
  if (!u || (u.rev !== S.rev && !u.loading)) {
    const rev = S.rev; const show = () => { if (S.route.view === 'insights') render(); };
    A.usage[days] = { ...(u || {}), error: null, loading: true, rev };
    api('/api/usage?days=' + days).then((r) => { A.usage[days] = { ...r, rev }; show(); }).catch((e) => { A.usage[days] = { error: e.message, rev }; show(); });
  }
  if (u && u.error) return `<div class="card pad" style="margin-top:16px"><div class="err-box">Couldn't add up usage: ${esc(u.error)}</div></div>`;
  if (!u || !u.days) return '<div class="card pad muted" style="margin-top:16px">Adding up usage…</div>';
  const n = u.days.length;
  const data = u.days.map((d) => { const t = parseDayKey(d.day); return { label: new Date(t).toLocaleDateString(undefined, n > 60 ? { month: 'short' } : { day: 'numeric', month: 'short' }), value: d.cost, key: d.day, tip: `${fmtDate(t, true)}\n${money(d.cost)}\n${fmtNum(d.out)} output · ${fmtNum(d.in + d.cw)} input · ${fmtNum(d.cr)} cached` }; });
  const lim = u.limits; const w = (l, x) => (x && (!x.resetsAt || x.resetsAt * 1000 > Date.now()) ? `<div class="card kpi"><div class="k">${l}</div><div class="v">${Math.round(x.utilization * 100)}%</div><div class="d">used${x.resetsAt ? ', resets ' + esc(fmtDateTime(x.resetsAt * 1000)) : ''} · seen ${esc(ago(lim.at))}</div></div>` : '');
  return `<h2 class="sec" style="margin-top:28px">Usage at API prices <span class="muted">an estimate; Claude plans aren't billed per token</span></h2>
    <div class="kpis"><div class="card kpi"><div class="k">Today</div><div class="v">${money(u.today.cost)}</div><div class="d">${fmtNum(u.today.out)} output tokens</div></div>
      <div class="card kpi"><div class="k">This period</div><div class="v">${money(u.total.cost)}</div><div class="d">${fmtNum(u.total.out)} output tokens</div></div>${lim ? w('5-hour plan limit', lim.fiveHour) + w('Weekly plan limit', lim.sevenDay) : ''}</div>
    <div class="card pad chart" style="margin-top:16px"><h2 class="sec">Estimated cost per day</h2>${barChart(data, { width, height: 190, fmt: (v) => '$' + (v >= 10 ? Math.round(v) : Math.round(v * 100) / 100), label: 'Estimated cost per day', labelEvery: Math.ceil(n / 10), onClick: true })}</div>
    <div class="charts-2" style="margin-top:16px">
      <div class="card pad"><h2 class="sec">Cost by model</h2>${hbarList(u.models.slice(0, 8).map((x) => ({ label: shortModel(x.model), value: x.cost, display: money(x.cost), tip: `${x.model}\n${fmtNum(x.out)} output · ${fmtNum(x.in + x.cw)} input · ${fmtNum(x.cr)} cached` })))}</div>
      <div class="card pad"><h2 class="sec">Cost by project</h2>${hbarList(u.projects.slice(0, 8).map((x) => ({ label: x.name, value: x.cost, display: money(x.cost), tip: x.path })))}</div>
    </div>
    <p class="muted" style="font-size:12px">Prices from Anthropic's pricing page, ${esc(u.pricedOn)}. Includes subagents; leaves out web search fees and sessions whose transcripts were deleted.${u.unknown.length ? ` No price known for ${esc(u.unknown.join(', '))}.` : ''}</p>`;
}

// ---------- actions and input ----------

const AGENT_ACTIONS = {
  'ask-open': (el) => askDialog(el.dataset.id),
  'ask-deny': async (el) => { el.disabled = true; try { await api('/api/approvals/' + el.dataset.id, { body: { decision: 'deny' } }); dropAsk(el.dataset.id); } catch (e) { toast(e.message, 'err'); el.disabled = false; if (/already/.test(e.message)) dropAsk(el.dataset.id); } },
  'open-convo': (el) => { S.tab = 'convo'; S.scrolledConvo = null; go('sessions', el.dataset.sid); render(); },
  'job-stop': async (el) => { el.disabled = true; try { await api(`/api/jobs/${el.dataset.id}/stop`, { body: {} }); } catch (e) { toast(e.message, 'err'); } },
  'reply-send': (el) => sendReply(el.dataset.sid),
  'reply-queue': (el) => taskDialog({ sessionId: el.dataset.sid, text: A.drafts[el.dataset.sid] || '' }),
  'img-drop': (el) => { A.images[el.dataset.sid].splice(Number(el.dataset.i), 1); render(); },
  'task-new': () => taskDialog(),
  'tasks-pause': async (el) => { try { S.data.queue = await api('/api/queue/pause', { body: { paused: !!el.dataset.v } }); render(); } catch (e) { toast(e.message, 'err'); } },
  task: async (el) => { try { S.data.queue = await api('/api/queue/' + el.dataset.id, { body: { action: el.dataset.do } }); render(); } catch (e) { toast(e.message, 'err'); } },
};

document.addEventListener('input', (e) => { if (e.target.dataset.reply) A.drafts[e.target.dataset.reply] = e.target.value; });
document.addEventListener('change', (e) => { if (e.target.dataset.replyMode) A.modes[e.target.dataset.replyMode] = e.target.value; });
document.addEventListener('keydown', (e) => { if (e.target.dataset && e.target.dataset.reply && e.key === 'Enter' && (e.ctrlKey || e.metaKey)) { e.preventDefault(); sendReply(e.target.dataset.reply); } });
document.addEventListener('paste', (e) => {
  const id = e.target.dataset && e.target.dataset.reply; const files = e.clipboardData ? [...e.clipboardData.files] : [];
  if (id && files.some((f) => f.type.startsWith('image/'))) { e.preventDefault(); addImages(id, files); }
});
