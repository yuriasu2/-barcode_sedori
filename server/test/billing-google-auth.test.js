'use strict';
const { test, beforeEach } = require('node:test');
const assert = require('node:assert/strict');
const crypto = require('node:crypto');
const { accessToken, _resetCache } = require('../src/billing/googleAuth');
const EMAIL = 'svc@example.iam.gserviceaccount.com';
const { publicKey, privateKey } = crypto.generateKeyPairSync('rsa', { modulusLength: 2048 });
const pem = privateKey.export({ type: 'pkcs8', format: 'pem' });
const envOk = { GOOGLE_PLAY_SERVICE_ACCOUNT_EMAIL: EMAIL, GOOGLE_PLAY_SERVICE_ACCOUNT_KEY: pem };
const T0 = 1800000000000;
function fake(responder) {
  const calls = [];
  const fetchImpl = async (url, init) => { calls.push({ url, init }); return responder(calls.length); };
  return { calls, fetchImpl };
}
const ok = (body = { access_token: 'ya29.test', expires_in: 3600 }) => ({ ok: true, status: 200, json: async () => body });
beforeEach(() => _resetCache());

test('JWTは指定のクレームで署名され、トークンエンドポイントへ送られる', async () => {
  const { calls, fetchImpl } = fake(() => ok());
  const token = await accessToken(envOk, { fetchImpl, now: () => T0 });
  assert.equal(calls[0].url, 'https://oauth2.googleapis.com/token');
  assert.equal(calls[0].init.method, 'POST');
  assert.equal(calls[0].init.headers['Content-Type'], 'application/x-www-form-urlencoded');
  assert.ok(calls[0].init.signal);
  const params = new URLSearchParams(calls[0].init.body);
  assert.equal(params.get('grant_type'), 'urn:ietf:params:oauth:grant-type:jwt-bearer');
  const [h, c, s] = params.get('assertion').split('.');
  const header = JSON.parse(Buffer.from(h, 'base64url'));
  const claims = JSON.parse(Buffer.from(c, 'base64url'));
  assert.deepEqual(header, { alg: 'RS256', typ: 'JWT' });
  assert.equal(claims.iss, EMAIL);
  assert.equal(claims.scope, 'https://www.googleapis.com/auth/androidpublisher');
  assert.equal(claims.aud, 'https://oauth2.googleapis.com/token');
  assert.equal(claims.iat, Math.floor(T0 / 1000));
  assert.equal(claims.exp - claims.iat, 3600);
  const signatureIsValid = crypto.verify('sha256', Buffer.from(`${h}.${c}`), publicKey, Buffer.from(s, 'base64url'));
  assert.equal(signatureIsValid, true);
  assert.equal(token, 'ya29.test');
});
test('有効期限内は再取得しない。期限の60秒前を過ぎたら再取得する', async () => {
  const { calls, fetchImpl } = fake(() => ok());
  await accessToken(envOk, { fetchImpl, now: () => T0 });
  await accessToken(envOk, { fetchImpl, now: () => T0 + 3539000 });
  assert.equal(calls.length, 1);
  await accessToken(envOk, { fetchImpl, now: () => T0 + 3541000 });
  assert.equal(calls.length, 2);
});
test('メールアドレスが変わったらキャッシュを使わない', async () => {
  const { calls, fetchImpl } = fake(() => ok());
  await accessToken(envOk, { fetchImpl, now: () => T0 });
  await accessToken({ ...envOk, GOOGLE_PLAY_SERVICE_ACCOUNT_EMAIL: 'other@example.com' }, { fetchImpl, now: () => T0 });
  assert.equal(calls.length, 2);
});
test('鍵やメールが未設定なら billing_not_configured', async () => {
  const { calls, fetchImpl } = fake(() => ok());
  for (const env of [{}, { GOOGLE_PLAY_SERVICE_ACCOUNT_EMAIL: EMAIL }, { GOOGLE_PLAY_SERVICE_ACCOUNT_KEY: pem }]) {
    await assert.rejects(accessToken(env, { fetchImpl }), { message: 'billing_not_configured' });
  }
  assert.equal(calls.length, 0);
});
test('改行が \\n の2文字で入った鍵も受け付ける', async () => {
  const { fetchImpl } = fake(() => ok());
  const env = { ...envOk, GOOGLE_PLAY_SERVICE_ACCOUNT_KEY: pem.trim().replace(/\n/g, '\\n') };
  assert.equal(await accessToken(env, { fetchImpl, now: () => T0 }), 'ya29.test');
});
test('トークンエンドポイントが500、または通信が失敗したら google_unavailable', async () => {
  const a = fake(() => ({ ok: false, status: 500, json: async () => ({}) }));
  await assert.rejects(accessToken(envOk, { fetchImpl: a.fetchImpl }), { message: 'google_unavailable' });
  const b = fake(() => { throw new Error('network'); });
  await assert.rejects(accessToken(envOk, { fetchImpl: b.fetchImpl }), { message: 'google_unavailable' });
});
test('応答に access_token が無ければ google_unavailable', async () => {
  const { fetchImpl } = fake(() => ok({ expires_in: 3600 }));
  await assert.rejects(accessToken(envOk, { fetchImpl }), { message: 'google_unavailable' });
});
test('鍵がPEMとして不正なら billing_not_configured', async () => {
  const { fetchImpl } = fake(() => ok());
  await assert.rejects(accessToken({ ...envOk, GOOGLE_PLAY_SERVICE_ACCOUNT_KEY: 'not a key' }, { fetchImpl }), { message: 'billing_not_configured' });
});
async function captureWarn(fn) {
  const lines = []; const original = console.warn;
  console.warn = (...a) => lines.push(a.join(' '));
  try { await fn(); } finally { console.warn = original; }
  return lines.join('\n');
}
for (const [status, expected] of [[400, 'billing_not_configured'], [401, 'billing_not_configured'], [500, 'google_unavailable']]) {
  test(`I2: トークンエンドポイントが ${status} なら ${expected}。キャッシュせず、診断に HTTP ステータスだけを残す`, async () => {
    const SECRET_BODY = 'invalid_grant-secret-body-text';
    const { calls, fetchImpl } = fake(n => n === 1
      ? { ok: false, status, json: async () => ({ error: SECRET_BODY }), text: async () => SECRET_BODY }
      : ok());
    const out = await captureWarn(async () => {
      await assert.rejects(accessToken(envOk, { fetchImpl, now: () => T0 }), { message: expected });
    });
    const line = out.split('\n').find(l => l.includes('"stage":"google_token"'));
    assert.ok(line, 'google_token diagnostic missing');
    assert.equal(JSON.parse(line.slice(line.indexOf('{'))).httpStatus, status);
    for (const secret of [SECRET_BODY, EMAIL, 'PRIVATE KEY', pem.split('\n')[1]]) assert.equal(out.includes(secret), false);
    // nothing cached: the next call hits the endpoint again
    await accessToken(envOk, { fetchImpl, now: () => T0 });
    assert.equal(calls.length, 2);
  });
}
test('I2: 通信失敗も google_token として診断され、失敗種別は google_unavailable', async () => {
  const { fetchImpl } = fake(() => { throw new Error('network-secret'); });
  const out = await captureWarn(async () => {
    await assert.rejects(accessToken(envOk, { fetchImpl }), { message: 'google_unavailable' });
  });
  assert.ok(out.includes('"stage":"google_token"')); assert.ok(out.includes('"failure":"google_unavailable"'));
  assert.equal(out.includes('network-secret'), false);
});
