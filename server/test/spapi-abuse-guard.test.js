'use strict';

// 偽のX-Spapi-Refresh-Tokenによる、AmazonのLWAへの大量リクエスト対策のテスト。
// (1) SP-API経路のIPレート制限(Keepa経路とは別枠)、(2) 認証失敗トークンのネガティブキャッシュ。

const test = require('node:test');
const assert = require('node:assert/strict');

const routes = require('../src/routes');
const ipRateLimit = require('../src/ipRateLimit');
const auth = require('../src/spapi/auth');

function makeRes() {
  return {
    statusCode: 200,
    body: undefined,
    status(code) { this.statusCode = code; return this; },
    json(body) { this.body = body; return this; },
  };
}

function searchWith(headers, code = '9784560017838') {
  const res = makeRes();
  const route = routes.match('GET', '/api/search');
  return route.handler({ query: { code }, headers }, res).then(() => res);
}

function setup(t) {
  routes.searchCache.clear();
  ipRateLimit._reset();
  ipRateLimit._setDurableBinding(null);
  auth._resetCache();
  const saved = {
    id: process.env.LWA_CLIENT_ID,
    secret: process.env.LWA_CLIENT_SECRET,
    limit: process.env.SPAPI_IP_RATE_LIMIT_PER_MIN,
  };
  process.env.LWA_CLIENT_ID = 'test-client';
  process.env.LWA_CLIENT_SECRET = 'test-secret';
  process.env.SPAPI_IP_RATE_LIMIT_PER_MIN = '3';
  const originalFetch = global.fetch;
  const originalError = console.error;
  const logged = [];
  console.error = (...args) => { logged.push(args.join(' ')); };
  t.after(() => {
    global.fetch = originalFetch;
    console.error = originalError;
    ipRateLimit._setDurableBinding(undefined);
    ipRateLimit._reset();
    auth._resetCache();
    for (const [k, v] of [['LWA_CLIENT_ID', saved.id], ['LWA_CLIENT_SECRET', saved.secret], ['SPAPI_IP_RATE_LIMIT_PER_MIN', saved.limit]]) {
      if (v === undefined) delete process.env[k]; else process.env[k] = v;
    }
  });
  return logged;
}

test('/api/search SP-API経路: 同一IPが上限を超えると429 rate_limited、キャッシュヒットは数えない', async (t) => {
  setup(t);
  let lwaCalls = 0;
  global.fetch = async () => { lwaCalls += 1; return { ok: false, status: 500, json: async () => ({}) }; };

  const ip = '198.51.100.20';
  const headers = { 'cf-connecting-ip': ip, 'x-spapi-refresh-token': 'tok-rate' };

  for (let i = 0; i < 3; i += 1) {
    const res = await searchWith(headers, `978456001783${i}`);
    assert.notEqual(res.statusCode, 429, `${i}回目は通る`);
  }
  const limited = await searchWith(headers, '9784560017899');
  assert.equal(limited.statusCode, 429);
  assert.equal(limited.body.error, 'rate_limited');
  assert.ok(limited.body.retryAfterSec >= 1);

  // 制限中でもキャッシュヒットは返る(何も消費しないため)。
  // キャッシュキーはroutes.jsのcredentialsHashPrefixと同じ規則(clientId:refreshTokenのSHA256先頭8桁)。
  const prefix = require('crypto').createHash('sha256').update('test-client:tok-rate').digest('hex').slice(0, 8);
  routes.searchCache.set(`spapi:${prefix}:free:9784560017838`, { asin: 'B00CACHED', source: 'spapi' });
  const hit = await searchWith(headers, '9784560017838');
  assert.equal(hit.statusCode, 200);
  assert.equal(hit.body.asin, 'B00CACHED');
  assert.ok(lwaCalls <= 3);
});

