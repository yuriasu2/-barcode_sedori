'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');

function freshRoutes() {
  delete require.cache[require.resolve('../src/routes')];
  delete require.cache[require.resolve('../src/deviceQuota')];
  return require('../src/routes');
}

function createMockRes() {
  return {
    statusCode: 200,
    body: undefined,
    status(code) {
      this.statusCode = code;
      return this;
    },
    json(body) {
      this.body = body;
      return this;
    },
  };
}

/**
 * globalThis.__adsKv に差し込むモックKV。get/putの呼び出し回数・引数を記録する。
 * store: 初期状態(キー→文字列値)。
 */
function createMockKv(store = {}) {
  const data = new Map(Object.entries(store));
  return {
    getCalls: [],
    putCalls: [],
    async get(key) {
      this.getCalls.push(key);
      return data.has(key) ? data.get(key) : null;
    },
    async put(key, value) {
      this.putCalls.push([key, value]);
      data.set(key, value);
    },
    _data: data,
  };
}

// 各テスト後にglobalThis.__adsKvを必ず元に戻す(他テストファイルへの汚染防止)。
function withAdsKv(kv, fn) {
  const saved = globalThis.__adsKv;
  globalThis.__adsKv = kv;
  return Promise.resolve()
    .then(fn)
    .finally(() => {
      globalThis.__adsKv = saved;
    });
}

// --- GET /api/ads ---

test('GET /api/ads: KV未設定は {version:0, slots:{}, affiliates:{}}', async () => {
  await withAdsKv(null, async () => {
    const routes = freshRoutes();
    const res = createMockRes();
    const route = routes.match('GET', '/api/ads');
    await route.handler({ query: {}, headers: {} }, res);
    assert.equal(res.statusCode, 200);
    assert.deepEqual(res.body, { version: 0, slots: {}, affiliates: {} });
  });
});

test('GET /api/ads: KVありで設定(affiliates込み)がそのまま返る', async () => {
  const config = {
    version: 3,
    slots: { search_ad: { type: 'admob', unitId: 'x', audience: 'free' } },
    affiliates: { rakuten: '06de2a6d.f8aad016.06de2a6e.ee8d6798' },
  };
  const kv = createMockKv({ config: JSON.stringify(config) });
  await withAdsKv(kv, async () => {
    const routes = freshRoutes();
    const res = createMockRes();
    const route = routes.match('GET', '/api/ads');
    await route.handler({ query: {}, headers: {} }, res);
    assert.equal(res.statusCode, 200);
    assert.deepEqual(res.body, config);
  });
});

test('GET /api/ads: affiliatesキーが無い旧形式KVでも空affiliatesで補完される', async () => {
  const config = { version: 2, slots: {} };
  const kv = createMockKv({ config: JSON.stringify(config) });
  await withAdsKv(kv, async () => {
    const routes = freshRoutes();
    const res = createMockRes();
    const route = routes.match('GET', '/api/ads');
    await route.handler({ query: {}, headers: {} }, res);
    assert.deepEqual(res.body, { version: 2, slots: {}, affiliates: {} });
  });
});

test('GET /api/ads: JSON破損時は空応答({version:0, slots:{}, affiliates:{}})を握りつぶして返す', async () => {
  const kv = createMockKv({ config: '{invalid json' });
  await withAdsKv(kv, async () => {
    const routes = freshRoutes();
    const res = createMockRes();
    const route = routes.match('GET', '/api/ads');
    await route.handler({ query: {}, headers: {} }, res);
    assert.equal(res.statusCode, 200);
    assert.deepEqual(res.body, { version: 0, slots: {}, affiliates: {} });
  });
});

test('GET /api/ads: KVキー無し(get→null)も空応答', async () => {
  const kv = createMockKv({});
  await withAdsKv(kv, async () => {
    const routes = freshRoutes();
    const res = createMockRes();
    const route = routes.match('GET', '/api/ads');
    await route.handler({ query: {}, headers: {} }, res);
    assert.deepEqual(res.body, { version: 0, slots: {}, affiliates: {} });
  });
});

