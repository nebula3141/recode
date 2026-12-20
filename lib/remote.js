'use strict';
// Phone access: an opt-in HTTPS server that lets paired Android phones use ReCode.
//
// Security model
// - Off until turned on in Settings. Listens only while on.
// - TLS 1.3 with a self-signed certificate made on this PC. Phones pin the SHA-256 of its
//   public key, learned from the pairing QR code on this screen, so nobody in between can
//   pose as the PC. The private key is encrypted with Windows DPAPI (Electron safeStorage).
// - Pairing: a one-time code that expires in 2 minutes and dies after 5 wrong guesses.
//   Each phone gets its own random 256-bit key; only its SHA-256 is stored here. Phones can
//   be revoked one by one, or all at once by making a new certificate.
// - Connections are accepted only from private Wi-Fi/LAN addresses and Tailscale, each only
//   if allowed in Settings, and only when they arrive on a matching local interface. Never
//   from the internet. Repeated bad keys block that address for 15 minutes.
// - Phones get an allowlist of ReCode's API, not all of it: no raw CLI flags, no changing
//   which programs ReCode runs, no updates or quitting, no OS dialogs, and no sessions that
//   skip permission prompts unless that is allowed in Settings.
// - Every change a phone makes is written to an activity log shown in Settings.
const https = require('https');
const fs = require('fs');
const os = require('os');
const path = require('path');
const zlib = require('zlib');
const crypto = require('crypto');
const { execFile } = require('child_process');
const x509 = require('./x509');
const qr = require('./qr');

const API_VERSION = 1;
const DEFAULT_PORT = 47321;
const PAIR_TTL_MS = 2 * 60 * 1000;
const PAIR_MAX_TRIES = 5;
const FAIL_WINDOW_MS = 10 * 60 * 1000;
const FAIL_LIMIT = 8;
const BLOCK_MS = 15 * 60 * 1000;
const MAX_BODY = 256 * 1024;
const MAX_DEVICES = 20;
const LOG_KEEP = 300;

const cfg = {
  dataDir: null,
  handle: null,                  // (method, path, query, body, hooks) -> data, the ReCode router
  protect: null, unprotect: null, // encrypt/decrypt the TLS key at rest (safeStorage), optional
  onPaired: null, onChange: null,
  appVersion: '0.0.0',
  allowLoopback: process.env.RECODE_REMOTE_LOOPBACK === '1', // tests only
};

let server = null;
let running = { port: 0, lan: false, tailscale: false, error: null };
let identity = null;  // { certPem, keyPem, pin }
let devices = null;   // [{ id, name, model, tokenHash, createdAt, lastSeenAt, lastIp }]
let activity = null;  // newest first
let pairing = null;   // { codeHash, expiresAt, tries }
const failures = new Map(); // ip -> { n, first, blockedUntil }
const streams = new Set();  // { res, deviceId }
let lastUpdate = null;
let tailscaleName = { at: 0, name: null };

const file = (n) => path.join(cfg.dataDir, 'remote', n);
const sha256 = (s) => crypto.createHash('sha256').update(s).digest();
const b64url = (buf) => buf.toString('base64').replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');

function configure(o) { Object.assign(cfg, o); }

// ---------- persistence ----------

function readJson(n, fallback) { try { return JSON.parse(fs.readFileSync(file(n), 'utf8')); } catch { return fallback; } }
function writeJson(n, v) {
  fs.mkdirSync(path.dirname(file(n)), { recursive: true });
  fs.writeFileSync(file(n) + '.tmp', JSON.stringify(v, null, 2), { mode: 0o600 });
  fs.renameSync(file(n) + '.tmp', file(n));
}

function loadIdentity() {
  if (identity) return identity;
  const saved = readJson('identity.json', null);
  if (saved && saved.certPem) {
    try {
      const keyPem = saved.protected ? cfg.unprotect(Buffer.from(saved.key, 'base64')) : saved.key;
      crypto.createPrivateKey(keyPem);
      identity = { certPem: saved.certPem, keyPem, pin: x509.spkiPin(saved.certPem) };
      return identity;
    } catch { /* can't be decrypted here (e.g. another Windows user): make a new one */ }
  }
  return newIdentity();
}

