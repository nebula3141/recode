'use strict';
// A self-signed ECDSA P-256 certificate for ReCode's phone server, built with Node's own
// crypto (no dependencies). Phones don't trust it through a CA: they pin the SHA-256 of its
// public key, which they learn from the pairing QR code shown on this PC's screen.
const crypto = require('crypto');

function len(n) {
  if (n < 0x80) return Buffer.from([n]);
  const b = [];
  for (let x = n; x > 0; x >>= 8) b.unshift(x & 0xff);
  return Buffer.from([0x80 | b.length, ...b]);
}
const tlv = (tag, ...parts) => { const body = Buffer.concat(parts); return Buffer.concat([Buffer.from([tag]), len(body.length), body]); };
const seq = (...p) => tlv(0x30, ...p);
const set = (...p) => tlv(0x31, ...p);
const oid = (hex) => tlv(0x06, Buffer.from(hex, 'hex'));
const utf8 = (s) => tlv(0x0c, Buffer.from(String(s), 'utf8'));
const int = (buf) => tlv(0x02, buf[0] & 0x80 ? Buffer.concat([Buffer.from([0]), buf]) : buf);
const bool = (v) => tlv(0x01, Buffer.from([v ? 0xff : 0]));
const octets = (b) => tlv(0x04, b);
const bits = (b) => tlv(0x03, Buffer.from([0]), b);

const OID_ECDSA_SHA256 = '2a8648ce3d040302'; // 1.2.840.10045.4.3.2
const OID_CN = '550403';                     // 2.5.4.3
const OID_BASIC_CONSTRAINTS = '551d13';      // 2.5.29.19

function time(d) {
  // UTCTime (YYMMDDHHMMSSZ) through 2049, GeneralizedTime after.
  const iso = d.toISOString().replace(/[-:T]/g, '').slice(0, 14) + 'Z';
  return d.getUTCFullYear() < 2050 ? tlv(0x17, Buffer.from(iso.slice(2))) : tlv(0x18, Buffer.from(iso));
}

function name(cn) { return seq(set(seq(oid(OID_CN), utf8(cn)))); }

// -> { keyPem, certPem, certDer, spkiSha256 (base64) }
function selfSigned({ commonName = 'ReCode', years = 10 } = {}) {
  const { privateKey, publicKey } = crypto.generateKeyPairSync('ec', { namedCurve: 'prime256v1' });
  const spki = publicKey.export({ type: 'spki', format: 'der' });
  const serial = crypto.randomBytes(16); serial[0] &= 0x7f; serial[0] |= 0x01;
  const now = Date.now();
  const alg = seq(oid(OID_ECDSA_SHA256));
  const tbs = seq(
    tlv(0xa0, int(Buffer.from([2]))), // v3
    int(serial),
    alg,
    name(commonName),
    seq(time(new Date(now - 86400000)), time(new Date(now + years * 365.25 * 86400000))),
    name(commonName),
    spki,
    tlv(0xa3, seq(seq(oid(OID_BASIC_CONSTRAINTS), bool(true), octets(seq())))), // CA: false
  );
  const sig = crypto.sign('sha256', tbs, privateKey); // DER-encoded ECDSA signature
  const certDer = seq(tbs, alg, bits(sig));
  const certPem = '-----BEGIN CERTIFICATE-----\n' + certDer.toString('base64').match(/.{1,64}/g).join('\n') + '\n-----END CERTIFICATE-----\n';
  return { keyPem: privateKey.export({ type: 'pkcs8', format: 'pem' }), certPem, certDer, spkiSha256: spkiPin(certPem) };
}

// SHA-256 of the certificate's SubjectPublicKeyInfo, base64: the value phones pin.
function spkiPin(certPem) {
  const c = new crypto.X509Certificate(certPem);
  return crypto.createHash('sha256').update(c.publicKey.export({ type: 'spki', format: 'der' })).digest('base64');
}

module.exports = { selfSigned, spkiPin };