test('GET /api/ads: 60秒キャッシュにより2回目はKV.getが呼ばれない', async () => {
  const config = { version: 1, slots: {} };
  const kv = createMockKv({ config: JSON.stringify(config) });
  await withAdsKv(kv, async () => {
    const routes = freshRoutes();
    const route = routes.match('GET', '/api/ads');

    const res1 = createMockRes();
    await route.handler({ query: {}, headers: {} }, res1);
    const res2 = createMockRes();
    await route.handler({ query: {}, headers: {} }, res2);

    assert.equal(kv.getCalls.length, 1);
    assert.deepEqual(res1.body, { ...config, affiliates: {} });
    assert.deepEqual(res2.body, { ...config, affiliates: {} });
  });
});

// --- POST /api/ads/event ---

test('POST /api/ads/event: 正常時にKVカウンタが加算される(get→put)', async () => {
  const kv = createMockKv({});
  await withAdsKv(kv, async () => {
    const routes = freshRoutes();
    const res = createMockRes();
    const route = routes.match('POST', '/api/ads/event');
    await route.handler(
      { query: {}, headers: {}, body: { slot: 'products_bottom', adId: 'rakuten-books', kind: 'impression' } },
      res
    );
    assert.equal(res.statusCode, 200);
    assert.equal(kv.putCalls.length, 1);
    const [key, value] = kv.putCalls[0];
    assert.match(key, /^stats:\d{4}-\d{2}-\d{2}:rakuten-books:impression$/);
    assert.equal(value, '1');
  });
});

test('POST /api/ads/event: 2回呼ぶと2になる', async () => {
  const kv = createMockKv({});
  await withAdsKv(kv, async () => {
    const routes = freshRoutes();
    const route = routes.match('POST', '/api/ads/event');
    const body = { slot: 'products_bottom', adId: 'rakuten-books', kind: 'click' };

    await route.handler({ query: {}, headers: {}, body }, createMockRes());
    await route.handler({ query: {}, headers: {}, body }, createMockRes());

    assert.equal(kv.putCalls.length, 2);
    assert.equal(kv.putCalls[1][1], '2');
  });
});

test('POST /api/ads/event: 不正kindは400', async () => {
  const kv = createMockKv({});
  await withAdsKv(kv, async () => {
    const routes = freshRoutes();
    const res = createMockRes();
    const route = routes.match('POST', '/api/ads/event');
    await route.handler(
      { query: {}, headers: {}, body: { slot: 'products_bottom', adId: 'x', kind: 'view' } },
      res
    );
    assert.equal(res.statusCode, 400);
    assert.equal(res.body.error, 'invalid_request');
    assert.equal(kv.putCalls.length, 0);
  });
});

test('POST /api/ads/event: 空slotは400', async () => {
  const kv = createMockKv({});
  await withAdsKv(kv, async () => {
    const routes = freshRoutes();
    const res = createMockRes();
    const route = routes.match('POST', '/api/ads/event');
    await route.handler(
      { query: {}, headers: {}, body: { slot: '', adId: 'x', kind: 'impression' } },
      res
    );
    assert.equal(res.statusCode, 400);
    assert.equal(res.body.error, 'invalid_request');
  });
});

test('POST /api/ads/event: 空adIdは400', async () => {
  const kv = createMockKv({});
  await withAdsKv(kv, async () => {
    const routes = freshRoutes();
    const res = createMockRes();
    const route = routes.match('POST', '/api/ads/event');
    await route.handler(
      { query: {}, headers: {}, body: { slot: 'products_bottom', adId: '', kind: 'impression' } },
      res
    );
    assert.equal(res.statusCode, 400);
    assert.equal(res.body.error, 'invalid_request');
  });
});

test('POST /api/ads/event: 65文字超のslot/adIdは400', async () => {
  const kv = createMockKv({});
  await withAdsKv(kv, async () => {
    const routes = freshRoutes();
    const route = routes.match('POST', '/api/ads/event');
    const longStr = 'a'.repeat(65);

    const res1 = createMockRes();
    await route.handler(
      { query: {}, headers: {}, body: { slot: longStr, adId: 'x', kind: 'impression' } },
      res1
    );
    assert.equal(res1.statusCode, 400);

    const res2 = createMockRes();
    await route.handler(
      { query: {}, headers: {}, body: { slot: 'products_bottom', adId: longStr, kind: 'impression' } },
      res2
    );
    assert.equal(res2.statusCode, 400);
  });
});

