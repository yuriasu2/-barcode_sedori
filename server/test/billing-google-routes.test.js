'use strict';
const { test } = require('node:test');
const assert = require('node:assert/strict');
const { BillingStore } = require('../src/billing/durable');
const { verify } = require('../src/billing/tokens');
const { tokenHash } = require('../src/billing/google');
const { proHeaders } = require('./billing-fixture');
const service = require('../src/billing/service');
const { MiniRouter } = require('../src/miniRouter');
const DAY = 86400000;
function storage() {
  const data = new Map(), alarms = [];
  return { alarms, get: async k => structuredClone(data.get(k)), put: async (k, v) => { data.set(k, structuredClone(v)); }, setAlarm: async t => { alarms.push(t); } };
}
const ENV_KEYS = ['APPLE_IAP_PRIVATE_KEY', 'APPLE_IAP_KEY_ID', 'APPLE_IAP_ISSUER_ID', 'GOOGLE_PLAY_SERVICE_ACCOUNT_EMAIL', 'GOOGLE_PLAY_SERVICE_ACCOUNT_KEY'];
// Runs fn with the billing DO replaced by in-memory BillingStores; fakes count Apple/Google lookups.
async function harness(opts, fn) {
  proHeaders();
  const saved = ENV_KEYS.map(k => process.env[k]);
  ENV_KEYS.forEach(k => delete process.env[k]);
  for (const [k, v] of Object.entries(opts.env || {})) process.env[k] = v;
  const original = globalThis.__billingDO;
  const stores = new Map(), names = [], bodies = [], stored = new Map();
  const h = { limitCalls: [], refuse: new Set(), stored, googleCalls: [], appleCalls: 0, names, bodies, google: opts.google, doCalls: 0 };
  const fetchGoogle = async input => { h.googleCalls.push(input); return h.google(input); };
  const fetchApple = async () => { h.appleCalls++; throw new Error('apple must not be called'); };
  globalThis.__billingDO = {
    idFromName: name => name,
    get: name => ({ fetch: async (_, options) => {
      const body = JSON.parse(options.body);
      if (body.op === 'limit') {
        h.limitCalls.push({ name, daily: body.daily === true });
        if (h.refuse.has(name)) return Response.json({ allowed: false });
      }
      if (body.op !== 'limit') { h.doCalls++; names.push(name); bodies.push(body); }
      if (!stores.has(name)) { const db = storage(); if (body.op !== 'limit') stored.set(name, db); stores.set(name, new BillingStore(db, {}, opts.apple || fetchApple, Date.now, fetchGoogle)); }
      try { return Response.json(await stores.get(name).run(body)); }
      catch (e) { return Response.json({ error: e.message }, { status: 503 }); }
    } }),
  };
  try {
    const router = new MiniRouter(service.authorize); service.register(router); h.router = router;
    h.post = (path, body, session) => router.fetchHandler()(new Request('https://test' + path, {
      method: 'POST', headers: session ? { 'x-billing-session': session } : {}, body: JSON.stringify(body) }));
    h.session = async (platform) => (await h.post('/api/billing/session', platform ? { platform } : {})).json();
    await fn(h);
  } finally {
    globalThis.__billingDO = original;
    ENV_KEYS.forEach((k, i) => { if (saved[i] === undefined) delete process.env[k]; else process.env[k] = saved[i]; });
  }
}
const GOOGLE_ENV = { GOOGLE_PLAY_SERVICE_ACCOUNT_EMAIL: 'x@example.test', GOOGLE_PLAY_SERVICE_ACCOUNT_KEY: 'unit-test-placeholder' };
const goodState = (extra = {}) => { const n = Date.now(); return { provider: 'google', environment: 'Production', originalTransactionId: 'h', productId: 'p', expiresDate: n + 30 * DAY, validUntil: n + 30 * DAY, revocationDate: null, signedDate: n, observedAt: n, ...extra }; };

