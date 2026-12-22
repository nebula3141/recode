'use strict';
// Small text helpers shared by approvals and change review: a line diff, and making
// characters visible that could otherwise hide what a command or file really says.

const MAX_CELLS = 4e6; // LCS table size limit; beyond it, show all-removed then all-added

// -> [' same', '-old', '+new', ...]
function lineDiff(a, b) {
  const A = a === '' ? [] : String(a).split('\n'); const B = b === '' ? [] : String(b).split('\n');
  let s = 0; while (s < A.length && s < B.length && A[s] === B[s]) s++;
  let e = 0; while (e < A.length - s && e < B.length - s && A[A.length - 1 - e] === B[B.length - 1 - e]) e++;
  const x = A.slice(s, A.length - e); const y = B.slice(s, B.length - e);
  const mid = [];
  if (x.length * y.length > MAX_CELLS) { for (const l of x) mid.push('-' + l); for (const l of y) mid.push('+' + l); } else {
    const w = y.length + 1; const t = new Uint32Array((x.length + 1) * w);
    for (let i = x.length - 1; i >= 0; i--) for (let j = y.length - 1; j >= 0; j--) t[i * w + j] = x[i] === y[j] ? t[(i + 1) * w + j + 1] + 1 : Math.max(t[(i + 1) * w + j], t[i * w + j + 1]);
    let i = 0; let j = 0;
    while (i < x.length || j < y.length) {
      if (i < x.length && j < y.length && x[i] === y[j]) { mid.push(' ' + x[i]); i++; j++; }
      else if (i < x.length && (j >= y.length || t[(i + 1) * w + j] >= t[i * w + j + 1])) mid.push('-' + x[i++]);
      else mid.push('+' + y[j++]);
    }
  }
  return [...A.slice(0, s).map((l) => ' ' + l), ...mid, ...A.slice(A.length - e).map((l) => ' ' + l)];
}

// Control, zero-width, bidirectional and tag characters can make text look like something
// it isn't. Show them as ⟨U+202E⟩ instead. Newlines and tabs stay.
// eslint-disable-next-line no-control-regex
const HIDDEN = /[\u0000-\u0008\u000B-\u001F\u007F-\u009F\u00AD\u034F\u061C\u115F\u1160\u17B4\u17B5\u180B-\u180F\u200B-\u200F\u2028-\u202E\u2060-\u206F\u3164\uFE00-\uFE0E\uFEFF\uFFA0\uFFF0-\uFFFB]|[\u{E0000}-\u{E0FFF}]/gu;
function visible(s) {
  let hidden = 0;
  const text = String(s).replace(/\r\n/g, '\n').replace(HIDDEN, (c) => { hidden++; return `⟨U+${c.codePointAt(0).toString(16).toUpperCase().padStart(4, '0')}⟩`; });
  return { text, hidden };
}

module.exports = { lineDiff, visible };
