'use strict';
// Browses the projects folder chosen in Settings on this PC, and makes folders for new projects
// in it. Nothing outside it can be reached: callers give a place inside it ("Work/Apps") and a
// name, never a full path, and links that lead out are refused.
const fs = require('fs');
const path = require('path');

const err = (status, msg) => Object.assign(new Error(msg), { status });
const RESERVED = /^(con|prn|aux|nul|conin\$|conout\$|com[0-9¹²³]|lpt[0-9¹²³])$/i;

function cleanName(name) {
  const n = typeof name === 'string' ? name.trim().normalize('NFC') : '';
  if (!n) throw err(400, 'Enter a name for the project');
  if (n.length > 80) throw err(400, 'That name is too long (80 characters at most)');
  // eslint-disable-next-line no-control-regex
  if (/[\\/:*?"<>|\u0000-\u001f\u007f\u200b-\u200f\u202a-\u202e\u2066-\u2069\ufeff]/.test(n)) throw err(400, 'A name can\'t contain \\ / : * ? " < > |');
  if (/^[.\-~]/.test(n)) throw err(400, 'A name can\'t start with ".", "-" or "~"');
  if (n.endsWith('.')) throw err(400, 'A name can\'t end with a dot');
  if (RESERVED.test(n.split('.')[0].trim())) throw err(400, 'Windows reserves that name. Choose another one.');
  return n;
}

const isDir = (p) => { try { return fs.statSync(p).isDirectory(); } catch { return false; } };

// For the setting: a full path to a folder that is there, or '' to turn it off.
function checkBase(dir) {
  const d = String(dir || '').trim().replace(/^"|"$/g, '');
  if (!d) return '';
  if (!path.isAbsolute(d) || (process.platform === 'win32' && !/^([a-z]:[\\/]|\\\\)/i.test(d))) throw err(400, 'The projects folder must be a full path');
  if (!isDir(d)) throw err(400, `Folder not found: ${d}`);
  return path.resolve(d);
}

const SKIP = new Set(['node_modules', '$recycle.bin', 'system volume information']);
const usable = (n) => !n.startsWith('.') && !SKIP.has(n.toLowerCase());
const LIMIT = 1000;

// "Work/Apps" -> { root, full, rel }, only if it is a folder really inside the projects folder.
function locate(base, place) {
  if (!base) throw err(409, 'Choose your projects folder first, in ReCode on the PC: Settings → Phone access.');
  if (!isDir(base)) throw err(409, `Your projects folder isn't there any more: ${base}`);
  if (place != null && typeof place !== 'string') throw err(400, 'Bad folder');
  const parts = String(place || '').split('/').filter(Boolean);
  // A trailing dot or space matters: Windows drops them, so ".. " would become "..".
  // eslint-disable-next-line no-control-regex
  if (parts.length > 60 || parts.some((n) => /[\\:*?"<>|\u0000-\u001f]/.test(n) || /[. ]$/.test(n) || !usable(n))) throw err(400, 'That folder can\'t be used');
  const root = path.resolve(base); const full = path.join(root, ...parts);
  if (!isDir(full)) throw err(404, 'That folder isn\'t there any more');
  let inside; try { inside = path.relative(fs.realpathSync.native(root), fs.realpathSync.native(full)); } catch { throw err(404, 'That folder can\'t be opened'); }
  if (inside === '..' || inside.startsWith('..' + path.sep) || path.isAbsolute(inside)) throw err(403, 'That folder leads outside your projects folder');
  return { root, full, rel: parts.join('/') };
}

async function list(base, place) {
  const at = locate(base, place);
  let entries;
  try { entries = await fs.promises.readdir(at.full, { withFileTypes: true }); } catch { throw err(403, 'Windows didn\'t allow opening that folder'); }
  // Links count as neither files nor folders here, so they aren't offered.
  const names = entries.filter((e) => e.isDirectory() && usable(e.name) && !/[. ]$/.test(e.name)).map((e) => e.name)
    .sort((a, b) => a.localeCompare(b, undefined, { sensitivity: 'base', numeric: true }));
  return { base: at.root, path: at.rel, full: at.full, names: names.slice(0, LIMIT), more: Math.max(0, names.length - LIMIT) };
}

function create(base, place, name) {
  const at = locate(base, place);
  const n = cleanName(name);
  const full = path.join(at.full, n);
  if (path.dirname(full) !== at.full || path.basename(full) !== n) throw err(400, 'That name can\'t be used'); // cannot happen after cleanName
  if (full.length > 240) throw err(400, 'The full path would be too long for Windows. Use a shorter name.');
  try { fs.mkdirSync(full); } catch (e) {
    if (e.code === 'EEXIST') throw err(409, `“${n}” already exists there. Choose another name.`);
    if (e.code === 'EPERM' || e.code === 'EACCES') throw err(403, 'Windows didn\'t allow making a folder there');
    throw err(500, `Couldn't make the folder: ${e.message}`);
  }
  return full;
}

module.exports = { cleanName, checkBase, list, create };