test('Android: セッション→検証→更新で Pro の資格が出て、その資格で isPro が true になる', async () => {
  await harness({ env: GOOGLE_ENV, google: async () => goodState() }, async h => {
    const s = await h.session('android');
    assert.equal(s.appAccountToken, verify(s.session, 'session').sid);
    const v = await (await h.post('/api/billing/google/verify', { purchaseToken: 'tok-1' }, s.session)).json();
    assert.equal(v.pro, true); assert.equal(v.pending, false); assert.equal(v.provisional, false);
    assert.ok(v.expiresAt > Date.now() && v.expiresAt <= Date.now() + 15 * 60000);
    const hash = tokenHash('tok-1');
    assert.deepEqual(h.names, [`subscription:google:${hash}`]);
    assert.deepEqual(h.bodies[0], { provider: 'google', purchaseToken: 'tok-1', force: true });
    const access = verify(v.accessToken, 'access');
    assert.equal(access.sid, s.appAccountToken); assert.equal(access.provider, 'google');
    assert.equal(access.environment, 'Production'); assert.equal(access.originalTransactionId, hash);
    const headers = { authorization: `Bearer ${v.accessToken}`, 'x-billing-session': s.session };
    assert.equal(await service.authorize({ url: 'https://test/api/search', headers }, { status() { return this; }, json() {} }), true);
    assert.equal(service.isPro(headers), true);
    const r = await (await h.post('/api/billing/refresh', { refreshToken: v.refreshToken }, s.session)).json();
    assert.equal(r.pro, true);
    assert.deepEqual(h.bodies[1], { provider: 'google', force: false });
    assert.equal(h.names[1], `subscription:google:${hash}`);
    assert.equal(h.googleCalls.length, 1); // refresh within 15 min reuses stored state
  });
});
test('Android: テスト購入は Sandbox の資格になる', async () => {
  await harness({ env: GOOGLE_ENV, google: async () => goodState({ environment: 'Sandbox' }) }, async h => {
    const s = await h.session('android');
    const v = await (await h.post('/api/billing/google/verify', { purchaseToken: 't' }, s.session)).json();
    assert.equal(verify(v.accessToken, 'access').environment, 'Sandbox');
    assert.equal(verify(v.refreshToken, 'refresh').provider, 'google');
  });
});
test('Android: セッション作成は Google の設定が無ければ 503、Apple の鍵の有無は見ない', async () => {
  const apple = { APPLE_IAP_PRIVATE_KEY: 'k', APPLE_IAP_KEY_ID: 'k', APPLE_IAP_ISSUER_ID: 'k' };
  await harness({ env: apple }, async h => {
    const r = await h.post('/api/billing/session', { platform: 'android' });
    assert.equal(r.status, 503); assert.equal((await r.json()).error, 'billing_unavailable');
  });
  await harness({ env: { GOOGLE_PLAY_SERVICE_ACCOUNT_EMAIL: 'x@example.test' } }, async h => {
    assert.equal((await h.post('/api/billing/session', { platform: 'android' })).status, 503);
  });
  await harness({ env: GOOGLE_ENV }, async h => {
    assert.equal((await h.post('/api/billing/session', { platform: 'android' })).status, 200);
  });
});
test('iOS: platform 無しのセッション作成は Apple の鍵を見る(今までどおり)', async () => {
  await harness({ env: GOOGLE_ENV }, async h => {
    assert.equal((await h.post('/api/billing/session', {})).status, 503);
    assert.equal((await h.post('/api/billing/session', { platform: 'ios' })).status, 503);
  });
  await harness({ env: { APPLE_IAP_PRIVATE_KEY: 'k', APPLE_IAP_KEY_ID: 'k', APPLE_IAP_ISSUER_ID: 'k' } }, async h => {
    assert.equal((await h.post('/api/billing/session', {})).status, 200);
  });
});
test('Review Focus 1: provider の無い refresh token は Apple へ照会し、Google を呼ばない', async () => {
  const { evaluate } = require('../src/billing/state');
  const n = Date.now();
  const tx = { productId: 'jp.sellira.sellerlens.pro.monthly', type: 'Auto-Renewable Subscription', environment: 'Production', originalTransactionId: '1', transactionId: '2', signedDate: n, expiresDate: n + 60000 };
  let appleIds = [];
  const apple = async (_, id) => { appleIds.push(id); return evaluate(tx, {}, 1, n); };
  await harness({ env: { APPLE_IAP_PRIVATE_KEY: 'k', APPLE_IAP_KEY_ID: 'k', APPLE_IAP_ISSUER_ID: 'k' }, apple, google: async () => { throw new Error('google must not be called'); } }, async h => {
    const s = await h.session();
    const { issue } = require('../src/billing/tokens');
    const legacy = issue('refresh', { sid: verify(s.session, 'session').sid, environment: 'Production', originalTransactionId: '1' }, n + DAY);
    const r = await (await h.post('/api/billing/refresh', { refreshToken: legacy }, s.session)).json();
    assert.equal(r.pro, true);
    assert.deepEqual(appleIds, ['1']); assert.equal(h.googleCalls.length, 0);
    assert.deepEqual(h.names, ['subscription:Production:1']);
    assert.deepEqual(h.bodies[0], { environment: 'Production', originalTransactionId: '1', force: false });
    assert.deepEqual(Object.keys(verify(r.accessToken, 'access')).filter(k => !['purpose', 'exp', 'iat', 'kid', 'aud', 'iss'].includes(k)).sort(), ['environment', 'originalTransactionId', 'sid']);
  });
});
test('Apple 向けに発行する資格のクレームに provider が入らない', async () => {
  const apple = require('../src/billing/apple');
  const { evaluate } = require('../src/billing/state');
  const n = Date.now();
  const tx = { productId: 'jp.sellira.sellerlens.pro.monthly', type: 'Auto-Renewable Subscription', environment: 'Production', originalTransactionId: '1', transactionId: '2', signedDate: n, expiresDate: n + 60000 };
  const originalDecode = apple.decode; apple.decode = async () => tx;
  try {
    await harness({ env: { APPLE_IAP_PRIVATE_KEY: 'k', APPLE_IAP_KEY_ID: 'k', APPLE_IAP_ISSUER_ID: 'k' }, apple: async () => evaluate(tx, {}, 1, n) }, async h => {
      const s = await h.session();
      const v = await (await h.post('/api/billing/verify', { signedTransaction: 'p' }, s.session)).json();
      for (const t of [verify(v.accessToken, 'access'), verify(v.refreshToken, 'refresh')]) {
        assert.equal('provider' in t, false);
        assert.equal(t.environment, 'Production'); assert.equal(t.originalTransactionId, '1');
      }
    });
  } finally { apple.decode = originalDecode; }
});
test('Review Focus 2: 同じ purchaseToken を別のセッションが検証しても Pro が返る', async () => {
  await harness({ env: GOOGLE_ENV, google: async () => goodState({ appAccountToken: 'someone-else' }) }, async h => {
    const a = await h.session('android'), b = await h.session('android');
    assert.equal((await (await h.post('/api/billing/google/verify', { purchaseToken: 'same' }, a.session)).json()).pro, true);
    const second = await (await h.post('/api/billing/google/verify', { purchaseToken: 'same' }, b.session)).json();
    assert.equal(second.pro, true);
    assert.equal(verify(second.accessToken, 'access').sid, b.appAccountToken);
  });
});
test('Review Focus 4: 空・文字列以外・2001文字の purchaseToken は 400 invalid_purchase で、DO も Google も呼ばれない', async () => {
  await harness({ env: GOOGLE_ENV, google: async () => goodState() }, async h => {
    const s = await h.session('android');
    for (const purchaseToken of ['', 123, null, undefined, ['a'], { a: 1 }, 'a'.repeat(2001)]) {
      const r = await h.post('/api/billing/google/verify', { purchaseToken }, s.session);
      assert.equal(r.status, 400); assert.equal((await r.json()).error, 'invalid_purchase');
    }
    assert.equal(h.doCalls, 0); assert.equal(h.googleCalls.length, 0);
    assert.equal((await h.post('/api/billing/google/verify', { purchaseToken: 'a'.repeat(2000) }, s.session)).status, 200);
  });
});
test('Android: セッション無しの検証は 401', async () => {
  await harness({ env: GOOGLE_ENV, google: async () => goodState() }, async h => {
    assert.equal((await h.post('/api/billing/google/verify', { purchaseToken: 't' })).status, 401);
    assert.equal(h.googleCalls.length, 0);
  });
});
test('Android: 別セッションの refresh token は 401', async () => {
  await harness({ env: GOOGLE_ENV, google: async () => goodState() }, async h => {
    const a = await h.session('android'), b = await h.session('android');
    const v = await (await h.post('/api/billing/google/verify', { purchaseToken: 't' }, a.session)).json();
    assert.equal((await h.post('/api/billing/refresh', { refreshToken: v.refreshToken }, b.session)).status, 401);
  });
});
test('Android: 期限切れの購読は pro:false、accessToken:null、refreshToken は返る', async () => {
  await harness({ env: GOOGLE_ENV, google: async () => goodState({ validUntil: 0, expiresDate: Date.now() - 1000 }) }, async h => {
    const s = await h.session('android');
    const v = await (await h.post('/api/billing/google/verify', { purchaseToken: 't' }, s.session)).json();
    assert.equal(v.pro, false); assert.equal(v.accessToken, null); assert.equal(v.expiresAt, 0);
    assert.equal(verify(v.refreshToken, 'refresh').provider, 'google');
  });
});
test('Android: Google 障害で未検証なら 503 billing_unavailable', async () => {
  await harness({ env: GOOGLE_ENV, google: async () => { throw new Error('google_unavailable'); } }, async h => {
    const s = await h.session('android');
    const r = await h.post('/api/billing/google/verify', { purchaseToken: 't' }, s.session);
    assert.equal(r.status, 503); assert.equal((await r.json()).error, 'billing_unavailable');
  });
});
test('Google が拒否した purchaseToken は 400 で、DO に何も保存されない', async () => {
  await harness({ env: GOOGLE_ENV, google: async () => { throw new Error('purchase_not_found'); } }, async h => {
    const s = await h.session('android');
    const r = await h.post('/api/billing/google/verify', { purchaseToken: 'unknown' }, s.session);
    assert.equal(r.status, 400); assert.equal((await r.json()).error, 'purchase_not_found');
    assert.equal(h.googleCalls.length, 1);
    assert.equal(h.stored.size, 1);
    for (const db of h.stored.values()) { assert.equal(await db.get('subscription'), undefined); assert.deepEqual(db.alarms, []); }
  });
});

