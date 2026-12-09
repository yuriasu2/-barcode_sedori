'use strict';
const { test } = require('node:test');
const assert = require('node:assert/strict');
const { evaluateGoogle, tokenHash, latest, PACKAGE } = require('../src/billing/google');
const { mergeState, PRODUCT } = require('../src/billing/state');
const now = 1800000000000;
const base = { subscriptionState: 'SUBSCRIPTION_STATE_ACTIVE', latestOrderId: 'GPA.1',
  acknowledgementState: 'ACKNOWLEDGEMENT_STATE_ACKNOWLEDGED',
  lineItems: [{ productId: PRODUCT, expiryTime: new Date(now + 60000).toISOString() }] };

test('有効・猶予期間・解約済み(期限前)は期限まで有効', () => {
  for (const s of ['ACTIVE', 'IN_GRACE_PERIOD', 'CANCELED'])
    assert.equal(evaluateGoogle({ ...base, subscriptionState: 'SUBSCRIPTION_STATE_' + s }, 'h', now).validUntil, now + 60000);
});
test('保留・一時停止・期限切れ・未払い・未知の状態は無効', () => {
  for (const s of ['ON_HOLD', 'PAUSED', 'EXPIRED', 'PENDING', 'PENDING_PURCHASE_CANCELED', 'SOMETHING_NEW'])
    assert.equal(evaluateGoogle({ ...base, subscriptionState: 'SUBSCRIPTION_STATE_' + s }, 'h', now).validUntil, 0);
});
test('期限が過去なら有効な状態でも無効', () => {
  const p = { ...base, lineItems: [{ productId: PRODUCT, expiryTime: new Date(now - 1).toISOString() }] };
  assert.equal(evaluateGoogle(p, 'h', now).validUntil, 0);
});
test('状態の各キーが仕様どおり', () => {
  const s = evaluateGoogle({ ...base, externalAccountIdentifiers: { obfuscatedExternalAccountId: 'acc' } }, 'hash1', now);
  assert.deepEqual(s, { provider: 'google', environment: 'Production', originalTransactionId: 'hash1', transactionId: 'GPA.1',
    productId: PRODUCT, status: 'SUBSCRIPTION_STATE_ACTIVE', expiresDate: now + 60000, gracePeriodExpiresDate: null,
    revocationDate: null, appAccountToken: 'acc', signedDate: now, validUntil: now + 60000, observedAt: now });
  assert.equal(evaluateGoogle(base, 'h', now).appAccountToken, null);
});
test('テスト購入は Sandbox、通常購入は Production', () => {
  assert.equal(evaluateGoogle({ ...base, testPurchase: {} }, 'h', now).environment, 'Sandbox');
  assert.equal(evaluateGoogle(base, 'h', now).environment, 'Production');
});
test('別の商品・lineItems無し・期限が読めない購入は invalid_purchase', () => {
  const bad = [null, 'x', [], {}, { ...base, lineItems: [] },
    { ...base, lineItems: [{ productId: 'other', expiryTime: base.lineItems[0].expiryTime }] },
    { ...base, lineItems: [{ productId: PRODUCT }] },
    { ...base, lineItems: [{ productId: PRODUCT, expiryTime: 'garbage' }] }];
  for (const p of bad) assert.throws(() => evaluateGoogle(p, 'h', now), { message: 'invalid_purchase' });
});
test('状態のキーは既存の mergeState で扱える(新しい照会が古い照会に勝つ)', () => {
  const older = evaluateGoogle(base, 'h', now);
  const refunded = evaluateGoogle({ ...base, subscriptionState: 'SUBSCRIPTION_STATE_EXPIRED' }, 'h', now + 1);
  assert.equal(mergeState(older, refunded).validUntil, 0);
  assert.equal(mergeState(refunded, older).validUntil, 0);
});
test('tokenHash は64文字の16進で、同じ入力に同じ値を返す', () => {
  const h = tokenHash('tok');
  assert.match(h, /^[0-9a-f]{64}$/);
  assert.equal(h, tokenHash('tok'));
  assert.notEqual(h, tokenHash('tok2'));
});