function newIdentity() {
  const c = x509.selfSigned({ commonName: 'ReCode ' + os.hostname() });
  const canProtect = typeof cfg.protect === 'function';
  writeJson('identity.json', {
    certPem: c.certPem,
    protected: canProtect,
    key: canProtect ? cfg.protect(c.keyPem).toString('base64') : c.keyPem,
    createdAt: Date.now(),
  });
  identity = { certPem: c.certPem, keyPem: c.keyPem, pin: c.spkiSha256 };
  return identity;
}

function loadDevices() { if (!devices) devices = readJson('devices.json', []); return devices; }
function saveDevices() { writeJson('devices.json', devices || []); }

let lastSeenTimer = null;
function touchDevice(d, ip) {
  d.lastSeenAt = Date.now(); d.lastIp = ip;
  if (!lastSeenTimer) lastSeenTimer = setTimeout(() => { lastSeenTimer = null; try { saveDevices(); } catch { /* ignore */ } }, 60000);
}

function loadActivity() { if (!activity) activity = readJson('activity.json', []); return activity; }
let logTimer = null;
function log(entry) {
  loadActivity().unshift({ at: Date.now(), ...entry });
  activity.length = Math.min(activity.length, LOG_KEEP);
  if (!logTimer) logTimer = setTimeout(() => { logTimer = null; try { writeJson('activity.json', activity); } catch { /* ignore */ } }, 2000);
  if (cfg.onChange) cfg.onChange();
}

// ---------- addresses ----------

function v4(a) {
  let s = String(a || '');
  if (s.startsWith('::ffff:')) s = s.slice(7);
  const m = s.match(/^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$/);
  return m ? m.slice(1).map(Number) : null;
}

// 'lan' | 'tailscale' | 'loopback' | null (anything else, including the public internet)
function addrKind(a) {
  const b = v4(a);
  if (!b) return null;
  if (b[0] === 127) return 'loopback';
  if (b[0] === 10 || (b[0] === 172 && b[1] >= 16 && b[1] <= 31) || (b[0] === 192 && b[1] === 168)) return 'lan';
  if (b[0] === 100 && b[1] >= 64 && b[1] <= 127) return 'tailscale';
  return null;
}

function connectionAllowed(remoteAddr, localAddr) {
  const k = addrKind(remoteAddr);
  if (!k || k !== addrKind(localAddr)) return false; // must arrive on a matching interface
  if (k === 'loopback') return cfg.allowLoopback;
  return (k === 'lan' && running.lan) || (k === 'tailscale' && running.tailscale);
}

const VIRTUAL_IF = /vEthernet|VirtualBox|VMware|Hyper-V|WSL|Docker|Loopback|vboxnet|virbr|br-|docker/i;

function localHosts() {
  const lan = []; const ts = [];
  for (const [ifname, addrs] of Object.entries(os.networkInterfaces())) {
    for (const a of addrs || []) {
      if (a.family !== 'IPv4' && a.family !== 4) continue;
      const k = addrKind(a.address);
      if (k === 'tailscale') ts.push(a.address);
      else if (k === 'lan' && !VIRTUAL_IF.test(ifname)) lan.push(a.address);
    }
  }
  return { lan, tailscale: ts };
}

// The PC's Tailscale MagicDNS name, if Tailscale is running: stays the same when IPs change.
function refreshTailscaleName() {
  if (Date.now() - tailscaleName.at < 5 * 60 * 1000) return;
  tailscaleName.at = Date.now();
  const exe = process.platform === 'win32' ? 'C:\\Program Files\\Tailscale\\tailscale.exe' : 'tailscale';
  execFile(fs.existsSync(exe) || process.platform !== 'win32' ? exe : 'tailscale', ['status', '--json', '--self=true', '--peers=false'], { timeout: 5000, windowsHide: true, maxBuffer: 4 << 20 }, (err, out) => {
    if (err) { tailscaleName.name = null; return; }
    try {
      const n = String(JSON.parse(out).Self.DNSName || '').replace(/\.$/, '');
      tailscaleName.name = /^[a-z0-9.-]+$/i.test(n) ? n : null;
    } catch { tailscaleName.name = null; }
  });
}