test('SP-API経路の制限はKeepa経路の枠(既定20回/分)を消費しない', async (t) => {
  setup(t);
  global.fetch = async () => ({ ok: false, status: 500, json: async () => ({}) });
  const ip = '198.51.100.21';
  for (let i = 0; i < 4; i += 1) {
    await searchWith({ 'cf-connecting-ip': ip, 'x-spapi-refresh-token': 'tok-sep' }, `978456001783${i}`);
  }
  // Keepa経路の枠(namespaceなし)は手つかずで、既定の20回まで通る。
  for (let i = 0; i < ipRateLimit.DEFAULT_LIMIT_PER_MIN; i += 1) {
    const r = await ipRateLimit.checkAndCount(ip);
    assert.equal(r.allowed, true);
  }
  assert.equal((await ipRateLimit.checkAndCount(ip)).allowed, false);
});

test('ipRateLimit.checkAndCount: namespace/limit未指定の既存呼び出しは従来どおり', async (t) => {
  setup(t);
  for (let i = 0; i < 20; i += 1) assert.equal((await ipRateLimit.checkAndCount('203.0.113.50')).allowed, true);
  assert.equal((await ipRateLimit.checkAndCount('203.0.113.50')).allowed, false);
  // namespace付きは別カウンタ・別上限
  for (let i = 0; i < 5; i += 1) {
    assert.equal((await ipRateLimit.checkAndCount('203.0.113.50', { namespace: 'spapi', limit: 5 })).allowed, true);
  }
  assert.equal((await ipRateLimit.checkAndCount('203.0.113.50', { namespace: 'spapi', limit: 5 })).allowed, false);
});

test('auth: 400/401のトークンは5分間Amazonを呼ばず即失敗し、期限後に再び呼ぶ', async (t) => {
  const logged = setup(t);
  let calls = 0;
  global.fetch = async () => { calls += 1; return { ok: false, status: 400, json: async () => ({}) }; };
  const realNow = Date.now;
  let now = realNow();
  Date.now = () => now;
  t.after(() => { Date.now = realNow; });

  const creds = { clientId: 'c', clientSecret: 's', refreshToken: 'bogus-secret-token' };
  await assert.rejects(() => auth.getAccessToken(creds), /LWA token request failed: 400$/);
  assert.equal(calls, 1);
  await assert.rejects(() => auth.getAccessToken(creds), /LWA token request failed: 400 \(cached\)/);
  assert.equal(calls, 1, '2回目はAmazonを呼ばない');

  // 別トークンは影響を受けない
  await assert.rejects(() => auth.getAccessToken({ ...creds, refreshToken: 'other' }), /400$/);
  assert.equal(calls, 2);

  now += auth.NEGATIVE_TTL_MS + 1;
  await assert.rejects(() => auth.getAccessToken(creds), /400$/);
  assert.equal(calls, 3, '5分後は再度Amazonへ確認する');

  assert.ok(!logged.some((l) => l.includes('bogus-secret-token')), '生トークンをログに出さない');
});

test('auth: 5xxはネガティブキャッシュしない', async (t) => {
  setup(t);
  let calls = 0;
  global.fetch = async () => { calls += 1; return { ok: false, status: 503, json: async () => ({}) }; };
  const creds = { clientId: 'c', clientSecret: 's', refreshToken: 'tok-5xx' };
  await assert.rejects(() => auth.getAccessToken(creds), /503/);
  await assert.rejects(() => auth.getAccessToken(creds), /503/);
  assert.equal(calls, 2);
});

test('/api/search: 認証失敗トークンの2回目はLWAを呼ばず、従来どおり502 search_failedを返す', async (t) => {
  setup(t);
  let calls = 0;
  global.fetch = async () => { calls += 1; return { ok: false, status: 400, json: async () => ({}) }; };
  const headers = { 'cf-connecting-ip': '198.51.100.22', 'x-spapi-refresh-token': 'tok-route-bad' };
  const r1 = await searchWith(headers);
  const r2 = await searchWith(headers, '9784560017845');
  assert.equal(r1.statusCode, 502);
  assert.equal(r1.body.error, 'search_failed');
  assert.equal(r2.statusCode, 502);
  assert.equal(r2.body.error, 'search_failed');
  assert.match(r2.body.message, /\(cached\)/);
  assert.equal(calls, 1);
});
