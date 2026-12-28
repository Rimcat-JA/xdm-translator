// スマホアプリ用のHTTPサーバー。127.0.0.1 だけで待ち受け、外からは Tailscale 経由でのみ届く。
import crypto from 'node:crypto';
import fs from 'node:fs';
import http from 'node:http';
import path from 'node:path';
import { handle, stopAll } from './translator.mjs';

const PORT = Number(process.env.XDM_PORT) || 8765;
const MAX_BODY = 256 * 1024;
const PAIR_MS = 10 * 60_000;
const TOKEN_FILE = process.env.XDM_TOKEN_FILE || path.join(import.meta.dirname, 'token.txt');

if (!fs.existsSync(TOKEN_FILE)) fs.writeFileSync(TOKEN_FILE, crypto.randomBytes(32).toString('base64url'), { mode: 0o600 });
const token = fs.readFileSync(TOKEN_FILE, 'utf8').trim();

const same = (a, b) => {
  const hash = (s) => crypto.createHash('sha256').update(String(s)).digest();
  return crypto.timingSafeEqual(hash(a), hash(b));
};

// 1回だけ使えるペアリング用コード。総当たりを防ぐため、5回間違えると無効になる
let pair = null;
if (process.argv.includes('--pair')) {
  pair = { code: String(crypto.randomInt(0, 1e8)).padStart(8, '0'), until: Date.now() + PAIR_MS, left: 5 };
}

function redeem(code) {
  if (!pair || Date.now() > pair.until) return null;
  if (same(code, pair.code)) { pair = null; return token; }
  if (--pair.left <= 0) { pair = null; console.log('コードを5回間違えたため無効にしました。'); }
  return null;
}

async function readJson(req) {
  const chunks = [];
  let size = 0;
  for await (const c of req) {
    size += c.length;
    if (size > MAX_BODY) throw Object.assign(new Error('too large'), { status: 413 });
    chunks.push(c);
  }
  try { return JSON.parse(Buffer.concat(chunks).toString('utf8')); } catch { throw Object.assign(new Error('bad json'), { status: 400 }); }
}

const server = http.createServer(async (req, res) => {
  const reply = (status, body) => {
    res.writeHead(status, { 'Content-Type': 'application/json; charset=utf-8' });
    res.end(JSON.stringify(body));
  };
  try {
    if (req.method !== 'POST') return reply(404, { ok: false, code: 'NOT_FOUND', error: 'not found' });
    if (req.url === '/pair') {
      const got = redeem((await readJson(req))?.code ?? '');
      if (got) console.log('スマホとつながりました。');
      return got ? reply(200, { ok: true, result: { token: got } }) : reply(403, { ok: false, code: 'BAD_CODE', error: 'コードが違うか、期限切れです' });
    }
    if (!same(req.headers.authorization ?? '', `Bearer ${token}`)) return reply(401, { ok: false, code: 'UNAUTHORIZED', error: 'PCとのペアリングが必要です' });
    if (req.url === '/ping') return reply(200, { ok: true, result: {} });
    if (req.url !== '/translate') return reply(404, { ok: false, code: 'NOT_FOUND', error: 'not found' });
    reply(200, { ok: true, result: await handle(await readJson(req)) });
  } catch (e) {
    reply(e.status ?? 500, { ok: false, code: e.code ?? 'ERROR', error: e.message });
  }
});
server.on('error', (e) => { console.error(e.code === 'EADDRINUSE' ? 'すでに起動しています。' : e.message); process.exit(1); });
server.listen(PORT, '127.0.0.1', () => {
  console.log(`待ち受け中: 127.0.0.1:${PORT} (止めるには Ctrl+C)`);
  // 起動に失敗したときに使えないコードを見せないよう、待ち受けが始まってから表示する
  if (pair) console.log(`ペアリングコード: ${pair.code} (10分間、1回だけ有効)`);
});
process.on('SIGINT', () => { stopAll(); process.exit(0); });
