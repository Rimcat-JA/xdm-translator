// Chrome Native Messaging ホスト
import { handle, stopAll } from './translator.mjs';

// Native Messaging: 4バイトの長さ(リトルエンディアン) + UTF-8 の JSON
function send(obj) {
  const body = Buffer.from(JSON.stringify(obj), 'utf8');
  const head = Buffer.alloc(4);
  head.writeUInt32LE(body.length);
  process.stdout.write(Buffer.concat([head, body]));
}

let buf = Buffer.alloc(0);
process.stdin.on('data', (chunk) => {
  buf = Buffer.concat([buf, chunk]);
  while (buf.length >= 4) {
    const len = buf.readUInt32LE(0);
    if (buf.length < 4 + len) break;
    const raw = buf.subarray(4, 4 + len).toString('utf8');
    buf = buf.subarray(4 + len);
    let req;
    try { req = JSON.parse(raw); } catch { continue; }
    handle(req).then(
      (result) => send({ id: req.id, ok: true, result }),
      (e) => send({ id: req.id, ok: false, code: e.code ?? 'ERROR', error: e.message }),
    );
  }
});
process.stdin.on('end', () => {
  stopAll();
  process.exit(0);
});