function advertisedHosts() {
  const h = localHosts();
  const out = [];
  if (running.lan) out.push(...h.lan);
  if (running.tailscale) { if (tailscaleName.name) out.push(tailscaleName.name); out.push(...h.tailscale); }
  return [...new Set(out)].slice(0, 8);
}

// ---------- throttling ----------

function isBlocked(ip) { const f = failures.get(ip); return !!(f && f.blockedUntil > Date.now()); }
function recordFailure(ip, why) {
  const now = Date.now();
  let f = failures.get(ip);
  if (!f || now - f.first > FAIL_WINDOW_MS) { f = { n: 0, first: now, blockedUntil: 0 }; failures.set(ip, f); }
  f.n++;
  if (f.n >= FAIL_LIMIT) { f.blockedUntil = now + BLOCK_MS; log({ kind: 'blocked', ip, detail: `Blocked for 15 minutes after ${f.n} failed attempts` }); }
  else log({ kind: 'denied', ip, detail: why });
}

// ---------- pairing ----------

function startPairing() {
  if (!server) throw Object.assign(new Error('Turn on phone access first'), { status: 400 });
  if (loadDevices().length >= MAX_DEVICES) throw Object.assign(new Error(`At most ${MAX_DEVICES} phones can be paired. Remove one first.`), { status: 400 });
  const code = crypto.randomBytes(16);
  pairing = { codeHash: sha256(b64url(code)), expiresAt: Date.now() + PAIR_TTL_MS, tries: 0 };
  const hosts = advertisedHosts();
  if (!hosts.length) throw Object.assign(new Error('No Wi-Fi or Tailscale address found on this PC'), { status: 400 });
  const q = new URLSearchParams({ v: String(API_VERSION), n: os.hostname(), h: hosts.join(','), p: String(running.port), k: b64url(Buffer.from(loadIdentity().pin, 'base64')), c: b64url(code) });
  const link = 'recode://pair?' + q.toString();
  return { link, svg: qr.svg(link, { ecl: 'M' }), expiresAt: pairing.expiresAt, hosts, port: running.port };
}

function cancelPairing() { pairing = null; }

function tryPair(body, ip) {
  const p = pairing;
  if (!p || p.expiresAt < Date.now()) { pairing = null; recordFailure(ip, 'Pairing attempt with no open pairing code'); throw httpErr(403, 'This pairing code has expired. Show a new one on the PC.'); }
  const got = sha256(String(body.code || ''));
  if (!crypto.timingSafeEqual(got, p.codeHash)) {
    p.tries++;
    if (p.tries >= PAIR_MAX_TRIES) pairing = null;
    recordFailure(ip, 'Wrong pairing code');
    throw httpErr(403, 'Wrong pairing code');
  }
  pairing = null; // one use only
  const token = b64url(crypto.randomBytes(32));
  const dev = {
    id: crypto.randomBytes(8).toString('hex'),
    name: String(body.name || 'Android phone').replace(/[\r\n\t]/g, ' ').slice(0, 60).trim() || 'Android phone',
    model: String(body.model || '').replace(/[\r\n\t]/g, ' ').slice(0, 80).trim(),
    tokenHash: sha256(token).toString('base64'),
    createdAt: Date.now(), lastSeenAt: Date.now(), lastIp: ip,
  };
  loadDevices().push(dev);
  saveDevices();
  log({ kind: 'paired', device: dev.id, name: dev.name, ip, detail: 'Phone paired' + (dev.model ? ` (${dev.model})` : '') });
  if (cfg.onPaired) cfg.onPaired(publicDevice(dev));
  return { deviceId: dev.id, token, pc: os.hostname(), api: API_VERSION };
}

function revoke(id) {
  const before = loadDevices().length;
  devices = devices.filter((d) => d.id !== id);
  if (devices.length === before) return false;
  saveDevices();
  for (const s of [...streams]) if (s.deviceId === id) { try { s.res.end(); } catch { /* ignore */ } streams.delete(s); }
  log({ kind: 'revoked', device: id, detail: 'Phone removed' });
  return true;
}