const res = (status, body) => ({ ok: status >= 200 && status < 300, status, json: async () => body });
function fake(responder) {
  const calls = [];
  return { calls, fetchImpl: async (url, init) => { calls.push({ url, init }); return responder(url, init, calls.length); } };
}
const deps = (fetchImpl) => ({ fetchImpl, now: () => now, getAccessToken: async () => 'AT' });
const BASE = 'https://androidpublisher.googleapis.com/androidpublisher/v3/applications/jp.sellira.sellerlens/purchases/';

test('latest: パッケージ名とエンコード済みトークンを含むURLへ Bearer 付きで照会する', async () => {
  const { calls, fetchImpl } = fake(() => res(200, base));
  const state = await latest({ purchaseToken: 'a/b+c' }, {}, deps(fetchImpl));
  assert.equal(PACKAGE, 'jp.sellira.sellerlens');
  assert.equal(calls.length, 1);
  assert.equal(calls[0].url, BASE + 'subscriptionsv2/tokens/' + encodeURIComponent('a/b+c'));
  assert.equal(calls[0].init.headers.Authorization, 'Bearer AT');
  assert.ok(calls[0].init.signal);
  assert.equal(state.originalTransactionId, tokenHash('a/b+c'));
});
test('latest: 未承認かつ有効なら acknowledge を呼ぶ。承認済み・無効なら呼ばない', async () => {
  const pending = { ...base, acknowledgementState: 'ACKNOWLEDGEMENT_STATE_PENDING' };
  let f = fake(() => res(200, pending));
  await latest({ purchaseToken: 'a/b' }, {}, deps(f.fetchImpl));
  assert.equal(f.calls.length, 2);
  assert.equal(f.calls[1].url, BASE + `subscriptions/${encodeURIComponent(PRODUCT)}/tokens/${encodeURIComponent('a/b')}:acknowledge`);
  assert.equal(f.calls[1].init.method, 'POST');
  assert.equal(f.calls[1].init.body, '{}');
  assert.equal(f.calls[1].init.headers.Authorization, 'Bearer AT');
  f = fake(() => res(200, base));
  await latest({ purchaseToken: 't' }, {}, deps(f.fetchImpl));
  assert.equal(f.calls.length, 1);
  f = fake(() => res(200, { ...pending, subscriptionState: 'SUBSCRIPTION_STATE_EXPIRED' }));
  await latest({ purchaseToken: 't' }, {}, deps(f.fetchImpl));
  assert.equal(f.calls.length, 1);
});
test('latest: acknowledge が失敗しても状態を返す', async () => {
  const pending = { ...base, acknowledgementState: 'ACKNOWLEDGEMENT_STATE_PENDING' };
  for (const fail of [() => res(500, {}), () => { throw new Error('net'); }]) {
    const f = fake((u, i, n) => (n === 1 ? res(200, pending) : fail()));
    const s = await latest({ purchaseToken: 't' }, {}, deps(f.fetchImpl));
    assert.equal(s.validUntil, now + 60000);
    assert.equal(f.calls.length, 2);
  }
});
test('latest: 照会の失敗をエラーコードへ対応づける', async () => {
  const cases = [[400, 'invalid_purchase'], [404, 'purchase_not_found'], [410, 'purchase_not_found'],
    [401, 'billing_not_configured'], [403, 'billing_not_configured'], [500, 'google_unavailable'], [429, 'google_unavailable']];
  for (const [status, msg] of cases) {
    const f = fake(() => res(status, {}));
    await assert.rejects(latest({ purchaseToken: 't' }, {}, deps(f.fetchImpl)), { message: msg });
  }
  const f = fake(() => { throw new Error('net'); });
  await assert.rejects(latest({ purchaseToken: 't' }, {}, deps(f.fetchImpl)), { message: 'google_unavailable' });
});
test('latest: トークン取得の失敗はそのまま伝わり、purchaseToken が不正なら invalid_purchase', async () => {
  const f = fake(() => res(200, base));
  await assert.rejects(latest({ purchaseToken: 't' }, {}, { ...deps(f.fetchImpl), getAccessToken: async () => { throw new Error('billing_not_configured'); } }), { message: 'billing_not_configured' });
  for (const t of [undefined, '', 5]) await assert.rejects(latest({ purchaseToken: t }, {}, deps(f.fetchImpl)), { message: 'invalid_purchase' });
  assert.equal(f.calls.length, 0);
});