const { createHash } = require('node:crypto');
const limitName = key => `limit:${createHash('sha256').update(key).digest('hex')}`;
const { rateLimitKeyFor } = require('../src/ipRateLimit');
const post = (h, path, body, session, ip) => h.router.fetchHandler()(new Request('https://test' + path, {
  method: 'POST', headers: { ...(session ? { 'x-billing-session': session } : {}), ...(ip ? { 'cf-connecting-ip': ip } : {}) }, body: JSON.stringify(body) }));
const GLOBAL_MIN = limitName('google-verify-global:minute'), GLOBAL_DAY = limitName('google-verify-global:day');
function newLimitCalls(h, ips) {
  const watched = new Set([GLOBAL_MIN, GLOBAL_DAY, ...ips.map(ip => limitName('google-ip:' + rateLimitKeyFor(ip)))]);
  return h.limitCalls.filter(c => watched.has(c.name));
}

test('I1: 不正な purchaseToken は ip: の共有制限だけを消費し、session・network・global は呼ばれない', async () => {
  await harness({ env: GOOGLE_ENV, google: async () => goodState() }, async h => {
    const s = await h.session('android');
    const sid = verify(s.session, 'session').sid;
    h.limitCalls.length = 0;
    for (const purchaseToken of ['', 123, 'a'.repeat(2001)]) {
      assert.equal((await h.post('/api/billing/google/verify', { purchaseToken }, s.session)).status, 400);
    }
    const names = h.limitCalls.map(c => c.name);
    assert.equal(names.length, 3);
    assert.ok(names.every(n => n === limitName('ip:local')));
    assert.ok(!names.includes(limitName('session:' + sid)));
  });
});
test('I1: 同じ IPv6 /64 内の別アドレスは同じ google-ip: キーを使い、IPv4 は別キー', async () => {
  await harness({ env: GOOGLE_ENV, google: async () => goodState() }, async h => {
    const s = await h.session('android');
    h.limitCalls.length = 0;
    await post(h, '/api/billing/google/verify', { purchaseToken: 'a' }, s.session, '2001:db8:1:2:aaaa::1');
    await post(h, '/api/billing/google/verify', { purchaseToken: 'b' }, s.session, '2001:db8:1:2:bbbb::9');
    await post(h, '/api/billing/google/verify', { purchaseToken: 'c' }, s.session, '203.0.113.5');
    const names = h.limitCalls.map(c => c.name);
    const v6 = limitName('google-ip:2001:0db8:0001:0002'), v4 = limitName('google-ip:203.0.113.5');
    assert.equal(names.filter(n => n === v6).length, 2);
    assert.equal(names.filter(n => n === v4).length, 1);
    assert.equal(rateLimitKeyFor('2001:db8:1:2:aaaa::1'), '2001:0db8:0001:0002');
  });
});
for (const [label, refusedKey] of [['per-network', 'google-ip:203.0.113.5'], ['global minute', 'google-verify-global:minute'], ['global day', 'google-verify-global:day']]) {
  test(`I1: ${label} の制限が拒否したら 429 billing_rate_limited で、Google も呼ばれず何も保存されない`, async () => {
    await harness({ env: GOOGLE_ENV, google: async () => goodState() }, async h => {
        const s = await h.session('android');
      h.refuse.add(limitName(refusedKey));
      h.limitCalls.length = 0;
      const r = await post(h, '/api/billing/google/verify', { purchaseToken: 't' }, s.session, '203.0.113.5');
      assert.equal(r.status, 429); assert.equal((await r.json()).error, 'billing_rate_limited');
      assert.equal(h.googleCalls.length, 0); assert.equal(h.stored.size, 0); assert.equal(h.doCalls, 0);
      if (refusedKey.endsWith('day')) assert.equal(h.limitCalls.find(c => c.name === limitName(refusedKey)).daily, true);
      else assert.equal(h.limitCalls.find(c => c.name === limitName(refusedKey)).daily, false);
    });
  });
}
test('I1: refresh(Google)は新しい3つの制限を一切参照しない', async () => {
  await harness({ env: GOOGLE_ENV, google: async () => goodState() }, async h => {
    const s = await h.session('android');
    const v = await (await post(h, '/api/billing/google/verify', { purchaseToken: 't' }, s.session, '203.0.113.5')).json();
    h.limitCalls.length = 0;
    const r = await post(h, '/api/billing/refresh', { refreshToken: v.refreshToken }, s.session, '203.0.113.5');
    assert.equal(r.status, 200);
    assert.deepEqual(newLimitCalls(h, ['203.0.113.5']), []);
    assert.deepEqual(h.limitCalls.map(c => c.name).sort(), [limitName('ip:203.0.113.5'), limitName('session:' + verify(s.session, 'session').sid)].sort());
  });
});
test('I1: Apple の /api/billing/verify は新しい3つの制限を一切参照しない', async () => {
  const apple = require('../src/billing/apple');
  const { evaluate } = require('../src/billing/state');
  const n = Date.now();
  const tx = { productId: 'jp.sellira.sellerlens.pro.monthly', type: 'Auto-Renewable Subscription', environment: 'Production', originalTransactionId: '1', transactionId: '2', signedDate: n, expiresDate: n + 60000 };
  const originalDecode = apple.decode; apple.decode = async () => tx;
  try {
    await harness({ env: { APPLE_IAP_PRIVATE_KEY: 'k', APPLE_IAP_KEY_ID: 'k', APPLE_IAP_ISSUER_ID: 'k' }, apple: async () => evaluate(tx, {}, 1, n) }, async h => {
        const s = await h.session();
      h.limitCalls.length = 0;
      const r = await post(h, '/api/billing/verify', { signedTransaction: 'p' }, s.session, '203.0.113.5');
      assert.equal(r.status, 200);
      assert.deepEqual(newLimitCalls(h, ['203.0.113.5']), []);
    });
  } finally { apple.decode = originalDecode; }
});