// New certificate: every phone has to pair again.
function resetIdentity() {
  devices = []; saveDevices();
  for (const s of streams) { try { s.res.end(); } catch { /* ignore */ } }
  streams.clear();
  identity = null;
  newIdentity();
  log({ kind: 'reset', detail: 'New certificate made; all phones removed' });
  if (server) restart();
}

function authenticate(req, ip) {
  const m = String(req.headers.authorization || '').match(/^Bearer ([0-9a-f]{16})\.([A-Za-z0-9_-]{43})$/);
  if (!m) return null;
  const d = loadDevices().find((x) => x.id === m[1]);
  const want = d ? Buffer.from(d.tokenHash, 'base64') : sha256('no-such-device'); // same work either way
  const ok = crypto.timingSafeEqual(sha256(m[2]), want);
  if (!ok || !d) return null;
  touchDevice(d, ip);
  return d;
}

const publicDevice = (d) => ({ id: d.id, name: d.name, model: d.model, createdAt: d.createdAt, lastSeenAt: d.lastSeenAt, lastIp: d.lastIp, online: [...streams].some((s) => s.deviceId === d.id) });

// ---------- what phones may do ----------

const ELEVATED_MODES = new Set(['bypassPermissions', 'dontAsk', 'auto']);
const PERMISSION_MODES = new Set(['', 'default', 'acceptEdits', 'plan', 'auto', 'dontAsk', 'bypassPermissions']);
const LAUNCH_STRINGS = ['mode', 'sessionId', 'cwd', 'model', 'permissionMode', 'effort', 'name', 'prompt', 'title', 'target', 'terminal', 'shell'];
const LAUNCH_BOOLS = ['remoteControl', 'chrome', 'ide', 'keepShellOpen'];

function httpErr(status, msg) { return Object.assign(new Error(msg), { status }); }

// Launch options from a phone: known fields only, right types, nothing that reaches the
// command line as a flag. Throws with a message the phone shows as is.
function cleanLaunch(o, settings) {
  if (!o || typeof o !== 'object' || Array.isArray(o)) throw httpErr(400, 'Bad launch options');
  if (o.extraArgs && String(o.extraArgs).trim()) throw httpErr(403, 'Extra CLI flags can only be used on the PC.');
  const out = {};
  for (const k of LAUNCH_STRINGS) if (o[k] != null && o[k] !== '') { if (typeof o[k] !== 'string') throw httpErr(400, `Bad ${k}`); out[k] = o[k]; }
  for (const k of LAUNCH_BOOLS) if (o[k] != null) { if (typeof o[k] !== 'boolean') throw httpErr(400, `Bad ${k}`); out[k] = o[k]; }
  if (o.addDirs != null) {
    if (!Array.isArray(o.addDirs) || o.addDirs.length > 20 || o.addDirs.some((d) => typeof d !== 'string')) throw httpErr(400, 'Bad extra folders');
    out.addDirs = o.addDirs.map((d) => d.trim()).filter(Boolean);
    if (out.addDirs.some((d) => !path.isAbsolute(d))) throw httpErr(400, 'Extra folders must be full paths');
  }
  if (out.mode && !['new', 'resume', 'fork', 'continue'].includes(out.mode)) throw httpErr(400, 'Bad mode');
  if (out.cwd && !path.isAbsolute(out.cwd)) throw httpErr(400, 'The folder must be a full path');
  if (out.target && out.target !== 'desktop' && out.target !== 'terminal') throw httpErr(400, 'Bad target');
  if (out.terminal && !['wt-tab', 'wt-window', 'console'].includes(out.terminal)) throw httpErr(400, 'Bad terminal');
  if (out.shell && !['powershell', 'pwsh'].includes(out.shell)) throw httpErr(400, 'Bad shell');
  if (out.permissionMode && !PERMISSION_MODES.has(out.permissionMode)) throw httpErr(400, 'Bad permission mode');
  // Claude Code would read a leading "-" as a flag, which could switch off permission prompts.
  for (const k of ['model', 'name', 'prompt', 'title', 'effort']) if (out[k] && /^\s*-/.test(out[k])) throw httpErr(400, `The ${k === 'prompt' ? 'message' : k} can't start with "-"`);
  if (out.prompt && out.prompt.length > 20000) throw httpErr(400, 'The message is too long');
  if (ELEVATED_MODES.has(out.permissionMode) && !settings.remoteElevated) {
    throw httpErr(403, 'Phones can\'t start sessions that skip permission prompts. Allow it in ReCode Settings > Phone access on the PC.');
  }
  return out;
}