test('POST /api/ads/event: KVなしでも200(アプリを失敗させない)', async () => {
  await withAdsKv(null, async () => {
    const routes = freshRoutes();
    const res = createMockRes();
    const route = routes.match('POST', '/api/ads/event');
    await route.handler(
      { query: {}, headers: {}, body: { slot: 'products_bottom', adId: 'x', kind: 'impression' } },
      res
    );
    assert.equal(res.statusCode, 200);
  });
});

// ---- platform=android(Android版向け: config-android キー) ----

async function getAds(routes, query) {
  const res = createMockRes();
  await routes.match('GET', '/api/ads').handler({ query, headers: {} }, res);
  return res;
}

test('GET /api/ads?platform=android は config-android を返す', async () => {
  const android = { version: 3, slots: { banner: { adUnitId: 'android-unit' } }, affiliates: {} };
  const ios = { version: 9, slots: { banner: { adUnitId: 'ios-unit' } }, affiliates: {} };
  const kv = createMockKv({ 'config-android': JSON.stringify(android), config: JSON.stringify(ios) });
  await withAdsKv(kv, async () => {
    const res = await getAds(freshRoutes(), { platform: 'android' });
    assert.equal(res.statusCode, 200);
    assert.deepEqual(res.body, android);
    assert.deepEqual(kv.getCalls, ['config-android']);
  });
});

test('config-android が無いとき、空の設定を返し config を読まない', async () => {
  const kv = createMockKv({ config: JSON.stringify({ version: 9, slots: { a: 1 }, affiliates: {} }) });
  await withAdsKv(kv, async () => {
    const res = await getAds(freshRoutes(), { platform: 'android' });
    assert.deepEqual(res.body, { version: 0, slots: {}, affiliates: {} });
    assert.deepEqual(kv.getCalls, ['config-android']);
  });
});

test('config-android のJSONが壊れているときも空の設定を返す', async () => {
  const kv = createMockKv({ 'config-android': '{bad', config: JSON.stringify({ version: 9 }) });
  await withAdsKv(kv, async () => {
    const res = await getAds(freshRoutes(), { platform: 'android' });
    assert.deepEqual(res.body, { version: 0, slots: {}, affiliates: {} });
    assert.deepEqual(kv.getCalls, ['config-android']);
  });
});

test('platform 無しは今までどおり config を返す', async () => {
  const ios = { version: 9, slots: {}, affiliates: {} };
  const kv = createMockKv({ config: JSON.stringify(ios), 'config-android': JSON.stringify({ version: 3 }) });
  await withAdsKv(kv, async () => {
    const res = await getAds(freshRoutes(), {});
    assert.deepEqual(res.body, ios);
    assert.deepEqual(kv.getCalls, ['config']);
  });
});

test('platform が android 以外の値でも config を返す', async () => {
  const ios = { version: 9, slots: {}, affiliates: {} };
  for (const platform of ['ios', 'ANDROID', '', 'android,ios']) {
    const kv = createMockKv({ config: JSON.stringify(ios), 'config-android': JSON.stringify({ version: 3 }) });
    await withAdsKv(kv, async () => {
      const res = await getAds(freshRoutes(), { platform });
      assert.deepEqual(res.body, ios, `platform=${platform}`);
      assert.deepEqual(kv.getCalls, ['config']);
    });
  }
});

test('iOS と Android の設定は別々にキャッシュされ、交互に呼んでも KV を各1回しか読まない', async () => {
  const ios = { version: 9, slots: {}, affiliates: {} };
  const android = { version: 3, slots: {}, affiliates: {} };
  const kv = createMockKv({ config: JSON.stringify(ios), 'config-android': JSON.stringify(android) });
  await withAdsKv(kv, async () => {
    const routes = freshRoutes();
    for (let i = 0; i < 3; i++) {
      assert.deepEqual((await getAds(routes, {})).body, ios);
      assert.deepEqual((await getAds(routes, { platform: 'android' })).body, android);
    }
    assert.deepEqual([...kv.getCalls].sort(), ['config', 'config-android']);
  });
});
