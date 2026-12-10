#!/usr/bin/env node
// 偽サーバー(fake_server.py)用。アプリの公開鍵(base64url)を受け取り、本物のサーバーと同じ暗号化
// (server/src/oauth.js の _encryptForApp)で戻りの URL を作って標準出力へ1行出す。
// 使い方: node fake_oauth_encrypt.js <pk> [ok|empty_seller]
// 平文は偽の値だけ。秘密ではないが、呼び出し側(偽サーバー)は pk と URL を記録に出さない。
'use strict';
const path = require('path');
const oauth = require(path.resolve(__dirname, '../../server/src/oauth.js'));

const pk = process.argv[2] || '';
const mode = process.argv[3] || 'ok';
if (!/^[A-Za-z0-9_-]+$/.test(pk) || (mode !== 'ok' && mode !== 'empty_seller')) {
  process.stderr.write('bad arguments\n');
  process.exit(2);
}
const publicKey = Uint8Array.from(Buffer.from(pk, 'base64url'));
const payload = {
  refresh_token: 'fake-refresh-token',
  selling_partner_id: mode === 'empty_seller' ? '' : 'FAKESELLER',
};
oauth
  ._encryptForApp(publicKey, payload)
  .then(({ epk, iv, ct }) => {
    process.stdout.write(`barcodesedori://spapi-auth?v=2&epk=${epk}&iv=${iv}&ct=${ct}\n`);
  })
  .catch(() => {
    process.stderr.write('encrypt failed\n');
    process.exit(1);
  });
