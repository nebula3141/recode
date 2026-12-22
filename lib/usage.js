'use strict';
// Token usage and what it would cost at Anthropic's public API prices. An estimate: Claude
// plans don't bill per token, and other platforms have their own prices.
// Source: https://platform.claude.com/docs/en/about-claude/pricing
const PRICED_ON = '2026-12-22';

// $ per million tokens: [input, output, cache read]. Cache writes are 1.25x input (5 min)
// and 2x input (1 hour). "#long": Haiku 5.5 prompts over 100K tokens.
const PRICES = {
  'fable-5-2': [8, 40, 0.2], 'mythos-5-2': [8, 40, 0.2],
  'fable-5-1': [10, 50, 0.25], 'mythos-5-1': [10, 50, 0.25],
  'fable-5': [10, 50, 1], 'mythos-5': [10, 50, 1],
  'opus-5-6': [4, 20, 0.2], 'opus-5-5': [4, 20, 0.2],
  'opus-5': [5, 25, 0.5], 'opus-4-8': [5, 25, 0.5], 'opus-4-7': [5, 25, 0.5], 'opus-4-6': [5, 25, 0.5], 'opus-4-5': [5, 25, 0.5],
  'opus-4-1': [15, 75, 1.5], 'opus-4': [15, 75, 1.5],
  'sonnet-5-6': [2, 10, 0.1], 'sonnet-5-5': [2, 10, 0.1], 'sonnet-5': [2, 10, 0.2],
  'sonnet-4-6': [3, 15, 0.3], 'sonnet-4-5': [3, 15, 0.3], 'sonnet-4': [3, 15, 0.3],
  'haiku-5-5': [0.1, 0.5, 0.01], 'haiku-5-5#long': [0.5, 2.5, 0.05], 'haiku-4-5': [1, 5, 0.1],
};
const FAST = new Set(['fable-5-2', 'mythos-5-2', 'opus-5-6', 'opus-5-5', 'opus-5']); // fast mode costs 2x

// 'us.anthropic.claude-opus-4-5-20251101-v1:0' -> 'opus-4-5'
function family(model) {
  const m = String(model).match(/claude-((?:fable|mythos|opus|sonnet|haiku)-\d+(?:-\d{1,2})?)(?!\d)/);
  return m ? m[1] : null;
}

// Usage of one API reply -> the key it is counted under: model, plus #long / #fast.
function bucket(model, u) {
  const f = family(model);
  let k = model;
  if (f === 'haiku-5-5' && u.in + u.cr + u.c5 + u.c1 > 100000) k += '#long';
  if (u.fast) k += '#fast';
  return k;
}

// t: [input, output, cache read, cache write 5m, cache write 1h] -> dollars, or null if unknown
function cost(key, t) {
  const [model, ...flags] = key.split('#');
  const f = family(model);
  const p = f && PRICES[flags.includes('long') ? f + '#long' : f];
  if (!p) return null;
  const k = flags.includes('fast') && FAST.has(f) ? 2 : 1;
  return (k * (t[0] * p[0] + t[1] * p[1] + t[2] * p[2] + t[3] * p[0] * 1.25 + t[4] * p[0] * 2)) / 1e6;
}

// rows: iterable of { day, key, t, project, name } -> totals for the last `days` days
function report(rows, { days = 30, today }) {
  const from = dayShift(today, -(days - 1));
  const byDay = new Map(); const byModel = new Map(); const byProject = new Map(); const unknown = new Set();
  const total = { cost: 0, in: 0, out: 0, cr: 0, cw: 0 };
  const addTo = (o, t, c) => { o.cost += c; o.in += t[0]; o.out += t[1]; o.cr += t[2]; o.cw += t[3] + t[4]; };
  const bump = (map, k, extra, t, c) => { let o = map.get(k); if (!o) map.set(k, o = { ...extra, cost: 0, in: 0, out: 0, cr: 0, cw: 0 }); addTo(o, t, c); };
  for (const r of rows) {
    if (r.day < from || r.day > today) continue;
    const c = cost(r.key, r.t); const model = r.key.split('#')[0];
    if (c == null) unknown.add(model);
    addTo(total, r.t, c || 0);
    bump(byDay, r.day, { day: r.day }, r.t, c || 0);
    bump(byModel, model, { model }, r.t, c || 0);
    bump(byProject, r.project, { path: r.project, name: r.name }, r.t, c || 0);
  }
  const list = []; for (let d = from; d <= today; d = dayShift(d, 1)) list.push(byDay.get(d) || { day: d, cost: 0, in: 0, out: 0, cr: 0, cw: 0 });
  const top = (m) => [...m.values()].sort((a, b) => b.cost - a.cost || b.out - a.out);
  return { days: list, models: top(byModel), projects: top(byProject).slice(0, 50), total, today: list[list.length - 1], unknown: [...unknown], pricedOn: PRICED_ON };
}
function dayShift(key, n) { const [y, m, d] = key.split('-').map(Number); return new Date(Date.UTC(y, m - 1, d + n)).toISOString().slice(0, 10); }

module.exports = { family, bucket, cost, report, dayShift, PRICED_ON };