const GET_ROUTES = [/^\/api\/state$/, /^\/api\/session\/[\w-]+$/, /^\/api\/session\/[\w-]+\/transcript$/, /^\/api\/history$/, /^\/api\/search$/, /^\/api\/complete-dir$/, /^\/api\/update$/, /^\/api\/recovery$/, /^\/api\/attention$/];

// -> { body } to pass on, or throws 403/400. Exported for tests.
function policy(method, p, body, settings) {
  if (method === 'GET') { if (GET_ROUTES.some((r) => r.test(p))) return { body: {} }; throw httpErr(403, 'Not available from a phone'); }
  if (method === 'DELETE') { if (/^\/api\/presets\/[\w-]{1,40}$/.test(p)) return { body: {} }; throw httpErr(403, 'Not available from a phone'); }
  if (method !== 'POST') throw httpErr(405, 'Method not allowed');
  const b = body && typeof body === 'object' && !Array.isArray(body) ? body : {};
  switch (p) {
    case '/api/launch': case '/api/command': return { body: cleanLaunch(b, settings), mutates: p === '/api/launch' };
    case '/api/stop': if (!Number.isInteger(b.pid)) throw httpErr(400, 'Bad pid'); return { body: { pid: b.pid }, mutates: true };
    case '/api/focus': case '/api/attention/ack': return { body: { sessionId: String(b.sessionId || '') }, mutates: p === '/api/focus' };
    case '/api/recovery/dismiss': return { body: { keys: Array.isArray(b.keys) ? b.keys.map(String).slice(0, 500) : [] }, mutates: true };
    case '/api/rebuild': case '/api/update/check': return { body: {}, mutates: p === '/api/rebuild' };
    case '/api/presets': {
      if (b.id != null && !/^[\w-]{1,40}$/.test(String(b.id))) throw httpErr(400, 'Bad preset id');
      return { body: { id: b.id || undefined, label: String(b.label || 'Preset').slice(0, 80), opts: cleanLaunch(b.opts || {}, settings) }, mutates: true };
    }
    default:
      if (/^\/api\/meta\/[\w-]+$/.test(p)) {
        const keep = {};
        for (const k of ['pinned', 'hidden', 'note', 'alias', 'tags']) if (k in b) keep[k] = b[k];
        return { body: keep, mutates: true };
      }
      throw httpErr(403, 'Not available from a phone');
  }
}

// ---------- HTTP ----------

function send(req, res, status, data) {
  let buf = Buffer.from(JSON.stringify(data));
  const headers = { 'Content-Type': 'application/json; charset=utf-8', 'Cache-Control': 'no-store', 'X-Content-Type-Options': 'nosniff' };
  if (buf.length > 1024 && /\bgzip\b/.test(String(req.headers['accept-encoding'] || ''))) { buf = zlib.gzipSync(buf); headers['Content-Encoding'] = 'gzip'; }
  headers['Content-Length'] = buf.length;
  res.writeHead(status, headers);
  res.end(buf);
}

function readBody(req) {
  return new Promise((resolve, reject) => {
    let size = 0; const chunks = [];
    req.on('data', (c) => { size += c.length; if (size > MAX_BODY) { reject(httpErr(413, 'Request too large')); req.destroy(); } else chunks.push(c); });
    req.on('end', () => {
      if (!chunks.length) return resolve({});
      try { resolve(JSON.parse(Buffer.concat(chunks).toString('utf8'))); } catch { reject(httpErr(400, 'Bad JSON')); }
    });
    req.on('error', reject);
  });
}

