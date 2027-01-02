'use strict';
const { proHeaders } = require('./billing-fixture');
const { ionCatalog, metalCatalog } = require('./fixtures/battery-catalog');

const test = require('node:test');
const assert = require('node:assert/strict');

async function withEnv(vars, fn) {
  const saved = {};
  for (const key of Object.keys(vars)) {
    saved[key] = process.env[key];
    if (vars[key] === undefined) delete process.env[key];
    else process.env[key] = vars[key];
  }
  try {
    return await fn();
  } finally {
    for (const key of Object.keys(saved)) {
      if (saved[key] === undefined) delete process.env[key];
      else process.env[key] = saved[key];
    }
  }
}

function freshRoutes() {
  delete require.cache[require.resolve('../src/routes')];
  delete require.cache[require.resolve('../src/spapi/listings')];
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

const ENV = { LWA_CLIENT_ID: 'cid', LWA_CLIENT_SECRET: 'sec' };

// sellerIdはSellers APIから解決せず、X-Spapi-Seller-Idヘッダーで渡す方式(OAuth時のselling_partner_idを
// アプリが保持してヘッダー送信する)。テストのゲート通過用に共通のヘッダーセットを用意する。
const PRO_HEADERS = { ...proHeaders(), 'x-spapi-refresh-token': 'rt', 'x-spapi-seller-id': 'SELLER123' };

/**
 * LWAトークン + Listings系APIをまとめてモックするfetch。
 * handlers: { restrictions(url), putItem(url, init), feesEstimate(url, init) } を上書き可能。
 */
function mockFetch(handlers = {}) {
  return async (url, init) => {
    const u = String(url);
    const ok = (jsonBody) => ({
      ok: true,
      status: 200,
      json: async () => jsonBody,
      text: async () => JSON.stringify(jsonBody),
      headers: { get: () => null },
    });
    if (u.includes('api.amazon.com/auth/o2/token')) {
      return ok({ access_token: 'at', expires_in: 3600 });
    }
    if (u.includes('/listings/2021-08-01/restrictions')) {
      return handlers.restrictions ? handlers.restrictions(u, ok) : ok({ restrictions: [] });
    }
    if (u.includes('/listings/2021-08-01/items/')) {
      return handlers.putItem ? handlers.putItem(u, init, ok) : ok({ status: 'ACCEPTED', submissionId: 'sub-1', issues: [] });
    }
    if (u.includes('/catalog/2022-04-01/items/')) {
      return handlers.catalogItem ? handlers.catalogItem(u, ok) : ok({});
    }
    if (u.includes('/products/fees/v0/feesEstimate')) {
      return handlers.feesEstimate ? handlers.feesEstimate(u, init, ok) : ok({ payload: [] });
    }
    throw new Error(`unexpected fetch: ${u}`);
  };
}

/**
 * getMyFeesEstimatesBatchが本番実機で確認済みの応答形(トップレベルが素の配列、
 * 各要素がFeesEstimateResult)でfeesEstimateのモック応答を作る。
 */
function feesEstimateOk(ok, feeDetailList) {
  return ok([
    {
      Status: 'Success',
      FeesEstimate: {
        TotalFeesEstimate: { CurrencyCode: 'JPY', Amount: 0 },
        FeeDetailList: feeDetailList,
      },
    },
  ]);
}

// --- ゲート ---

test('restrictions: 無料は403 plan_required(seller-idも無い完全未認証)', async () => {
  const routes = freshRoutes();
  const res = createMockRes();
  const route = routes.match('GET', '/api/listings/restrictions');
  await route.handler(
    { query: { asin: 'B000TEST', condition: 'used_good' }, headers: {} },
    res
  );
  assert.equal(res.statusCode, 403);
  assert.equal(res.body.error, 'plan_required');
});

test('restrictions: Pro + seller-id + トークンなら通過する', async () => {
  await withEnv(ENV, async () => {
    const routes = freshRoutes();
    const originalFetch = global.fetch;
    global.fetch = mockFetch();
    try {
      const res = createMockRes();
      const route = routes.match('GET', '/api/listings/restrictions');
      await route.handler(
        {
          query: { asin: 'B000TEST', condition: 'used_good' },
          headers: {
            ...proHeaders(),
            'x-spapi-refresh-token': 'rt',
            'x-spapi-seller-id': 'SELLER-PRO',
          },
        },
        res
      );
      assert.equal(res.statusCode, 200);
    } finally {
      global.fetch = originalFetch;
    }
  });
});

test('restrictions: ProでもX-Spapi-Refresh-Tokenが無ければ403 spapi_link_required(.envトークンにフォールバックしない)', async () => {
  await withEnv({ ...ENV, LWA_REFRESH_TOKEN: 'env-rt' }, async () => {
    const routes = freshRoutes();
    const res = createMockRes();
    const route = routes.match('GET', '/api/listings/restrictions');
    await route.handler(
      { query: { asin: 'B000TEST', condition: 'used_good' }, headers: { ...proHeaders(), 'x-spapi-seller-id': 'SELLER123' } },
      res
    );
    assert.equal(res.statusCode, 403);
    assert.equal(res.body.error, 'spapi_link_required');
  });
});

test('restrictions: ProかつトークンありでもX-Spapi-Seller-Idが無ければ403 seller_id_required', async () => {
  await withEnv(ENV, async () => {
    const routes = freshRoutes();
    const res = createMockRes();
    const route = routes.match('GET', '/api/listings/restrictions');
    await route.handler(
      { query: { asin: 'B000TEST', condition: 'used_good' }, headers: { ...proHeaders(), 'x-spapi-refresh-token': 'rt' } },
      res
    );
    assert.equal(res.statusCode, 403);
    assert.equal(res.body.error, 'seller_id_required');
  });
});

test('restrictions: asin欠落は400', async () => {
  const routes = freshRoutes();
  const res = createMockRes();
  const route = routes.match('GET', '/api/listings/restrictions');
  await route.handler(
    { query: {}, headers: PRO_HEADERS },
    res
  );
  assert.equal(res.statusCode, 400);
});

// --- 正常系 ---

test('restrictions: 制限なしは restricted:false', async () => {
  await withEnv(ENV, async () => {
    const routes = freshRoutes();
    const originalFetch = global.fetch;
    global.fetch = mockFetch();
    try {
      const res = createMockRes();
      const route = routes.match('GET', '/api/listings/restrictions');
      await route.handler(
        {
          query: { asin: 'B000TEST', condition: 'used_good' },
          headers: PRO_HEADERS,
        },
        res
      );
      assert.equal(res.statusCode, 200);
      assert.deepEqual(res.body, { restricted: false, message: null, approvalUrl: null });
    } finally {
      global.fetch = originalFetch;
    }
  });
});

test('restrictions: 制限ありは理由メッセージと解除申請リンクを返し、リクエストURLにヘッダー由来のsellerId/conditionTypeが入る', async () => {
  await withEnv(ENV, async () => {
    const routes = freshRoutes();
    const originalFetch = global.fetch;
    let requestedUrl = null;
    global.fetch = mockFetch({
      restrictions: (u, ok) => {
        requestedUrl = u;
        return ok({
          restrictions: [
            {
              marketplaceId: 'A1VC38T7YXB528',
              conditionType: 'used_good',
              reasons: [
                {
                  reasonCode: 'APPROVAL_REQUIRED',
                  message: 'この商品の出品には承認が必要です。',
                  links: [
                    { resource: 'https://sellercentral.amazon.co.jp/approval', verb: 'GET', title: 'Request Approval', type: 'text/html' },
                  ],
                },
              ],
            },
          ],
        });
      },
    });
    try {
      const res = createMockRes();
      const route = routes.match('GET', '/api/listings/restrictions');
      await route.handler(
        {
          query: { asin: 'B000TEST', condition: 'used_good' },
          headers: { ...proHeaders(), 'x-spapi-refresh-token': 'rt-restricted', 'x-spapi-seller-id': 'SELLER123' },
        },
        res
      );
      assert.equal(res.statusCode, 200);
      assert.equal(res.body.restricted, true);
      assert.equal(res.body.message, 'この商品の出品には承認が必要です。');
      assert.equal(res.body.approvalUrl, 'https://sellercentral.amazon.co.jp/approval');
      assert.ok(requestedUrl.includes('sellerId=SELLER123'));
      assert.ok(requestedUrl.includes('conditionType=used_good'));
      assert.ok(requestedUrl.includes('asin=B000TEST'));
      assert.ok(requestedUrl.includes('marketplaceIds=A1VC38T7YXB528'));
    } finally {
      global.fetch = originalFetch;
    }
  });
});

test('restrictions: 異なるX-Spapi-Seller-IdヘッダーはそのままリクエストURLのsellerIdに反映される', async () => {
  await withEnv(ENV, async () => {
    const routes = freshRoutes();
    const originalFetch = global.fetch;
    let requestedUrl = null;
    global.fetch = mockFetch({
      restrictions: (u, ok) => {
        requestedUrl = u;
        return ok({ restrictions: [] });
      },
    });
    try {
      const res = createMockRes();
      const route = routes.match('GET', '/api/listings/restrictions');
      await route.handler(
        {
          query: { asin: 'B000TEST', condition: 'used_good' },
          headers: { ...proHeaders(), 'x-spapi-refresh-token': 'rt', 'x-spapi-seller-id': 'A2OTHERSELLER' },
        },
        res
      );
      assert.equal(res.statusCode, 200);
      assert.ok(requestedUrl.includes('sellerId=A2OTHERSELLER'));
    } finally {
      global.fetch = originalFetch;
    }
  });
});

test('restrictions: condition不正値は400', async () => {
  const routes = freshRoutes();
  const res = createMockRes();
  const route = routes.match('GET', '/api/listings/restrictions');
  await route.handler(
    { query: { asin: 'B000TEST', condition: 'brand_new' }, headers: PRO_HEADERS },
    res
  );
  assert.equal(res.statusCode, 400);
});

// --- 出品系ゲートはPro必須(お試しによる例外は無い) ---
//
// 2026-08-21まではAmazon連携(seller-id + リフレッシュトークン)があれば7日間だけ
// このゲートを通す「お試し」があったが、App Store審査のGuideline 5.6(有料機能を
// 外部アカウントの連携と引き換えに無料開放している、との指摘)を受けて廃止した。
// 無料体験はStoreKitの導入オファーへ移り、その期間中はサブスク加入者として
// X-App-Plan: pro が送られてくるため、サーバーはPro判定だけを見ればよい。

test('restrictions/listings POST: 非Proはseller-id+トークンがあっても403 plan_required(お試し廃止の回帰ガード)', async () => {
  await withEnv(ENV, async () => {
    const routes = freshRoutes();
    // かつてはこの組み合わせでお試しが自動発行され通過していた。
    const headers = { 'x-spapi-refresh-token': 'rt', 'x-spapi-seller-id': 'SELLER-NO-TRIAL' };

    const restrictionsRes = createMockRes();
    await routes
      .match('GET', '/api/listings/restrictions')
      .handler({ query: { asin: 'B000TEST', condition: 'used_good' }, headers }, restrictionsRes);
    assert.equal(restrictionsRes.statusCode, 403);
    assert.equal(restrictionsRes.body.error, 'plan_required');

    const listingsRes = createMockRes();
    await routes.match('POST', '/api/listings').handler(
      {
        body: {
          asin: 'B000TEST',
          sku: 'AMLZ-20260809-001',
          conditionType: 'used_good',
          price: 1500,
          quantity: 1,
          conditionNote: '',
        },
        headers,
      },
      listingsRes
    );
    assert.equal(listingsRes.statusCode, 403);
    assert.equal(listingsRes.body.error, 'plan_required');
  });
});

test('listings POST: Pro + seller-id + トークンなら通過する', async () => {
  await withEnv(ENV, async () => {
    const routes = freshRoutes();
    const originalFetch = global.fetch;
    global.fetch = mockFetch();
    try {
      const res = createMockRes();
      const route = routes.match('POST', '/api/listings');
      await route.handler(
        {
          body: {
            asin: 'B000TEST',
            sku: 'AMLZ-20260809-001',
            conditionType: 'used_good',
            price: 1500,
            quantity: 1,
            conditionNote: '',
          },
          headers: {
            ...proHeaders(),
            'x-spapi-refresh-token': 'rt',
            'x-spapi-seller-id': 'SELLER-PRO',
          },
        },
        res
      );
      assert.equal(res.statusCode, 200);
    } finally {
      global.fetch = originalFetch;
    }
  });
});

test('fees-estimate: Pro + seller-id + トークンなら通過する', async () => {
  await withEnv(ENV, async () => {
    const routes = freshRoutes();
    const originalFetch = global.fetch;
    global.fetch = mockFetch({
      feesEstimate: (u, init, ok) => feesEstimateOk(ok, []),
    });
    try {
      const res = createMockRes();
      const route = routes.match('GET', '/api/fees-estimate');
      await route.handler(
        {
          query: { asin: 'B000TEST', price: '1500' },
          headers: {
            ...proHeaders(),
            'x-spapi-refresh-token': 'rt',
            'x-spapi-seller-id': 'SELLER-PRO',
          },
        },
        res
      );
      assert.equal(res.statusCode, 200);
    } finally {
      global.fetch = originalFetch;
    }
  });
});

test('restrictions/listings POST/fees-estimate: 廃止済みのX-App-Trial:1ヘッダー単体は何も与えない(回帰ガード)', async () => {
  const routes = freshRoutes();

  // seller-id/token無しでX-App-Trial:1だけ送っても、以前のように出品系ゲートを通過しない
  // (isTrialRequest/X-App-Trialの取り扱いは完全に削除済み)。
  const headers = { 'x-app-trial': '1' };

  const restrictionsRes = createMockRes();
  await routes
    .match('GET', '/api/listings/restrictions')
    .handler({ query: { asin: 'B000TEST', condition: 'used_good' }, headers }, restrictionsRes);
  assert.equal(restrictionsRes.statusCode, 403);
  assert.equal(restrictionsRes.body.error, 'plan_required');

  const listingsRes = createMockRes();
  await routes.match('POST', '/api/listings').handler(
    {
      body: {
        asin: 'B000TEST',
        sku: 'AMLZ-20260809-003',
        conditionType: 'used_good',
        price: 1500,
        quantity: 1,
        conditionNote: '',
      },
      headers,
    },
    listingsRes
  );
  assert.equal(listingsRes.statusCode, 403);
  assert.equal(listingsRes.body.error, 'plan_required');

  const feesRes = createMockRes();
  await routes
    .match('GET', '/api/fees-estimate')
    .handler({ query: { asin: 'B000TEST', price: '1500' }, headers }, feesRes);
  assert.equal(feesRes.statusCode, 403);
  assert.equal(feesRes.body.error, 'spapi_link_required');
});

test('ゲート: seller-idだけ(トークン無し・非Pro)は403 plan_required', async () => {
  const routes = freshRoutes();

  // お試し廃止前は「出品者IDだけで他人のお試しを開始・満了させられる」ことが懸念だったが、
  // お試し自体が無くなったため、非Proはプラン判定の時点で一律に弾かれる。
  const res = createMockRes();
  await routes
    .match('GET', '/api/listings/restrictions')
    .handler(
      { query: { asin: 'B000TEST', condition: 'used_good' }, headers: { 'x-spapi-seller-id': 'SELLER-NO-TOKEN' } },
      res
    );
  assert.equal(res.statusCode, 403);
  assert.equal(res.body.error, 'plan_required');
});

test('graph: Keepaグラフ(非出品系Proエンドポイント)は廃止済みのX-App-Trial:1だけでは通らず403 plan_required', async () => {
  const routes = freshRoutes();
  const res = createMockRes();
  const route = routes.match('GET', '/api/graph');
  await route.handler({ query: { asin: 'B000TEST' }, headers: { 'x-app-trial': '1' } }, res);
  assert.equal(res.statusCode, 403);
  assert.equal(res.body.error, 'plan_required');
});

// --- POST /api/listings ---

test('listings POST: 無料は403 plan_required(seller-id無し)、Proでもトークン無しは403 spapi_link_required、Proかつトークンありでもseller_id無しは403 seller_id_required', async () => {
  await withEnv(ENV, async () => {
    const routes = freshRoutes();
    const route = routes.match('POST', '/api/listings');

    const res1 = createMockRes();
    await route.handler({ body: {}, headers: { 'x-spapi-refresh-token': 'rt' } }, res1);
    assert.equal(res1.statusCode, 403);
    assert.equal(res1.body.error, 'plan_required');

    const res2 = createMockRes();
    await route.handler({ body: {}, headers: { ...proHeaders() } }, res2);
    assert.equal(res2.statusCode, 403);
    assert.equal(res2.body.error, 'spapi_link_required');

    const res3 = createMockRes();
    await route.handler({ body: {}, headers: { ...proHeaders(), 'x-spapi-refresh-token': 'rt' } }, res3);
    assert.equal(res3.statusCode, 403);
    assert.equal(res3.body.error, 'seller_id_required');
  });
});

test('listings POST: 入力バリデーション(asin欠落/価格0以下/数量0以下/SKU不正/conditionType不正は400)', async () => {
  // ゲート(requireProByoCredentials)は入力検証より先に走る(plan/token不足時の403を
  // 壊れたbodyの内容に関わらず優先させるため)。そのためこのテストではプラン/トークンの
  // ゲート自体は通過させる必要があり、LWA_CLIENT_ID/LWA_CLIENT_SECRET未設定による
  // 503(spapi_credentials_missing)化を避けるためwithEnv(ENV)で環境変数を設定する。
  await withEnv(ENV, async () => {
    const routes = freshRoutes();
    const route = routes.match('POST', '/api/listings');
    const headers = PRO_HEADERS;
    const valid = {
      asin: 'B000TEST',
      sku: 'AMLZ-20260722-001',
      conditionType: 'used_good',
      price: 1500,
      quantity: 1,
      conditionNote: '状態良好です。',
    };

    for (const broken of [
      { ...valid, asin: '' },
      { ...valid, price: 0 },
      { ...valid, price: 1500.5 },
      { ...valid, quantity: 0 },
      { ...valid, sku: 'bad sku with spaces' },
      { ...valid, conditionType: 'poor' },
    ]) {
      const res = createMockRes();
      await route.handler({ body: broken, headers }, res);
      assert.equal(res.statusCode, 400, JSON.stringify(broken));
    }
  });
});

test('listings POST: putListingsItemへ正しいURL(ヘッダー由来のsellerId)/ボディで送り、ACCEPTED応答を透過する', async () => {
  await withEnv(ENV, async () => {
    const routes = freshRoutes();
    const originalFetch = global.fetch;
    let putUrl = null;
    let putBody = null;
    global.fetch = mockFetch({
      putItem: (u, init, ok) => {
        putUrl = u;
        putBody = JSON.parse(init.body);
        return ok({ sku: 'AMLZ-20260722-001', status: 'ACCEPTED', submissionId: 'sub-99', issues: [] });
      },
    });
    try {
      const res = createMockRes();
      const route = routes.match('POST', '/api/listings');
      await route.handler(
        {
          body: {
            asin: 'B000TEST',
            sku: 'AMLZ-20260722-001',
            conditionType: 'used_good',
            price: 1500,
            quantity: 1,
            conditionNote: '書き込みはありません。',
          },
          headers: { ...proHeaders(), 'x-spapi-refresh-token': 'rt-put', 'x-spapi-seller-id': 'SELLER123' },
        },
        res
      );
      assert.equal(res.statusCode, 200);
      assert.equal(res.body.status, 'ACCEPTED');
      assert.equal(res.body.submissionId, 'sub-99');
      assert.deepEqual(res.body.issues, []);

      // PUT URL: sellerId(ヘッダー由来) + SKU + marketplaceIds
      assert.ok(putUrl.includes('/listings/2021-08-01/items/SELLER123/AMLZ-20260722-001'));
      assert.ok(putUrl.includes('marketplaceIds=A1VC38T7YXB528'));

      // ボディ: productType/requirements/attributes(spec準拠)
      assert.equal(putBody.productType, 'PRODUCT');
      assert.equal(putBody.requirements, 'LISTING_OFFER_ONLY');
      const attrs = putBody.attributes;
      assert.deepEqual(attrs.merchant_suggested_asin, [{ value: 'B000TEST', marketplace_id: 'A1VC38T7YXB528' }]);
      assert.deepEqual(attrs.condition_type, [{ value: 'used_good', marketplace_id: 'A1VC38T7YXB528' }]);
      assert.deepEqual(attrs.condition_note, [
        { language_tag: 'ja_JP', value: '書き込みはありません。', marketplace_id: 'A1VC38T7YXB528' },
      ]);
      assert.deepEqual(attrs.purchasable_offer, [
        {
          currency: 'JPY',
          marketplace_id: 'A1VC38T7YXB528',
          our_price: [{ schedule: [{ value_with_tax: 1500 }] }],
        },
      ]);
      assert.deepEqual(attrs.fulfillment_availability, [
        { fulfillment_channel_code: 'DEFAULT', quantity: 1 },
      ]);
    } finally {
      global.fetch = originalFetch;
    }
  });
});

test('listings POST: 異なるX-Spapi-Seller-IdヘッダーはそのままputListingsItemのURLパスに反映される', async () => {
  await withEnv(ENV, async () => {
    const routes = freshRoutes();
    const originalFetch = global.fetch;
    let putUrl = null;
    global.fetch = mockFetch({
      putItem: (u, init, ok) => {
        putUrl = u;
        return ok({ status: 'ACCEPTED', submissionId: 'sub-other', issues: [] });
      },
    });
    try {
      const res = createMockRes();
      const route = routes.match('POST', '/api/listings');
      await route.handler(
        {
          body: {
            asin: 'B000TEST',
            sku: 'AMLZ-20260722-003',
            conditionType: 'used_good',
            price: 1500,
            quantity: 1,
            conditionNote: '',
          },
          headers: { ...proHeaders(), 'x-spapi-refresh-token': 'rt', 'x-spapi-seller-id': 'A2OTHERSELLER' },
        },
        res
      );
      assert.equal(res.statusCode, 200);
      assert.ok(putUrl.includes('/listings/2021-08-01/items/A2OTHERSELLER/AMLZ-20260722-003'));
    } finally {
      global.fetch = originalFetch;
    }
  });
});

test('listings POST: INVALID応答(issues付き)もそのまま透過する(日本語化しない)', async () => {
  await withEnv(ENV, async () => {
    const routes = freshRoutes();
    const originalFetch = global.fetch;
    global.fetch = mockFetch({
      putItem: (u, init, ok) =>
        ok({
          sku: 'AMLZ-20260722-002',
          status: 'INVALID',
          submissionId: 'sub-bad',
          issues: [{ code: '90220', message: 'Value is invalid for purchasable_offer.', severity: 'ERROR', attributeNames: ['purchasable_offer'] }],
        }),
    });
    try {
      const res = createMockRes();
      const route = routes.match('POST', '/api/listings');
      await route.handler(
        {
          body: {
            asin: 'B000TEST',
            sku: 'AMLZ-20260722-002',
            conditionType: 'used_acceptable',
            price: 800,
            quantity: 1,
            conditionNote: '',
          },
          headers: { ...proHeaders(), 'x-spapi-refresh-token': 'rt-invalid', 'x-spapi-seller-id': 'SELLER123' },
        },
        res
      );
      assert.equal(res.statusCode, 200);
      assert.equal(res.body.status, 'INVALID');
      assert.equal(res.body.issues[0].message, 'Value is invalid for purchasable_offer.');
      // conditionNoteが空文字のときはcondition_note属性自体を送らない
    } finally {
      global.fetch = originalFetch;
    }
  });

// --- POST /api/listings: fulfillmentChannel(FBA) ---

test('listings POST: fulfillmentChannel省略時はDEFAULT(従来通りquantity付き)', async () => {
  await withEnv(ENV, async () => {
    const routes = freshRoutes();
    const originalFetch = global.fetch;
    let putBody = null;
    global.fetch = mockFetch({
      putItem: (u, init, ok) => {
        putBody = JSON.parse(init.body);
        return ok({ status: 'ACCEPTED', submissionId: 'sub-default', issues: [] });
      },
    });
    try {
      const res = createMockRes();
      const route = routes.match('POST', '/api/listings');
      await route.handler(
        {
          body: {
            asin: 'B000TEST',
            sku: 'AMLZ-20260728-001',
            conditionType: 'used_good',
            price: 1500,
            quantity: 2,
            conditionNote: '',
          },
          headers: PRO_HEADERS,
        },
        res
      );
      assert.equal(res.statusCode, 200);
      assert.deepEqual(putBody.attributes.fulfillment_availability, [
        { fulfillment_channel_code: 'DEFAULT', quantity: 2 },
      ]);
    } finally {
      global.fetch = originalFetch;
    }
  });
});

test('listings POST: fulfillmentChannel=AMAZON_JPはquantityなしのAMAZON_JPになる', async () => {
  await withEnv(ENV, async () => {
    const routes = freshRoutes();
    const originalFetch = global.fetch;
    let putBody = null;
    global.fetch = mockFetch({
      putItem: (u, init, ok) => {
        putBody = JSON.parse(init.body);
        return ok({ status: 'ACCEPTED', submissionId: 'sub-fba', issues: [] });
      },
    });
    try {
      const res = createMockRes();
      const route = routes.match('POST', '/api/listings');
      await route.handler(
        {
          body: {
            asin: 'B000TEST',
            sku: 'AMLZ-20260728-002',
            conditionType: 'used_good',
            price: 1500,
            quantity: 2,
            conditionNote: '',
            fulfillmentChannel: 'AMAZON_JP',
          },
          headers: PRO_HEADERS,
        },
        res
      );
      assert.equal(res.statusCode, 200);
      assert.deepEqual(putBody.attributes.fulfillment_availability, [
        { fulfillment_channel_code: 'AMAZON_JP' },
      ]);
    } finally {
      global.fetch = originalFetch;
    }
  });
});

test('listings POST: fulfillmentChannel不正値は400', async () => {
  await withEnv(ENV, async () => {
    const routes = freshRoutes();
    const res = createMockRes();
    const route = routes.match('POST', '/api/listings');
    await route.handler(
      {
        body: {
          asin: 'B000TEST',
          sku: 'AMLZ-20260728-003',
          conditionType: 'used_good',
          price: 1500,
          quantity: 1,
          conditionNote: '',
          fulfillmentChannel: 'FBA_JP',
        },
        headers: PRO_HEADERS,
      },
      res
    );
    assert.equal(res.statusCode, 400);
  });
});

// --- 危険物・電池の申告(FBA) ---

const FBA_INPUT = {
  asin: 'B000TEST',
  sku: 'AMLZ-20260728-010',
  conditionType: 'used_good',
  price: 1500,
  quantity: 1,
  conditionNote: '',
};

async function postListing(body) {
  const routes = freshRoutes();
  const originalFetch = global.fetch;
  let putBody = null;
  global.fetch = mockFetch({
    putItem: (u, init, ok) => {
      putBody = JSON.parse(init.body);
      return ok({ status: 'ACCEPTED', submissionId: 's', issues: [] });
    },
  });
  try {
    const res = createMockRes();
    await routes.match('POST', '/api/listings').handler({ body, headers: PRO_HEADERS }, res);
    return { res, putBody };
  } finally {
    global.fetch = originalFetch;
  }
}

test('listings POST: FBA + dangerousGoods(none/none)は危険物規制・電池の属性を付ける', async () => {
  await withEnv(ENV, async () => {
    const { res, putBody } = await postListing({
      ...FBA_INPUT,
      fulfillmentChannel: 'AMAZON_JP',
      dangerousGoods: { hazmat: 'none', batteries: 'none' },
    });
    assert.equal(res.statusCode, 200);
    assert.deepEqual(putBody.attributes.supplier_declared_dg_hz_regulation, [
      { value: 'not_applicable', marketplace_id: 'A1VC38T7YXB528' },
    ]);
    assert.deepEqual(putBody.attributes.batteries_required, [
      { value: false, marketplace_id: 'A1VC38T7YXB528' },
    ]);
  });
});

test('listings POST: FBA + 電池あり/危険物ありは422でAmazonを呼ばない', async () => {
  await withEnv(ENV, async () => {
    for (const dg of [
      { hazmat: 'none', batteries: 'required' },
      { hazmat: 'applicable', batteries: 'none' },
    ]) {
      const { res, putBody } = await postListing({ ...FBA_INPUT, fulfillmentChannel: 'AMAZON_JP', dangerousGoods: dg });
      assert.equal(res.statusCode, 422);
      assert.equal(res.body.error, 'dangerous_goods_unsupported');
      assert.equal(putBody, null);
    }
  });
});

test('listings POST: dangerousGoods無し(旧アプリ)と自己発送では属性を付けない', async () => {
  await withEnv(ENV, async () => {
    const a = await postListing({ ...FBA_INPUT, fulfillmentChannel: 'AMAZON_JP' });
    assert.equal(a.res.statusCode, 200);
    assert.equal(a.putBody.attributes.batteries_required, undefined);
    assert.equal(a.putBody.attributes.supplier_declared_dg_hz_regulation, undefined);
    const b = await postListing({ ...FBA_INPUT, dangerousGoods: { hazmat: 'none', batteries: 'none' } });
    assert.equal(b.res.statusCode, 200);
    assert.equal(b.putBody.attributes.batteries_required, undefined);
    // 自己発送では申告ありでも422にせず属性も付けない(従来動作を変えない)。
    const c = await postListing({ ...FBA_INPUT, dangerousGoods: { hazmat: 'none', batteries: 'required' } });
    assert.equal(c.res.statusCode, 200);
    assert.equal(c.putBody.attributes.batteries_required, undefined);
  });
});

test('listings POST: dangerousGoodsの不正値は400', async () => {
  await withEnv(ENV, async () => {
    for (const dg of [{ hazmat: 'x', batteries: 'none' }, { hazmat: 'none', batteries: 'yes' }, 'none']) {
      const { res } = await postListing({ ...FBA_INPUT, fulfillmentChannel: 'AMAZON_JP', dangerousGoods: dg });
      assert.equal(res.statusCode, 400);
    }
  });
});

async function postFbaWithCatalog(catalogHandler) {
  const routes = freshRoutes();
  const originalFetch = global.fetch;
  let putCalls = 0;
  let catalogCalls = 0;
  global.fetch = mockFetch({
    catalogItem: (u, ok) => {
      catalogCalls += 1;
      return catalogHandler(ok);
    },
    putItem: (u, init, ok) => {
      putCalls += 1;
      return ok({ status: 'ACCEPTED', submissionId: 's', issues: [] });
    },
  });
  try {
    const route = routes.match('POST', '/api/listings');
    const body = { ...FBA_INPUT, fulfillmentChannel: 'AMAZON_JP', dangerousGoods: { hazmat: 'none', batteries: 'none' } };
    const res = createMockRes();
    await route.handler({ body, headers: PRO_HEADERS }, res);
    const res2 = createMockRes();
    await route.handler({ body, headers: PRO_HEADERS }, res2);
    return { res, res2, putCalls: () => putCalls, catalogCalls: () => catalogCalls };
  } finally {
    global.fetch = originalFetch;
  }
}

test('listings POST: アプリが「なし」でもカタログが電池ありなら422でputしない(ASINキャッシュで2回目は再取得しない)', async () => {
  await withEnv(ENV, async () => {
    const r = await postFbaWithCatalog((ok) => ok({ attributes: { batteries_required: [{ value: true }] } }));
    assert.equal(r.res.statusCode, 422);
    assert.equal(r.res.body.error, 'dangerous_goods_unsupported');
    assert.equal(r.res2.statusCode, 422);
    assert.equal(r.putCalls(), 0);
    assert.equal(r.catalogCalls(), 1);
  });
});

test('listings POST: カタログが危険物該当でも422', async () => {
  await withEnv(ENV, async () => {
    const r = await postFbaWithCatalog((ok) =>
      ok({ attributes: { supplier_declared_dg_hz_regulation: [{ value: 'ghs' }] } }));
    assert.equal(r.res.statusCode, 422);
    assert.equal(r.putCalls(), 0);
  });
});

test('listings POST: カタログ取得失敗なら止めずに出品へ進む(失敗はキャッシュしない)', async () => {
  await withEnv(ENV, async () => {
    // 400はSP-APIクライアントがリトライしない失敗(テストを遅くしないため)。
    const r = await postFbaWithCatalog(() => ({
      ok: false,
      status: 400,
      json: async () => ({}),
      text: async () => 'bad request',
      headers: { get: () => null },
    }));
    assert.equal(r.res.statusCode, 200);
    assert.equal(r.res2.statusCode, 200);
    assert.equal(r.putCalls(), 2);
    assert.equal(r.catalogCalls(), 2);
  });
});

// 既存の4項目だけを取り出す(batteryは別のテストで確認する)。
const summaryOf = ({ battery, ...rest }) => rest;

async function getDangerousGoods(catalogItem, headers = PRO_HEADERS) {
  const routes = freshRoutes();
  const originalFetch = global.fetch;
  let url = null;
  global.fetch = mockFetch({
    catalogItem: (u, ok) => {
      url = u;
      if (catalogItem instanceof Error) throw catalogItem;
      return ok(catalogItem);
    },
  });
  try {
    const res = createMockRes();
    await routes
      .match('GET', '/api/listings/dangerous-goods')
      .handler({ query: { asin: 'B000TEST' }, headers }, res);
    return { res, url };
  } finally {
    global.fetch = originalFetch;
  }
}

test('dangerous-goods: 電池あり・危険物該当を解釈する', async () => {
  await withEnv(ENV, async () => {
    const { res, url } = await getDangerousGoods({
      attributes: {
        batteries_required: [{ value: true }],
        supplier_declared_dg_hz_regulation: [{ value: 'not_applicable' }, { value: 'ghs' }],
      },
      productTypes: [{ productType: 'HEADPHONES' }],
    });
    assert.equal(res.statusCode, 200);
    assert.deepEqual(summaryOf(res.body), { batteriesRequired: true, hazmat: 'applicable', hazmatUnknown: false, productType: 'HEADPHONES', caution: false });
    assert.ok(url.includes('includedData=attributes%2CproductTypes%2Csummaries') || url.includes('includedData=attributes,productTypes,summaries'));
  });
});

test('dangerous-goods: 電池なし・全てnot_applicable', async () => {
  await withEnv(ENV, async () => {
    const { res } = await getDangerousGoods({
      attributes: {
        batteries_required: [{ value: false }],
        supplier_declared_dg_hz_regulation: [{ value: 'not_applicable' }],
      },
      productTypes: [{ productType: 'BOOK' }],
    });
    assert.deepEqual(summaryOf(res.body), { batteriesRequired: false, hazmat: 'not_applicable', hazmatUnknown: false, productType: 'BOOK', caution: false });
  });
});

test('dangerous-goods: 属性なしはnull、電池系productTypeならcaution、そうでなければcautionなし', async () => {
  await withEnv(ENV, async () => {
    const a = await getDangerousGoods({ attributes: {}, productTypes: [{ productType: 'HEADPHONES' }] });
    assert.deepEqual(summaryOf(a.res.body), { batteriesRequired: null, hazmat: null, hazmatUnknown: false, productType: 'HEADPHONES', caution: true });
    const b = await getDangerousGoods({ attributes: {}, productTypes: [{ productType: 'BOOK' }] });
    assert.equal(b.res.body.caution, false);
    const c = await getDangerousGoods({ attributes: { batteries_included: [{ value: true }] } });
    assert.equal(c.res.body.batteriesRequired, true);
    assert.equal(c.res.body.productType, null);
  });
});

test('dangerous-goods: トークン無しはProでも403 spapi_link_required(.envトークンにフォールバックしない)、asin無しは400', async () => {
  await withEnv({ ...ENV, LWA_REFRESH_TOKEN: 'server-rt' }, async () => {
    const routes = freshRoutes();
    const route = routes.match('GET', '/api/listings/dangerous-goods');
    for (const headers of [{}, { ...proHeaders() }]) {
      const res = createMockRes();
      await route.handler({ query: { asin: 'B000TEST' }, headers }, res);
      assert.equal(res.statusCode, 403);
      assert.equal(res.body.error, 'spapi_link_required');
      assert.match(res.body.message, /危険物・電池/);
    }
    const res2 = createMockRes();
    await route.handler({ query: {}, headers: PRO_HEADERS }, res2);
    assert.equal(res2.statusCode, 400);
  });
});

test('dangerous-goods: 非Proでもseller-id無しでも、利用者自身のトークンがあれば200', async () => {
  await withEnv(ENV, async () => {
    const { res } = await getDangerousGoods(
      { attributes: { batteries_required: [{ value: true }] } },
      { 'x-spapi-refresh-token': 'rt' }
    );
    assert.equal(res.statusCode, 200);
    assert.equal(res.body.batteriesRequired, true);
  });
});

// --- GET /api/fees-estimate ---

// --- 電池入り商品の FBA 出品(batteriesIncluded を送る新しいアプリ) ---

const MSG = {
  hazmat: '危険物に該当する商品はアプリからFBA出品できません。セラーセントラルから出品してください。',
  batteryProduct: '電池そのものの商品はアプリからFBA出品できません。セラーセントラルから出品してください。',
  uses: 'Amazonの商品情報では電池を使う商品です。仕入れ内容で電池を選び直してください。',
  lithiumIncluded: 'Amazonの商品情報ではリチウム電池が付属する商品です。仕入れ内容で電池を選び直してください。',
  noComposition: '電池の材質が選ばれていません。仕入れ内容で電池の材質を選んでください。',
  mismatch: '電池の材質がAmazonの商品情報と違います。仕入れ内容で確認してください。',
  unsupported: 'この種類の電池はアプリからFBA出品できません。セラーセントラルから出品してください。',
  fetchFailed: 'Amazonから電池の情報を取得できませんでした。時間をおいてもう一度お試しください。',
  missing: (...names) =>
    `Amazonに${names.map((n) => `「${n}」`).join('')}が登録されていないため、アプリからFBA出品できません。セラーセントラルから出品してください。`,
};

const CATALOG_DOWN = () => ({
  ok: false,
  status: 400,
  json: async () => ({}),
  text: async () => 'bad request',
  headers: { get: () => null },
});

// catalog: カタログ応答のオブジェクト、または CATALOG_DOWN。
async function postBattery(dg, catalog, extra = {}) {
  const routes = freshRoutes();
  const originalFetch = global.fetch;
  const originalError = console.error;
  const logs = [];
  console.error = (...args) => logs.push(args.join(' '));
  let putBody = null;
  let catalogCalls = 0;
  global.fetch = mockFetch({
    catalogItem: (u, ok) => {
      catalogCalls += 1;
      return catalog === CATALOG_DOWN ? CATALOG_DOWN() : ok(catalog);
    },
    putItem: (u, init, ok) => {
      putBody = JSON.parse(init.body);
      return ok({ status: 'ACCEPTED', submissionId: 's', issues: [] });
    },
  });
  try {
    const res = createMockRes();
    const body = { ...FBA_INPUT, fulfillmentChannel: 'AMAZON_JP', dangerousGoods: dg, ...extra };
    await routes.match('POST', '/api/listings').handler({ body, headers: PRO_HEADERS }, res);
    return { res, putBody, catalogCalls, logs };
  } finally {
    global.fetch = originalFetch;
    console.error = originalError;
  }
}

const DG_NONE = { hazmat: 'none', batteries: 'none', batteriesIncluded: false };
const DG_SEPARATE = { hazmat: 'none', batteries: 'required', batteriesIncluded: false };
const dgIncluded = (cellComposition) => ({
  hazmat: 'none', batteries: 'required', batteriesIncluded: true, cellComposition,
});
const DRY_CATALOG = {
  attributes: {
    batteries_required: [{ value: true }],
    batteries_included: [{ value: true }],
    battery: [{ cell_composition: [{ value: 'alkaline' }] }],
  },
};

async function assertBlocked(dg, catalog, message) {
  const r = await postBattery(dg, catalog);
  assert.equal(r.res.statusCode, 422, message);
  assert.deepEqual(r.res.body, { error: 'dangerous_goods_unsupported', message });
  assert.equal(r.putBody, null);
}

async function assertListed(dg, catalog) {
  const r = await postBattery(dg, catalog);
  assert.equal(r.res.statusCode, 200, JSON.stringify(r.res.body));
  assert.equal(r.putBody.productType, 'PRODUCT');
  assert.equal(r.putBody.requirements, 'LISTING_OFFER_ONLY');
  return r.putBody.attributes;
}

const flag = (value) => [{ value, marketplace_id: 'A1VC38T7YXB528' }];

test('battery: なし・別売り・乾電池付属は出品でき、申告どおりの属性を送る', async () => {
  await withEnv(ENV, async () => {
    const none = await assertListed(DG_NONE, {});
    assert.deepEqual(none.supplier_declared_dg_hz_regulation, flag('not_applicable'));
    assert.deepEqual(none.batteries_required, flag(false));
    assert.equal(none.batteries_included, undefined);

    const separate = await assertListed(DG_SEPARATE, { attributes: { batteries_required: [{ value: true }] } });
    assert.deepEqual(separate.supplier_declared_dg_hz_regulation, flag('not_applicable'));
    assert.deepEqual(separate.batteries_required, flag(true));
    assert.deepEqual(separate.batteries_included, flag(false));
    assert.equal(separate.battery, undefined);

    const dry = await assertListed(dgIncluded('NiMh'), DRY_CATALOG);
    assert.deepEqual(dry.batteries_required, flag(true));
    assert.deepEqual(dry.batteries_included, flag(true));
    assert.deepEqual(dry.battery, [{ cell_composition: [{ value: 'NiMh' }], marketplace_id: 'A1VC38T7YXB528' }]);
    assert.equal(dry.num_batteries, undefined);
  });
});

test('battery: そろったリチウムはカタログの値で出品し、余分な属性を送らない', async () => {
  await withEnv(ENV, async () => {
    const ion = await assertListed(dgIncluded('lithium_ion'), ionCatalog());
    assert.deepEqual(Object.keys(ion.battery[0]).sort(), ['cell_composition', 'marketplace_id', 'weight']);
    assert.deepEqual(Object.keys(ion.lithium_battery[0]).sort(), ['energy_content', 'marketplace_id', 'packaging']);
    assert.equal(ion.num_batteries.length, 2);
    assert.deepEqual(ion.number_of_lithium_ion_cells, flag(1));
    assert.doesNotMatch(JSON.stringify(ion), /average_life|charge_time|voltage|extra/);

    const metal = await assertListed(dgIncluded('lithium_metal'), metalCatalog());
    assert.deepEqual(metal.number_of_lithium_metal_cells, flag(2));
    assert.deepEqual(metal.lithium_battery[0].weight, [{ value: 0.1, unit: 'grams' }]);
  });
});

test('battery: 危険物(申告・カタログ)と電池そのものの商品は422', async () => {
  await withEnv(ENV, async () => {
    const r = await postBattery({ ...DG_NONE, hazmat: 'applicable' }, {});
    assert.equal(r.res.body.message, MSG.hazmat);
    assert.equal(r.catalogCalls, 0);
    const ghs = { attributes: { supplier_declared_dg_hz_regulation: [{ value: 'ghs' }] } };
    for (const dg of [DG_NONE, DG_SEPARATE, dgIncluded('alkaline')]) {
      await assertBlocked(dg, ghs, MSG.hazmat);
      await assertBlocked(dg, { productTypes: [{ productType: 'BATTERY' }] }, MSG.batteryProduct);
    }
    await assertBlocked(
      dgIncluded('lithium_ion'),
      ionCatalog({ lithium_battery: [{ packaging: [{ value: 'batteries_only' }] }] }),
      MSG.batteryProduct
    );
  });
});

test('battery: なしなのにカタログが電池あり・付属ありは422', async () => {
  await withEnv(ENV, async () => {
    await assertBlocked(DG_NONE, { attributes: { batteries_required: [{ value: true }] } }, MSG.uses);
    await assertBlocked(
      DG_NONE,
      { attributes: { batteries_required: [{ value: false }], batteries_included: [{ value: true }] } },
      MSG.uses
    );
  });
});

test('battery: 別売りなのにリチウム付属は422、乾電池付属は出品', async () => {
  await withEnv(ENV, async () => {
    await assertBlocked(DG_SEPARATE, ionCatalog(), MSG.lithiumIncluded);
    await assertListed(DG_SEPARATE, DRY_CATALOG);
  });
});

test('battery: 材質なし・対応外は422', async () => {
  await withEnv(ENV, async () => {
    for (const c of [undefined, null, '']) await assertBlocked(dgIncluded(c), DRY_CATALOG, MSG.noComposition);
    await assertBlocked(dgIncluded('lead_acid'), DRY_CATALOG, MSG.unsupported);
  });
});

test('battery: 材質の食い違いは422', async () => {
  await withEnv(ENV, async () => {
    await assertBlocked(dgIncluded('alkaline'), ionCatalog(), MSG.mismatch);
    await assertBlocked(dgIncluded('lithium_polymer'), ionCatalog(), MSG.mismatch);
    await assertBlocked(dgIncluded('lithium_ion'), DRY_CATALOG, MSG.mismatch);
  });
});

test('battery: リチウムの不足は項目名を示して422', async () => {
  await withEnv(ENV, async () => {
    await assertBlocked(
      dgIncluded('lithium_ion'),
      ionCatalog({ num_batteries: undefined, number_of_lithium_ion_cells: undefined }),
      MSG.missing('電池の種類と数', 'リチウムイオン電池の数')
    );
    const noComposition = ionCatalog({ battery: [{ weight: [{ value: 1, unit: 'grams' }] }] });
    await assertBlocked(dgIncluded('lithium_ion'), noComposition, MSG.missing('電池の材質'));
  });
});

test('battery: カタログ取得失敗はリチウムだけ止め、それ以外はログを残して進める', async () => {
  await withEnv(ENV, async () => {
    for (const c of ['lithium_ion', 'lithium']) await assertBlocked(dgIncluded(c), CATALOG_DOWN, MSG.fetchFailed);
    for (const dg of [DG_NONE, DG_SEPARATE, dgIncluded('alkaline')]) {
      const r = await postBattery(dg, CATALOG_DOWN);
      assert.equal(r.res.statusCode, 200);
      assert.ok(r.putBody);
      assert.ok(r.logs.some((l) => l.includes('[listings:dg-precheck]')));
    }
    await assertBlocked(dgIncluded(undefined), CATALOG_DOWN, MSG.noComposition);
  });
});

test('battery: batteriesIncluded が null なら古いアプリと同じ文言・送信内容', async () => {
  await withEnv(ENV, async () => {
    const legacy = { hazmat: 'none', batteries: 'none' };
    const a = await postBattery(legacy, {});
    const b = await postBattery({ ...legacy, batteriesIncluded: null, cellComposition: null }, {});
    assert.deepEqual(b.putBody, a.putBody);
    const c = await postBattery({ hazmat: 'none', batteries: 'required', batteriesIncluded: null }, {});
    assert.equal(c.res.body.message, '電池・危険物を含む商品はアプリからFBA出品できません。セラーセントラルから出品してください。');
    const d = await postBattery(legacy, ionCatalog());
    assert.equal(d.res.body.message, 'Amazonのカタログ上、電池・危険物を含む商品です。セラーセントラルから出品してください。');
  });
});

test('battery: 自己発送では検証もカタログ取得も電池の属性送信もしない', async () => {
  await withEnv(ENV, async () => {
    const r = await postBattery(dgIncluded('lead_acid'), ionCatalog(), { fulfillmentChannel: 'DEFAULT' });
    assert.equal(r.res.statusCode, 200);
    assert.equal(r.catalogCalls, 0);
    assert.equal(r.putBody.attributes.batteries_required, undefined);
    assert.equal(r.putBody.attributes.battery, undefined);
  });
});

test('battery: batteriesIncluded / cellComposition の型違いは400', async () => {
  await withEnv(ENV, async () => {
    for (const extra of [{ batteriesIncluded: 'true' }, { batteriesIncluded: 1 }, { cellComposition: 1 }, { cellComposition: {} }]) {
      const r = await postBattery({ ...DG_NONE, ...extra }, {});
      assert.equal(r.res.statusCode, 400, JSON.stringify(extra));
      assert.equal(r.putBody, null);
    }
  });
});

const BARE_ION = () => ionCatalog({
  num_batteries: undefined,
  number_of_lithium_ion_cells: undefined,
  lithium_battery: [{ packaging: [{ value: 'batteries_contained_in_equipment' }] }],
});
const withInput = (batteryInput) => ({ ...dgIncluded('lithium_ion'), batteryInput });

test('batteryInput: 補った値を Amazon に送り、ログに出さない', async () => {
  await withEnv(ENV, async () => {
    const r = await postBattery(
      withInput({ batteryCount: 17, ionCells: 19, energy: { value: 29999, unit: 'milliampere_hour' }, extra: 'x' }),
      BARE_ION()
    );
    assert.equal(r.res.statusCode, 200, JSON.stringify(r.res.body));
    const a = r.putBody.attributes;
    assert.deepEqual(a.num_batteries, [{ quantity: 17, type: 'lithium_ion', marketplace_id: 'A1VC38T7YXB528' }]);
    assert.deepEqual(a.number_of_lithium_ion_cells, flag(19));
    assert.deepEqual(a.lithium_battery, [{
      packaging: [{ value: 'batteries_contained_in_equipment' }],
      energy_content: [{ value: 29999, unit: 'milliampere_hour' }],
      marketplace_id: 'A1VC38T7YXB528',
    }]);
    assert.doesNotMatch(r.logs.join(' '), /29999|batteryInput/);
  });
});

test('batteryInput: 範囲の端と null は受け付ける', async () => {
  await withEnv(ENV, async () => {
    for (const input of [
      { batteryCount: 1, ionCells: 20, energy: { value: 0.01, unit: 'watt_hours' } },
      { batteryCount: 20, ionCells: 1, energy: { value: 100, unit: 'watt_hours' } },
      { energy: { value: 1, unit: 'milliampere_hour' } },
      { energy: { value: 30000, unit: 'milliampere_hour' } },
      null,
      { batteryCount: null, ionCells: null, energy: null },
    ]) {
      await assertListed(withInput(input), ionCatalog());
    }
    const r = await postBattery(withInput({}), BARE_ION());
    assert.match(r.res.body.message, /仕入れ内容を開いて入力してください。$/);
    assert.equal(r.putBody, null);
  });
});

test('batteryInput: 型違い・範囲外は400', async () => {
  await withEnv(ENV, async () => {
    const energy = (value, unit = 'watt_hours') => ({ energy: { value, unit } });
    for (const input of [
      [], 'x', 1, true,
      { batteryCount: 0 }, { batteryCount: 21 }, { batteryCount: 1.5 }, { batteryCount: '1' },
      { ionCells: 0 }, { ionCells: 21 }, { ionCells: 1.5 }, { ionCells: '1' },
      { energy: 1 }, { energy: [] }, { energy: 'x' }, { energy: {} },
      energy(0.009), energy(100.1), energy('1'), energy(null), energy(Infinity), energy(1, 'kilowatt_hours'),
      energy(0.5, 'milliampere_hour'), energy(30001, 'milliampere_hour'), energy(1, 'constructor'),
    ]) {
      const r = await postBattery(withInput(input), BARE_ION());
      assert.equal(r.res.statusCode, 400, JSON.stringify(input));
      assert.equal(r.res.body.error, 'invalid_request');
      assert.match(r.res.body.message, /^dangerousGoods\.batteryInput/);
      assert.equal(r.putBody, null);
    }
  });
});

test('dangerous-goods: battery を返し、生の属性は含めない(キャッシュ後も同じ)', async () => {
  await withEnv(ENV, async () => {
    const { res } = await getDangerousGoods(ionCatalog());
    assert.deepEqual(res.body, {
      batteriesRequired: true,
      hazmat: null,
      hazmatUnknown: false,
      productType: 'HEADPHONES',
      caution: true,
      battery: {
        included: true,
        composition: 'lithium_ion',
        kind: 'lithium',
        weightGrams: 4.5,
        energyWh: 1.5,
        capacityMah: null,
        packaging: 'batteries_contained_in_equipment',
        missing: [],
        isBatteryProduct: false,
      },
    });
  });
});

// --- 危険物の登録が「不明」の商品 ---

const HAZMAT_UNKNOWN_MESSAGE =
  'Amazonの商品情報では、危険物に該当するか不明です。仕入れ内容を開いて、該当するかを選んでください。';
const hazmatCatalog = (...values) => ({
  attributes: { supplier_declared_dg_hz_regulation: values.map((value) => ({ value })) },
});
const UNKNOWN_CATALOGS = [['unknown'], ['unknown', 'not_applicable']];

test('dangerous-goods: hazmatUnknown は unknown と not_applicable だけのとき true', async () => {
  await withEnv(ENV, async () => {
    for (const values of UNKNOWN_CATALOGS) {
      const { res } = await getDangerousGoods(hazmatCatalog(...values));
      assert.equal(res.body.hazmat, 'applicable', String(values));
      assert.equal(res.body.hazmatUnknown, true, String(values));
    }
    for (const values of [['unknown', 'waste'], ['ghs'], ['not_applicable']]) {
      const { res } = await getDangerousGoods(hazmatCatalog(...values));
      assert.equal(res.body.hazmatUnknown, false, String(values));
    }
  });
});

test('hazmatConfirmed: 不明の商品は true なら not_applicable を申告して出品する', async () => {
  await withEnv(ENV, async () => {
    for (const values of UNKNOWN_CATALOGS) {
      const attributes = await assertListed({ ...DG_NONE, hazmatConfirmed: true }, hazmatCatalog(...values));
      assert.deepEqual(attributes.supplier_declared_dg_hz_regulation, flag('not_applicable'));
      assert.equal(attributes.hazmatConfirmed, undefined);
    }
  });
});

test('hazmatConfirmed: 不明の商品は false なら選ぶよう案内し、キーなし・null は今の文言', async () => {
  await withEnv(ENV, async () => {
    for (const values of UNKNOWN_CATALOGS) {
      const catalog = hazmatCatalog(...values);
      await assertBlocked({ ...DG_NONE, hazmatConfirmed: false }, catalog, HAZMAT_UNKNOWN_MESSAGE);
      await assertBlocked(DG_NONE, catalog, MSG.hazmat);
      await assertBlocked({ ...DG_NONE, hazmatConfirmed: null }, catalog, MSG.hazmat);
    }
  });
});

test('hazmatConfirmed: true でも輸送などの規制と申告の該当は止まる', async () => {
  await withEnv(ENV, async () => {
    const confirmed = { ...DG_NONE, hazmatConfirmed: true };
    await assertBlocked(confirmed, hazmatCatalog('unknown', 'waste'), MSG.hazmat);
    await assertBlocked(confirmed, hazmatCatalog('transportation'), MSG.hazmat);
    await assertBlocked({ ...confirmed, hazmat: 'applicable' }, hazmatCatalog('unknown'), MSG.hazmat);
  });
});

test('hazmatConfirmed: 電池の申告が無い古いアプリは今のまま', async () => {
  await withEnv(ENV, async () => {
    for (const extra of [{}, { hazmatConfirmed: true }]) {
      const r = await postBattery({ hazmat: 'none', batteries: 'none', ...extra }, hazmatCatalog('unknown'));
      assert.equal(r.res.statusCode, 422);
      assert.equal(r.res.body.message, 'Amazonのカタログ上、電池・危険物を含む商品です。セラーセントラルから出品してください。');
      assert.equal(r.putBody, null);
    }
  });
});

test('hazmatConfirmed: 型違いは400', async () => {
  await withEnv(ENV, async () => {
    for (const hazmatConfirmed of ['true', 1, {}]) {
      const r = await postBattery({ ...DG_NONE, hazmatConfirmed }, {});
      assert.equal(r.res.statusCode, 400, JSON.stringify(hazmatConfirmed));
      assert.equal(r.res.body.message, 'dangerousGoods.hazmatConfirmedは true / false で指定してください');
      assert.equal(r.putBody, null);
    }
  });
});

test('fees-estimate: 連携済みなら無料でもseller-id無しでも利用者自身のトークンで取得する', async () => {
  await withEnv(ENV, async () => {
    const routes = freshRoutes();
    const originalFetch = global.fetch;
    const lwaBodies = [];
    const inner = mockFetch({ feesEstimate: (u, init, ok) => feesEstimateOk(ok, []) });
    global.fetch = (url, init) => {
      if (String(url).includes('/auth/o2/token')) lwaBodies.push(String(init.body));
      return inner(url, init);
    };
    try {
      const res = createMockRes();
      await routes.match('GET', '/api/fees-estimate').handler(
        {
          query: { asin: 'B000TEST', price: '1500' },
          headers: { 'x-spapi-refresh-token': 'rt-free-user' },
        },
        res
      );
      assert.equal(res.statusCode, 200);
      assert.equal(lwaBodies.length, 1);
      assert.match(lwaBodies[0], /rt-free-user/);
    } finally {
      global.fetch = originalFetch;
    }
  });
});

test('fees-estimate: 未連携は無料でもProでも403 spapi_link_required(サーバーのトークンへ逃げない)', async () => {
  await withEnv({ ...ENV, LWA_REFRESH_TOKEN: 'operator-token' }, async () => {
    const routes = freshRoutes();
    const route = routes.match('GET', '/api/fees-estimate');
    for (const headers of [{}, proHeaders()]) {
      const res = createMockRes();
      await route.handler({ query: { asin: 'B000TEST', price: '1500' }, headers }, res);
      assert.equal(res.statusCode, 403);
      assert.equal(res.body.error, 'spapi_link_required');
    }
  });
});

test('fees-estimate: asin/price不正は400(ゲートより先に検証する)', async () => {
  const routes = freshRoutes();
  const route = routes.match('GET', '/api/fees-estimate');

  for (const query of [
    {},
    { asin: 'B000TEST' },
    { asin: 'B000TEST', price: '0' },
    { asin: 'B000TEST', price: '-100' },
    { asin: 'B000TEST', price: '1500.5' },
    { asin: 'B000TEST', price: 'abc' },
    { asin: 'B000TEST', price: '1500', fba: '2' },
  ]) {
    const res = createMockRes();
    // ヘッダー無し(未認証)でも、入力不正は403より先に400で返ることを確認する。
    await route.handler({ query, headers: {} }, res);
    assert.equal(res.statusCode, 400, JSON.stringify(query));
  }
});

test('fees-estimate: fba=0(既定)はIsAmazonFulfilled:false、fba=1はtrueでリクエストする', async () => {
  await withEnv(ENV, async () => {
    const routes = freshRoutes();
    const originalFetch = global.fetch;
    let lastBody = null;
    global.fetch = mockFetch({
      feesEstimate: (u, init, ok) => {
        lastBody = JSON.parse(init.body);
        return feesEstimateOk(ok, []);
      },
    });
    try {
      const route = routes.match('GET', '/api/fees-estimate');

      const res1 = createMockRes();
      await route.handler({ query: { asin: 'B000TEST', price: '1500' }, headers: PRO_HEADERS }, res1);
      assert.equal(res1.statusCode, 200);
      assert.equal(lastBody[0].FeesEstimateRequest.IsAmazonFulfilled, false);

      const res2 = createMockRes();
      await route.handler({ query: { asin: 'B000TEST', price: '1500', fba: '1' }, headers: PRO_HEADERS }, res2);
      assert.equal(res2.statusCode, 200);
      assert.equal(lastBody[0].FeesEstimateRequest.IsAmazonFulfilled, true);
    } finally {
      global.fetch = originalFetch;
    }
  });
});

test('fees-estimate: FeeDetailListのFeeTypeをreferral/closing/fba/otherにマッピングし、金額を落とさない', async () => {
  await withEnv(ENV, async () => {
    const routes = freshRoutes();
    const originalFetch = global.fetch;
    global.fetch = mockFetch({
      feesEstimate: (u, init, ok) =>
        feesEstimateOk(ok, [
          { FeeType: 'ReferralFee', FeeAmount: { CurrencyCode: 'JPY', Amount: 270 } },
          { FeeType: 'VariableClosingFee', FeeAmount: { CurrencyCode: 'JPY', Amount: 80 } },
          { FeeType: 'FBAPerUnitFulfillmentFee', FeeAmount: { CurrencyCode: 'JPY', Amount: 268 } },
          { FeeType: 'SomeUnknownFee', FeeAmount: { CurrencyCode: 'JPY', Amount: 50 } },
        ]),
    });
    try {
      const res = createMockRes();
      const route = routes.match('GET', '/api/fees-estimate');
      await route.handler({ query: { asin: 'B000TEST', price: '1500', fba: '1' }, headers: PRO_HEADERS }, res);
      assert.equal(res.statusCode, 200);
      const byType = Object.fromEntries(res.body.breakdown.map((r) => [r.type, r]));
      assert.equal(byType.referral.label, '販売手数料');
      assert.equal(byType.referral.amount, 270);
      assert.equal(byType.closing.label, 'カテゴリ成約料');
      assert.equal(byType.closing.amount, 80);
      assert.equal(byType.fba.label, 'FBA手数料');
      assert.equal(byType.fba.amount, 268);
      assert.equal(byType.other.label, 'SomeUnknownFee');
      assert.equal(byType.other.amount, 50);
      // TaxAmount欠落時はFBAを除く小計(270+80+50=400)の10%。FBA手数料は税込みで返るため足さない
      assert.equal(byType.tax.label, '消費税');
      assert.equal(byType.tax.amount, 40);
      // totalはbreakdown各行の合計と一致する
      const sum = res.body.breakdown.reduce((s, r) => s + r.amount, 0);
      assert.equal(res.body.total, sum);
      assert.equal(res.body.total, 270 + 80 + 268 + 50 + 40);
    } finally {
      global.fetch = originalFetch;
    }
  });
});

test('fees-estimate: 基本成約料は0円なら出さず、100円なら出す(実応答の形。FBAに消費税を足さない)', async () => {
  await withEnv(ENV, async () => {
    const routes = freshRoutes();
    const originalFetch = global.fetch;
    const yen = (Amount) => ({ CurrencyCode: 'JPY', Amount });
    try {
      for (const [perItem, tax] of [[0, 69], [100, 79]]) {
        global.fetch = mockFetch({
          feesEstimate: (u, init, ok) =>
            feesEstimateOk(ok, [
              { FeeType: 'ReferralFee', FeeAmount: yen(545) },
              { FeeType: 'PerItemFee', FeeAmount: yen(perItem) },
              { FeeType: 'VariableClosingFee', FeeAmount: yen(140) },
              { FeeType: 'FBAFees', FeeAmount: yen(318) },
            ]),
        });
        const res = createMockRes();
        const route = routes.match('GET', '/api/fees-estimate');
        await route.handler({ query: { asin: 'B000TEST', price: '3540', fba: '1' }, headers: PRO_HEADERS }, res);
        const byType = Object.fromEntries(res.body.breakdown.map((r) => [r.type, r]));
        assert.deepEqual(byType.perItem, perItem ? { type: 'perItem', label: '基本成約料', amount: 100 } : undefined);
        assert.equal(byType.tax.amount, tax);
        assert.equal(res.body.total, 545 + perItem + 140 + 318 + tax);
      }
    } finally {
      global.fetch = originalFetch;
    }
  });
});

test('fees-estimate: TaxAmountがある場合はその合計を消費税として使う(小計10%概算にしない)', async () => {
  await withEnv(ENV, async () => {
    const routes = freshRoutes();
    const originalFetch = global.fetch;
    global.fetch = mockFetch({
      feesEstimate: (u, init, ok) =>
        feesEstimateOk(ok, [
          {
            FeeType: 'ReferralFee',
            FeeAmount: { CurrencyCode: 'JPY', Amount: 270 },
            TaxAmount: { CurrencyCode: 'JPY', Amount: 50 },
          },
          {
            FeeType: 'VariableClosingFee',
            FeeAmount: { CurrencyCode: 'JPY', Amount: 80 },
            TaxAmount: { CurrencyCode: 'JPY', Amount: 20 },
          },
        ]),
    });
    try {
      const res = createMockRes();
      const route = routes.match('GET', '/api/fees-estimate');
      await route.handler({ query: { asin: 'B000TEST', price: '1500' }, headers: PRO_HEADERS }, res);
      assert.equal(res.statusCode, 200);
      const byType = Object.fromEntries(res.body.breakdown.map((r) => [r.type, r]));
      // TaxAmount実合計(50+20=70)を使う。10%概算フォールバック((270+80)*0.1=35)とは異なる値になることで
      // 実合計経路が使われていることを確認する。
      assert.equal(byType.tax.amount, 70);
      const sum = res.body.breakdown.reduce((s, r) => s + r.amount, 0);
      assert.equal(res.body.total, sum);
    } finally {
      global.fetch = originalFetch;
    }
  });
});

test('fees-estimate: SP-APIがStatus:ClientError(FeesEstimate無し)を返したら502 fees_estimate_unavailable(0円で返さない)', async () => {
  await withEnv(ENV, async () => {
    const routes = freshRoutes();
    const originalFetch = global.fetch;
    global.fetch = mockFetch({
      // FBA用の梱包サイズ・重量が未登録のASINなどで実際に返る形。
      // HTTP自体は200 OKだが、この項目だけFeesEstimateが無くErrorが入る。
      feesEstimate: (u, init, ok) =>
        ok([
          {
            Status: 'ClientError',
            Error: {
              Type: 'Client',
              Code: 'InvalidInput',
              Message: 'FBA fulfillment fee could not be calculated because the required package dimensions and/or weight are missing.',
            },
          },
        ]),
    });
    try {
      const res = createMockRes();
      const route = routes.match('GET', '/api/fees-estimate');
      await route.handler({ query: { asin: 'B000TEST', price: '1500', fba: '1' }, headers: PRO_HEADERS }, res);
      assert.equal(res.statusCode, 502);
      assert.equal(res.body.error, 'fees_estimate_unavailable');
      // Amazon側のエラーメッセージを埋め込んで案内する。
      assert.match(res.body.message, /package dimensions/);
      // 0円のtotal/breakdownを組み立てて返してはいけない。
      assert.equal(res.body.total, undefined);
      assert.equal(res.body.breakdown, undefined);
    } finally {
      global.fetch = originalFetch;
    }
  });
});

test('fees-estimate: SP-APIがStatus無し(異常応答)でFeesEstimateも無ければ502 fees_estimate_unavailable', async () => {
  await withEnv(ENV, async () => {
    const routes = freshRoutes();
    const originalFetch = global.fetch;
    global.fetch = mockFetch({
      feesEstimate: (u, init, ok) => ok([{}]),
    });
    try {
      const res = createMockRes();
      const route = routes.match('GET', '/api/fees-estimate');
      await route.handler({ query: { asin: 'B000TEST', price: '1500' }, headers: PRO_HEADERS }, res);
      assert.equal(res.statusCode, 502);
      assert.equal(res.body.error, 'fees_estimate_unavailable');
    } finally {
      global.fetch = originalFetch;
    }
  });
});

test('fees-estimate: SP-API呼び出し失敗は502 fees_estimate_failed', async () => {
  await withEnv(ENV, async () => {
    const routes = freshRoutes();
    const originalFetch = global.fetch;
    global.fetch = mockFetch({
      // 4xxはリトライ対象外(client.jsは429/5xx・fetch自体の例外のみリトライする)なので即座に失敗させられる。
      feesEstimate: () => ({
        ok: false,
        status: 400,
        text: async () => 'bad request',
        headers: { get: () => null },
      }),
    });
    try {
      const res = createMockRes();
      const route = routes.match('GET', '/api/fees-estimate');
      await route.handler({ query: { asin: 'B000TEST', price: '1500' }, headers: PRO_HEADERS }, res);
      assert.equal(res.statusCode, 502);
      assert.equal(res.body.error, 'fees_estimate_failed');
    } finally {
      global.fetch = originalFetch;
    }
  });
});

test('fees-estimate: shippingを渡すとPriceToEstimateFees.Shipping.Amountに反映される', async () => {
  await withEnv(ENV, async () => {
    const routes = freshRoutes();
    const originalFetch = global.fetch;
    let lastBody = null;
    global.fetch = mockFetch({
      feesEstimate: (u, init, ok) => {
        lastBody = JSON.parse(init.body);
        return feesEstimateOk(ok, []);
      },
    });
    try {
      const route = routes.match('GET', '/api/fees-estimate');
      const res = createMockRes();
      await route.handler({ query: { asin: 'B000TEST', price: '1500', shipping: '350' }, headers: PRO_HEADERS }, res);
      assert.equal(res.statusCode, 200);
      assert.equal(lastBody[0].FeesEstimateRequest.PriceToEstimateFees.Shipping.Amount, 350);
      assert.equal(lastBody[0].FeesEstimateRequest.PriceToEstimateFees.Shipping.CurrencyCode, 'JPY');
    } finally {
      global.fetch = originalFetch;
    }
  });
});

test('fees-estimate: shipping省略時は0としてPriceToEstimateFees.Shipping.Amountに反映される', async () => {
  await withEnv(ENV, async () => {
    const routes = freshRoutes();
    const originalFetch = global.fetch;
    let lastBody = null;
    global.fetch = mockFetch({
      feesEstimate: (u, init, ok) => {
        lastBody = JSON.parse(init.body);
        return feesEstimateOk(ok, []);
      },
    });
    try {
      const route = routes.match('GET', '/api/fees-estimate');
      const res = createMockRes();
      await route.handler({ query: { asin: 'B000TEST', price: '1500' }, headers: PRO_HEADERS }, res);
      assert.equal(res.statusCode, 200);
      assert.equal(lastBody[0].FeesEstimateRequest.PriceToEstimateFees.Shipping.Amount, 0);
    } finally {
      global.fetch = originalFetch;
    }
  });
});

test('fees-estimate: shipping不正値(負数・小数・非数値)は400', async () => {
  const routes = freshRoutes();
  const route = routes.match('GET', '/api/fees-estimate');

  for (const shipping of ['-1', '10.5', 'abc']) {
    const res = createMockRes();
    // ヘッダー無し(未認証)でも、入力不正は403より先に400で返ることを確認する。
    await route.handler({ query: { asin: 'B000TEST', price: '1500', shipping }, headers: {} }, res);
    assert.equal(res.statusCode, 400, shipping);
  }
});
});