function openStream(req, res, dev) {
  res.writeHead(200, { 'Content-Type': 'text/event-stream', 'Cache-Control': 'no-store', Connection: 'keep-alive' });
  res.write('retry: 5000\n\n');
  if (lastUpdate) res.write(`event: update\ndata: ${JSON.stringify(lastUpdate)}\n\n`);
  const s = { res, deviceId: dev.id };
  streams.add(s);
  req.socket.setTimeout(0);
  const bye = () => { streams.delete(s); if (cfg.onChange) cfg.onChange(); };
  req.on('close', bye);
  if (cfg.onChange) cfg.onChange();
}

function broadcast(d) {
  lastUpdate = { rev: d.rev, upd: d.upd || '', live: d.live || [], attention: d.attention || [] };
  if (!streams.size) return;
  const msg = `event: update\ndata: ${JSON.stringify(lastUpdate)}\n\n`;
  for (const s of streams) { try { s.res.write(msg); } catch { /* closed */ } }
}

setInterval(() => { for (const s of streams) { try { s.res.write(': ping\n\n'); } catch { /* closed */ } } }, 25000).unref();

async function onRequest(req, res) {
  const ip = String(req.socket.remoteAddress || '').replace(/^::ffff:/, '');
  // A blocked address may still hold a kept-alive connection from before: drop it too.
  if (isBlocked(ip)) { req.socket.destroy(); return; }
  let url;
  try { url = new URL(req.url, 'https://recode.local'); } catch { return send(req, res, 400, { error: 'Bad URL' }); }
  const p = url.pathname;
  let dev = null;
  try {
    if (p === '/remote/v1/pair' && req.method === 'POST') return send(req, res, 200, tryPair(await readBody(req), ip));
    // Lets a phone find which of the PC's addresses it can reach, before it has a key.
    if (p === '/remote/v1/ping' && req.method === 'GET') return send(req, res, 200, { recode: true, api: API_VERSION });

    dev = authenticate(req, ip);
    if (!dev) { recordFailure(ip, 'Request without a valid phone key'); return send(req, res, 401, { error: 'This phone is not paired with this PC' }); }

    if (p === '/remote/v1/hello') {
      const st = cfg.settings();
      return send(req, res, 200, { pc: os.hostname(), version: cfg.appVersion, api: API_VERSION, device: { id: dev.id, name: dev.name }, policy: { elevated: !!st.remoteElevated } });
    }
    if (p === '/remote/v1/events' && req.method === 'GET') return openStream(req, res, dev);
    if (p === '/remote/v1/unpair' && req.method === 'POST') { revoke(dev.id); return send(req, res, 200, { ok: true }); }

    if (!p.startsWith('/api/')) return send(req, res, 404, { error: 'Not found' });
    const body = req.method === 'POST' ? await readBody(req) : {};
    const ok = policy(req.method, p, body, cfg.settings());
    const query = Object.fromEntries(url.searchParams);
    try {
      const data = await cfg.handle(req.method, p, query, ok.body, { remote: true });
      if (ok.mutates) log({ kind: 'action', device: dev.id, name: dev.name, ip, detail: describe(req.method, p, ok.body) });
      return send(req, res, 200, { ok: true, data });
    } catch (e) {
      if (ok.mutates) log({ kind: 'failed', device: dev.id, name: dev.name, ip, detail: describe(req.method, p, ok.body) + ' — ' + e.message });
      throw e;
    }
  } catch (e) {
    const status = e.status || 500;
    if (status === 403 && p.startsWith('/api/')) log({ kind: 'refused', device: dev && dev.id, name: dev && dev.name, ip, detail: `${req.method} ${p}: ${e.message}` });
    return send(req, res, status, { error: e.message || 'Error' });
  }
}

function describe(method, p, b) {
  if (p === '/api/launch') return `${b.mode === 'fork' ? 'Forked' : b.mode === 'resume' ? 'Resumed' : b.mode === 'continue' ? 'Continued' : 'Started'} a session in ${b.cwd || '?'}${b.permissionMode ? ` (${b.permissionMode})` : ''}${b.remoteControl ? ' with Remote Control' : ''}`;
  if (p === '/api/stop') return `Stopped process ${b.pid}`;
  if (p === '/api/focus') return 'Brought a session\'s terminal to the front';
  if (p.startsWith('/api/meta/')) return `Changed ${Object.keys(b).join(', ') || 'details'} of session ${p.slice(10, 18)}`;
  if (p === '/api/presets') return method === 'DELETE' ? 'Deleted a preset' : `Saved preset "${b.label}"`;
  if (p.startsWith('/api/presets/')) return 'Deleted a preset';
  if (p === '/api/recovery/dismiss') return 'Dismissed crash recovery';
  if (p === '/api/rebuild') return 'Rebuilt the index';
  return `${method} ${p}`;
}

// ---------- lifecycle ----------

function clampPort(n) { n = Number(n); return Number.isInteger(n) && n >= 1024 && n <= 65535 ? n : DEFAULT_PORT; }

function start(st) {
  const id = loadIdentity();
  const port = clampPort(st.remotePort);
  running = { port, lan: !!st.remoteLan, tailscale: !!st.remoteTailscale, error: null };
  server = https.createServer({ key: id.keyPem, cert: id.certPem, minVersion: 'TLSv1.3' }, (req, res) => { onRequest(req, res).catch(() => { try { res.destroy(); } catch { /* ignore */ } }); });
  server.headersTimeout = 10000;
  server.requestTimeout = 30000;
  server.keepAliveTimeout = 30000;
  server.maxHeadersCount = 50;
  server.maxConnections = 64;
  // Checked on the raw TCP connection, before any TLS: wrong network or blocked -> dropped.
  server.on('connection', (sock) => {
    const ip = String(sock.remoteAddress || '').replace(/^::ffff:/, '');
    if (!connectionAllowed(sock.remoteAddress, sock.localAddress) || isBlocked(ip)) sock.destroy();
  });
  server.on('tlsClientError', (_e, sock) => { try { sock.destroy(); } catch { /* ignore */ } });
  server.on('error', (e) => {
    running.error = e.code === 'EADDRINUSE' ? `Port ${port} is already in use. Choose another port.` : e.message;
    try { server.close(); } catch { /* ignore */ }
    server = null;
    if (cfg.onChange) cfg.onChange();
  });
  server.listen(port, '0.0.0.0');
  refreshTailscaleName();
}

function stop() {
  pairing = null;
  for (const s of streams) { try { s.res.end(); } catch { /* ignore */ } }
  streams.clear();
  if (server) { try { server.close(); server.closeAllConnections && server.closeAllConnections(); } catch { /* ignore */ } }
  server = null;
  running = { port: 0, lan: false, tailscale: false, error: running.error };
}

let lastApplied = null;
function restart() { const st = lastApplied; stop(); if (st) start(st); }

// Start, stop or restart to match the settings.
function apply(st) {
  const want = st.remoteEnabled ? JSON.stringify([clampPort(st.remotePort), !!st.remoteLan, !!st.remoteTailscale]) : null;
  const have = server && lastApplied ? JSON.stringify([clampPort(lastApplied.remotePort), !!lastApplied.remoteLan, !!lastApplied.remoteTailscale]) : null;
  lastApplied = st;
  if (want === have) return;
  stop();
  running.error = null;
  if (want) start(st);
  if (cfg.onChange) cfg.onChange();
}

function status() {
  refreshTailscaleName();
  const h = localHosts();
  return {
    on: !!server, port: running.port, error: running.error,
    lan: h.lan, tailscale: h.tailscale, tailscaleName: tailscaleName.name,
    pin: server ? loadIdentity().pin : null,
    pairing: pairing && pairing.expiresAt > Date.now() ? { expiresAt: pairing.expiresAt } : null,
    devices: loadDevices().map(publicDevice).sort((a, b) => (b.lastSeenAt || 0) - (a.lastSeenAt || 0)),
    activity: loadActivity().slice(0, 60),
    keyProtected: typeof cfg.protect === 'function',
  };
}

module.exports = { configure, apply, stop, status, startPairing, cancelPairing, revoke, resetIdentity, broadcast, policy, cleanLaunch, addrKind, connectionAllowed, DEFAULT_PORT, API_VERSION };
