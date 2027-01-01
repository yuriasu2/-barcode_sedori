'use strict';
const { proHeaders } = require('./billing-fixture');

const test = require('node:test');
const assert = require('node:assert/strict');

async function withEnv(vars, fn) {
  const saved = {};
  for (const key of Object.keys(vars)) {
    saved[key] = process.env[key];
    if (vars[key] === undefined) {
      delete process.env[key];
    } else {
      process.env[key] = vars[key];
    }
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
  delete require.cache[require.resolve('../src/keepa/client')];
  return require('../src/routes');
}

function createMockRes() {
  const res = {
    statusCode: 200,
    headers: {},
    body: undefined,
    binaryBody: undefined,
    status(code) {
      this.statusCode = code;
      return this;
    },
    json(body) {
      this.body = body;
      this.ended = true;
      return this;
    },
    binary(buf, contentType) {
      this.binaryBody = buf;
      this.headers['Content-Type'] = contentType;
      this.ended = true;
      return this;
    },
  };
  return res;
}

// フリーミアム: Keepa経路のオファー(第2段階)とグラフはPro限定のため、
// それらのデータ挙動を検証するテストはPro申告ヘッダーを付けて叩く。
const PRO = { ...proHeaders() };

// ---------------------------------------------------------------------------
// keepa/client.js 単体テスト
// ---------------------------------------------------------------------------

test('keepa client: mapProductToSearchResult は stats.current の -1 を null に変換し、imagesCSVから画像URLを組み立てる', () => {
  const keepa = require('../src/keepa/client');

  const product = {
    asin: 'B000TEST01',
    title: 'テスト商品',
    imagesCSV: '81abcXYZ.jpg,81defXYZ.jpg',
    stats: {
      // index: 0=AMAZON,1=NEW,2=USED,3=SALES
      current: [2500, 1500, 1200, -1, 3000],
    },
  };

  const mapped = keepa.mapProductToSearchResult(product);

  assert.equal(mapped.asin, 'B000TEST01');
  assert.equal(mapped.title, 'テスト商品');
  assert.equal(mapped.imageUrl, 'https://images-na.ssl-images-amazon.com/images/I/81abcXYZ.jpg');
  assert.equal(mapped.salesRank, null); // index3が-1なのでnull
  assert.equal(mapped.prices.new, 1500);
  assert.equal(mapped.prices.used, 1200);
  assert.equal(mapped.prices.cart, null); // 第1段階ではcartは常にnull
});

test('keepa client: mapProductToSearchResult はbrandを返し、空文字・欠落はnullにする', () => {
  const keepa = require('../src/keepa/client');
  assert.equal(keepa.mapProductToSearchResult({ asin: 'B000TEST08', brand: ' ソニー ' }).brand, 'ソニー');
  assert.equal(keepa.mapProductToSearchResult({ asin: 'B000TEST08', brand: '' }).brand, null);
  assert.equal(keepa.mapProductToSearchResult({ asin: 'B000TEST08' }).brand, null);
});

test('keepa client: mapProductToSearchResult はproductがnullならnullを返す', () => {
  const keepa = require('../src/keepa/client');
  assert.equal(keepa.mapProductToSearchResult(null), null);
});

test('keepa client: mapProductToSearchResult はlistPrice(税抜)を税込×1.10換算し、sellerCountsを正規化する(値あり)', () => {
  const keepa = require('../src/keepa/client');
  const current = new Array(19).fill(-1);
  current[4] = 2200; // LISTPRICE(税抜の生値)
  current[11] = 3; // COUNT_NEW
  current[12] = 12; // COUNT_USED
  const product = { asin: 'B000TEST03', stats: { current } };

  const mapped = keepa.mapProductToSearchResult(product);
  assert.equal(mapped.listPrice, 2420); // 2200 * 1.10 = 2420
  assert.deepEqual(mapped.sellerCounts, { new: 3, used: 12 });
});

test('keepa client: mapProductToSearchResult のlistPrice税込換算は実測値(9784065291702)で1364→1500になる', () => {
  const keepa = require('../src/keepa/client');
  const current = new Array(19).fill(-1);
  current[4] = 1364; // LISTPRICE(税抜。SP-APIのattributes.list_priceと完全一致した実測値)
  const product = { asin: 'B000TEST07', stats: { current } };

  const mapped = keepa.mapProductToSearchResult(product);
  assert.equal(mapped.listPrice, 1500); // 1364 * 1.10 = 1500.4 -> 丸めで1500
});

test('keepa client: mapProductToSearchResult はlistPrice/sellerCountsが-1(データなし)ならnullにする', () => {
  const keepa = require('../src/keepa/client');
  const current = new Array(19).fill(-1);
  const product = { asin: 'B000TEST04', stats: { current } };

  const mapped = keepa.mapProductToSearchResult(product);
  assert.equal(mapped.listPrice, null);
  assert.deepEqual(mapped.sellerCounts, { new: null, used: null });
});

test('keepa client: mapProductToSearchResult はsellerCountsが0件(有効値)ならnullにしない', () => {
  const keepa = require('../src/keepa/client');
  const current = new Array(19).fill(-1);
  current[11] = 0; // COUNT_NEW: 出品者0人(有効値)
  current[12] = 0; // COUNT_USED
  const product = { asin: 'B000TEST05', stats: { current } };

  const mapped = keepa.mapProductToSearchResult(product);
  assert.deepEqual(mapped.sellerCounts, { new: 0, used: 0 });
});

test('keepa client: mapProductToSearchResult はstats.current配列が欠落(空)していてもlistPrice/sellerCountsをnullで返す', () => {
  const keepa = require('../src/keepa/client');
  const product = { asin: 'B000TEST06', stats: {} };

  const mapped = keepa.mapProductToSearchResult(product);
  assert.equal(mapped.listPrice, null);
  assert.deepEqual(mapped.sellerCounts, { new: null, used: null });
});

test('keepa client: mapKeepaReleaseDate はYYYYMMDD(8桁)をISO日付文字列に変換する', () => {
  const keepa = require('../src/keepa/client');
  assert.equal(keepa.mapKeepaReleaseDate(20150409), '2015-04-09');
});

test('keepa client: mapKeepaReleaseDate はYYYY(4桁)/YYYYMM(6桁)は日が確定しないためnullを返す', () => {
  const keepa = require('../src/keepa/client');
  assert.equal(keepa.mapKeepaReleaseDate(1978), null);
  assert.equal(keepa.mapKeepaReleaseDate(200301), null);
});

test('keepa client: mapKeepaReleaseDate は-1(取得不可)/未指定はnullを返す', () => {
  const keepa = require('../src/keepa/client');
  assert.equal(keepa.mapKeepaReleaseDate(-1), null);
  assert.equal(keepa.mapKeepaReleaseDate(undefined), null);
  assert.equal(keepa.mapKeepaReleaseDate(null), null);
});

test('keepa client: mapProductToSearchResult はproduct.releaseDateをreleaseDate(ISO文字列)にマッピングする', () => {
  const keepa = require('../src/keepa/client');
  const product = { asin: 'B000TEST08', stats: { current: [] }, releaseDate: 20190530 };
  const mapped = keepa.mapProductToSearchResult(product);
  assert.equal(mapped.releaseDate, '2019-05-30');
});

test('keepa client: mapProductToSearchResult はproduct.releaseDate未取得(-1)ならreleaseDateはnull', () => {
  const keepa = require('../src/keepa/client');
  const product = { asin: 'B000TEST09', stats: { current: [] }, releaseDate: -1 };
  const mapped = keepa.mapProductToSearchResult(product);
  assert.equal(mapped.releaseDate, null);
});

test('keepa client: resolveImageUrl は新形式images配列(images[0].l)を優先する', () => {
  const keepa = require('../src/keepa/client');
  const product = {
    images: [{ l: '91XleNxbSdL.jpg', m: 'medium.jpg' }],
    imagesCSV: 'old.jpg',
  };
  assert.equal(
    keepa.resolveImageUrl(product),
    'https://images-na.ssl-images-amazon.com/images/I/91XleNxbSdL.jpg'
  );
});

test('keepa client: resolveImageUrl はimages未設定なら旧imagesCSVへフォールバックする', () => {
  const keepa = require('../src/keepa/client');
  assert.equal(
    keepa.resolveImageUrl({ imagesCSV: 'legacy.jpg' }),
    'https://images-na.ssl-images-amazon.com/images/I/legacy.jpg'
  );
  assert.equal(keepa.resolveImageUrl({}), null);
});

test('keepa client: mapProductToSearchResult は新形式images配列から画像URLを組み立てる', () => {
  const keepa = require('../src/keepa/client');
  const product = {
    asin: 'B000TEST02',
    title: '新形式画像テスト',
    images: [{ l: 'newFormat.jpg' }],
    stats: { current: [-1, 7318, 2898, -1] },
  };
  const mapped = keepa.mapProductToSearchResult(product);
  assert.equal(mapped.imageUrl, 'https://images-na.ssl-images-amazon.com/images/I/newFormat.jpg');
  assert.equal(mapped.prices.new, 7318);
  assert.equal(mapped.prices.used, 2898);
});

// ---------------------------------------------------------------------------
// /api/search: Keepaフォールバック経路
// ---------------------------------------------------------------------------

test('/api/search: SP-API未設定・KEEPA_API_KEYありならKeepa経路にフォールバックしsource:"keepa"を返す', async (t) => {
  await withEnv(
    {
      LWA_CLIENT_ID: undefined,
      LWA_CLIENT_SECRET: undefined,
      LWA_REFRESH_TOKEN: undefined,
      KEEPA_API_KEY: 'test-keepa-key',
    },
    async () => {
      const routes = freshRoutes();
      const keepa = require('../src/keepa/client');

      keepa.getProduct = async ({ code }) => {
        assert.equal(code, '9784471103644');
        return {
          product: {
            asin: 'B00KEEPATEST',
            title: 'Keepa経由の本',
            imagesCSV: 'sample.jpg',
            stats: { current: [2000, 1000, 800, 5000, 2200] },
            releaseDate: 20150409,
          },
        };
      };

      const req = { query: { code: '9784471103644' }, headers: { 'x-device-id': 'device-keepa-fallback' } };
      const res = createMockRes();
      const route = routes.match('GET', '/api/search');
      await route.handler(req, res);

      assert.equal(res.body.source, 'keepa');
      assert.equal(res.body.asin, 'B00KEEPATEST');
      assert.equal(res.body.prices.new, 1000);
      assert.equal(res.body.prices.used, 800);
      assert.equal(res.body.prices.cart, null);
      assert.equal(res.body.profitInputs.listPrice, 2420); // current[4]=2200(税抜) * 1.10 = 2420
      assert.equal(res.body.releaseDate, '2015-04-09'); // product.releaseDate(20150409)をISO文字列化
      // Keepa経路は型番を取得できないため常にnull(iOS側はタイトル検索へ自動フォールバックする)。
      assert.equal(res.body.modelNumber, null);
      assert.ok(typeof res.body.profitInputs.breakEven.new === 'number');
      assert.ok(typeof res.body.profitInputs.breakEven.used === 'number');
      assert.deepEqual(res.body.profitInputs.feeTable.map((r) => [r.landed, r.estimated]), [[800, true], [1000, true]]);

      t.after(() => {
        routes.searchCache.clear();
      });
    }
  );
});

test('/api/search: keepa経路のprofitInputsはunresolved等の早期returnでもnullとしてキーが存在する', async (t) => {
  await withEnv(
    {
      LWA_CLIENT_ID: undefined,
      LWA_CLIENT_SECRET: undefined,
      LWA_REFRESH_TOKEN: undefined,
      KEEPA_API_KEY: 'test-keepa-key',
    },
    async () => {
      const routes = freshRoutes();
      // convertCodeがunresolvedになる不正なコードを渡す。
      const req = { query: { code: 'not-a-valid-code' }, headers: { 'x-device-id': 'device-keepa-unresolved' } };
      const res = createMockRes();
      const route = routes.match('GET', '/api/search');
      await route.handler(req, res);

      assert.ok('profitInputs' in res.body);
      assert.equal(res.body.profitInputs, null);
      assert.ok('releaseDate' in res.body);
      assert.equal(res.body.releaseDate, null);

      t.after(() => {
        routes.searchCache.clear();
      });
    }
  );
});

test('/api/search: keepa経路でproduct未取得(catalog_not_found)でもprofitInputsキーはnullで存在する', async (t) => {
  await withEnv(
    {
      LWA_CLIENT_ID: undefined,
      LWA_CLIENT_SECRET: undefined,
      LWA_REFRESH_TOKEN: undefined,
      KEEPA_API_KEY: 'test-keepa-key',
    },
    async () => {
      const routes = freshRoutes();
      const keepa = require('../src/keepa/client');
      keepa.getProduct = async () => ({ product: null });

      const req = { query: { code: '9784471103644' }, headers: { 'x-device-id': 'device-keepa-catalog-not-found' } };
      const res = createMockRes();
      const route = routes.match('GET', '/api/search');
      await route.handler(req, res);

      assert.equal(res.body.reason, 'catalog_not_found');
      assert.ok('profitInputs' in res.body);
      assert.equal(res.body.profitInputs, null);

      t.after(() => {
        routes.searchCache.clear();
      });
    }
  );
});

// ---------------------------------------------------------------------------
// /api/search: spapi経路のprofitInputs
// ---------------------------------------------------------------------------

test('/api/search: spapi経路はprofitInputs.sellerCounts/breakEvenを組み立て、attributes.list_price欠落時はlistPriceがnullを返す', async (t) => {
  await withEnv(
    {
      LWA_CLIENT_ID: 'client-id',
      LWA_CLIENT_SECRET: 'client-secret',
      LWA_REFRESH_TOKEN: 'refresh-token',
    },
    async () => {
      const routes = freshRoutes();
      const pricing = require('../src/spapi/pricing');

      const originalSearchCatalogItems = pricing.searchCatalogItems;
      const originalGetItemOffers = pricing.getItemOffers;
      const originalGetFees = pricing.getMyFeesEstimatesBatch;

      pricing.searchCatalogItems = async () => ({
        items: [
          {
            asin: 'B00SPAPITEST2',
            summaries: [{ itemName: 'SP-APIの本' }],
            images: [],
            salesRanks: [],
          },
        ],
      });

      pricing.getItemOffers = async (asin, condition) => {
        if (condition === 'New') {
          return {
            payload: {
              Summary: {
                NumberOfOffers: [{ condition: 'new', OfferCount: 4 }],
                LowestPrices: [{ condition: 'new', LandedPrice: { Amount: 1500 } }],
                BuyBoxPrices: [],
              },
              Offers: [
                { ListingPrice: { Amount: 1500 }, Shipping: { Amount: 0 }, IsBuyBoxWinner: true, SubCondition: 'New' },
              ],
            },
          };
        }
        return {
          payload: {
            Summary: {
              NumberOfOffers: [{ condition: 'used', OfferCount: 9 }],
              LowestPrices: [{ condition: 'used', LandedPrice: { Amount: 1200 } }],
              BuyBoxPrices: [],
            },
            Offers: [
              { ListingPrice: { Amount: 1000 }, Shipping: { Amount: 200 }, IsBuyBoxWinner: false, SubCondition: 'VeryGood' },
            ],
          },
        };
      };
      pricing.getMyFeesEstimatesBatch = async () => null; // フォールバック手数料を使わせる

      t.after(() => {
        pricing.searchCatalogItems = originalSearchCatalogItems;
        pricing.getItemOffers = originalGetItemOffers;
        pricing.getMyFeesEstimatesBatch = originalGetFees;
        routes.searchCache.clear();
      });

      const req = { query: { code: '9784471103644' }, headers: {} };
      const res = createMockRes();
      const route = routes.match('GET', '/api/search');
      await route.handler(req, res);

      assert.equal(res.body.source, 'spapi');
      assert.equal(res.body.profitInputs.listPrice, null);
      assert.deepEqual(res.body.profitInputs.sellerCounts, { new: 4, used: 9 });
      // オファーDTO(offers.new/used)にはbreakEvenを持たせず、profitInputs.breakEvenのみで算出する
      // (手数料APIがnullを返したため書籍の概算15.4%+140円+消費税を使用: 1500-408=1092, 1200-358=842)。
      assert.equal(res.body.offers.new[0].breakEven, undefined);
      assert.equal(res.body.offers.used[0].breakEven, undefined);
      assert.equal(res.body.profitInputs.breakEven.new, 1092);
      assert.equal(res.body.profitInputs.breakEven.used, 842);
    }
  );
});

test('/api/search: spapi経路のprofitInputs.breakEvenはオファー全価格を1回で見積もった最安値の行(消費税込み)から算出する', async (t) => {
  await withEnv(
    {
      LWA_CLIENT_ID: 'client-id',
      LWA_CLIENT_SECRET: 'client-secret',
      LWA_REFRESH_TOKEN: 'refresh-token',
    },
    async () => {
      const routes = freshRoutes();
      const pricing = require('../src/spapi/pricing');

      const originalSearchCatalogItems = pricing.searchCatalogItems;
      const originalGetItemOffers = pricing.getItemOffers;
      const originalGetFees = pricing.getMyFeesEstimatesBatch;

      pricing.searchCatalogItems = async () => ({
        items: [{ asin: 'B00SPAPITEST3', summaries: [{ itemName: 'SP-APIの本' }], images: [], salesRanks: [] }],
      });

      pricing.getItemOffers = async (asin, condition) => {
        if (condition === 'New') {
          return {
            payload: {
              Summary: { TotalOfferCount: 2, LowestPrices: [{ condition: 'new', LandedPrice: { Amount: 1500 } }], BuyBoxPrices: [] },
              Offers: [
                { ListingPrice: { Amount: 1500 }, Shipping: { Amount: 0 }, IsBuyBoxWinner: true, SubCondition: 'New' },
                { ListingPrice: { Amount: 1800 }, Shipping: { Amount: 0 }, IsBuyBoxWinner: false, SubCondition: 'New' },
              ],
            },
          };
        }
        return {
          payload: {
            Summary: { TotalOfferCount: 1, LowestPrices: [{ condition: 'used', LandedPrice: { Amount: 1000 } }], BuyBoxPrices: [] },
            Offers: [{ ListingPrice: { Amount: 900 }, Shipping: { Amount: 100 }, IsBuyBoxWinner: false, SubCondition: 'VeryGood' }],
          },
        };
      };

      let receivedItems = null;
      pricing.getMyFeesEstimatesBatch = async (items) => {
        receivedItems = items;
        // 実応答はトップレベルが素の配列(各要素がFeesEstimateResult)
        return items.map((item) => ({
          FeesEstimateResult: {
            Status: 'Success',
            FeesEstimate: {
              FeeDetailList: [{ FeeType: 'ReferralFee', FeeAmount: { Amount: item.price === 1500 ? 300 : 200 } }],
            },
          },
        }));
      };

      t.after(() => {
        pricing.searchCatalogItems = originalSearchCatalogItems;
        pricing.getItemOffers = originalGetItemOffers;
        pricing.getMyFeesEstimatesBatch = originalGetFees;
        routes.searchCache.clear();
      });

      const req = { query: { code: '9784471103644' }, headers: {} };
      const res = createMockRes();
      const route = routes.match('GET', '/api/search');
      await route.handler(req, res);

      assert.equal(res.body.source, 'spapi');
      assert.deepEqual(receivedItems.map((i) => i.price), [1000, 1500, 1800]); // used最安は900+100
      assert.equal(res.body.profitInputs.breakEven.new, 1170); // 1500-330
      assert.equal(res.body.profitInputs.breakEven.used, 780); // 1000-220
      assert.deepEqual(res.body.profitInputs.feeTable, [
        { landed: 1000, fbm: 220, fba: null, estimated: false },
        { landed: 1500, fbm: 330, fba: null, estimated: false },
        { landed: 1800, fbm: 220, fba: null, estimated: false },
      ]);
    }
  );
});

test('/api/search: spapi経路でnew/usedともオファー0件ならprofitInputs.breakEvenはnullで、手数料APIを呼ばない', async (t) => {
  await withEnv(
    {
      LWA_CLIENT_ID: 'client-id',
      LWA_CLIENT_SECRET: 'client-secret',
      LWA_REFRESH_TOKEN: 'refresh-token',
    },
    async () => {
      const routes = freshRoutes();
      const pricing = require('../src/spapi/pricing');

      const originalSearchCatalogItems = pricing.searchCatalogItems;
      const originalGetItemOffers = pricing.getItemOffers;
      const originalGetFees = pricing.getMyFeesEstimatesBatch;

      pricing.searchCatalogItems = async () => ({
        items: [{ asin: 'B00SPAPITEST4', summaries: [{ itemName: 'SP-APIの本' }], images: [], salesRanks: [] }],
      });
      pricing.getItemOffers = async () => ({
        payload: { Summary: { TotalOfferCount: 0, LowestPrices: [], BuyBoxPrices: [] }, Offers: [] },
      });
      let feesCalled = false;
      pricing.getMyFeesEstimatesBatch = async () => {
        feesCalled = true;
        return [];
      };

      t.after(() => {
        pricing.searchCatalogItems = originalSearchCatalogItems;
        pricing.getItemOffers = originalGetItemOffers;
        pricing.getMyFeesEstimatesBatch = originalGetFees;
        routes.searchCache.clear();
      });

      const req = { query: { code: '9784471103644' }, headers: {} };
      const res = createMockRes();
      const route = routes.match('GET', '/api/search');
      await route.handler(req, res);

      assert.equal(res.body.source, 'spapi');
      assert.equal(res.body.profitInputs.breakEven.new, null);
      assert.equal(res.body.profitInputs.breakEven.used, null);
      assert.equal(feesCalled, false);
      assert.deepEqual(res.body.profitInputs.feeTable, []);
    }
  );
});

test('/api/search: spapi経路でgetMyFeesEstimatesBatchが例外を投げてもprofitInputsは壊れず書籍の概算(15.4%+140円+消費税)で算出する', async (t) => {
  await withEnv(
    {
      LWA_CLIENT_ID: 'client-id',
      LWA_CLIENT_SECRET: 'client-secret',
      LWA_REFRESH_TOKEN: 'refresh-token',
    },
    async () => {
      const routes = freshRoutes();
      const pricing = require('../src/spapi/pricing');

      const originalSearchCatalogItems = pricing.searchCatalogItems;
      const originalGetItemOffers = pricing.getItemOffers;
      const originalGetFees = pricing.getMyFeesEstimatesBatch;

      pricing.searchCatalogItems = async () => ({
        items: [{ asin: 'B00SPAPITEST5', summaries: [{ itemName: 'SP-APIの本' }], images: [], salesRanks: [] }],
      });
      pricing.getItemOffers = async (asin, condition) => {
        if (condition === 'New') {
          return {
            payload: {
              Summary: { TotalOfferCount: 1, LowestPrices: [{ condition: 'new', LandedPrice: { Amount: 1500 } }], BuyBoxPrices: [] },
              Offers: [{ ListingPrice: { Amount: 1500 }, Shipping: { Amount: 0 }, IsBuyBoxWinner: true, SubCondition: 'New' }],
            },
          };
        }
        return { payload: { Summary: { TotalOfferCount: 0, LowestPrices: [], BuyBoxPrices: [] }, Offers: [] } };
      };
      pricing.getMyFeesEstimatesBatch = async () => {
        throw new Error('fees_estimate_boom');
      };

      t.after(() => {
        pricing.searchCatalogItems = originalSearchCatalogItems;
        pricing.getItemOffers = originalGetItemOffers;
        pricing.getMyFeesEstimatesBatch = originalGetFees;
        routes.searchCache.clear();
      });

      const req = { query: { code: '9784471103644' }, headers: {} };
      const res = createMockRes();
      const route = routes.match('GET', '/api/search');
      await route.handler(req, res);

      assert.equal(res.body.source, 'spapi');
      assert.equal(res.body.profitInputs.breakEven.new, 1092); // 1500-(231+140+37)
      assert.equal(res.body.profitInputs.breakEven.used, null);
    }
  );
});

test('/api/search: spapi経路はunresolvedの早期returnでもprofitInputsキーがnullで存在する', async () => {
  await withEnv(
    {
      LWA_CLIENT_ID: 'client-id',
      LWA_CLIENT_SECRET: 'client-secret',
      LWA_REFRESH_TOKEN: 'refresh-token',
    },
    async () => {
      const routes = freshRoutes();
      const req = { query: { code: 'not-a-valid-code' }, headers: {} };
      const res = createMockRes();
      const route = routes.match('GET', '/api/search');
      await route.handler(req, res);

      assert.ok('profitInputs' in res.body);
      assert.equal(res.body.profitInputs, null);
    }
  );
});

test('/api/search: SP-API未設定かつKEEPA_API_KEYも未設定なら503(メッセージ更新済み)', async () => {
  await withEnv(
    {
      LWA_CLIENT_ID: undefined,
      LWA_CLIENT_SECRET: undefined,
      LWA_REFRESH_TOKEN: undefined,
      KEEPA_API_KEY: undefined,
    },
    async () => {
      const routes = freshRoutes();
      const req = { query: { code: '9784471103644' }, headers: {} };
      const res = createMockRes();
      const route = routes.match('GET', '/api/search');
      await route.handler(req, res);

      assert.equal(res.statusCode, 503);
      assert.equal(res.body.error, 'spapi_credentials_missing');
      assert.equal(res.body.message, 'SP-API連携またはサーバーのKeepa設定が必要です');
    }
  );
});

// ---------------------------------------------------------------------------
// GET /api/graph?asin=
// ---------------------------------------------------------------------------

test('/api/graph: KEEPA_API_KEY未設定なら404', async () => {
  await withEnv({ KEEPA_API_KEY: undefined }, async () => {
    const routes = freshRoutes();
    const req = { query: { asin: 'B000TEST' }, headers: PRO };
    const res = createMockRes();
    const route = routes.match('GET', '/api/graph');
    await route.handler(req, res);

    assert.equal(res.statusCode, 404);
    assert.equal(res.body.error, 'keepa_not_configured');
  });
});

test('/api/graph: KEEPA_API_KEY設定時はimage/pngのBufferをres.binaryで返す', async (t) => {
  await withEnv({ KEEPA_API_KEY: 'test-keepa-key' }, async () => {
    const routes = freshRoutes();
    const keepa = require('../src/keepa/client');

    const fakeBuffer = Buffer.from([0x89, 0x50, 0x4e, 0x47]);
    keepa.getGraphImage = async (asin) => {
      assert.equal(asin, 'B000TEST');
      return { buffer: fakeBuffer, contentType: 'image/png' };
    };

    const req = { query: { asin: 'B000TEST' }, headers: PRO };
    const res = createMockRes();
    const route = routes.match('GET', '/api/graph');
    await route.handler(req, res);

    assert.equal(res.headers['Content-Type'], 'image/png');
    assert.ok(Buffer.isBuffer(res.binaryBody));
    assert.deepEqual(res.binaryBody, fakeBuffer);

    t.after(() => {
      routes.graphCache.clear();
    });
  });
});

test('/api/graph: asin未指定は400', async () => {
  await withEnv({ KEEPA_API_KEY: 'test-keepa-key' }, async () => {
    const routes = freshRoutes();
    const req = { query: {}, headers: {} };
    const res = createMockRes();
    const route = routes.match('GET', '/api/graph');
    await route.handler(req, res);
    assert.equal(res.statusCode, 400);
  });
});

test('/api/graph: range未指定はKeepaへ90として渡す', async (t) => {
  await withEnv({ KEEPA_API_KEY: 'test-keepa-key' }, async () => {
    const routes = freshRoutes();
    const keepa = require('../src/keepa/client');

    const fakeBuffer = Buffer.from([0x89, 0x50, 0x4e, 0x47]);
    let receivedRange;
    keepa.getGraphImage = async (asin, range) => {
      receivedRange = range;
      return { buffer: fakeBuffer, contentType: 'image/png' };
    };

    const req = { query: { asin: 'B000TEST' }, headers: PRO };
    const res = createMockRes();
    const route = routes.match('GET', '/api/graph');
    await route.handler(req, res);

    assert.equal(receivedRange, 90);

    t.after(() => {
      routes.graphCache.clear();
    });
  });
});

test('/api/graph: range=365/1095は許可値としてそのままKeepaへ渡す', async (t) => {
  await withEnv({ KEEPA_API_KEY: 'test-keepa-key' }, async () => {
    const routes = freshRoutes();
    const keepa = require('../src/keepa/client');

    const fakeBuffer = Buffer.from([0x89, 0x50, 0x4e, 0x47]);
    const receivedRanges = [];
    keepa.getGraphImage = async (asin, range) => {
      receivedRanges.push(range);
      return { buffer: fakeBuffer, contentType: 'image/png' };
    };

    const route = routes.match('GET', '/api/graph');

    const res365 = createMockRes();
    await route.handler({ query: { asin: 'B000TEST', range: '365' }, headers: PRO }, res365);
    const res1095 = createMockRes();
    await route.handler({ query: { asin: 'B000TEST', range: '1095' }, headers: PRO }, res1095);

    assert.deepEqual(receivedRanges, [365, 1095]);

    t.after(() => {
      routes.graphCache.clear();
    });
  });
});

test('/api/graph: 不正なrange値(例:30,abc,負数)は90として扱う', async (t) => {
  await withEnv({ KEEPA_API_KEY: 'test-keepa-key' }, async () => {
    const routes = freshRoutes();
    const keepa = require('../src/keepa/client');

    const fakeBuffer = Buffer.from([0x89, 0x50, 0x4e, 0x47]);
    const receivedRanges = [];
    keepa.getGraphImage = async (asin, range) => {
      receivedRanges.push(range);
      return { buffer: fakeBuffer, contentType: 'image/png' };
    };

    const route = routes.match('GET', '/api/graph');

    // asinを毎回変えてキャッシュヒットを避け、正規化ロジック自体(不正値→90)を検証する。
    for (const invalid of ['30', 'abc', '-1', '9999']) {
      const res = createMockRes();
      await route.handler({ query: { asin: `B000TEST_${invalid}`, range: invalid }, headers: PRO }, res);
    }

    assert.deepEqual(receivedRanges, [90, 90, 90, 90]);

    t.after(() => {
      routes.graphCache.clear();
    });
  });
});

test('/api/graph: キャッシュキーはrangeごとに分離される(range違いは別々にKeepaを呼ぶ)', async (t) => {
  await withEnv({ KEEPA_API_KEY: 'test-keepa-key' }, async () => {
    const routes = freshRoutes();
    const keepa = require('../src/keepa/client');

    let callCount = 0;
    keepa.getGraphImage = async (asin, range) => {
      callCount += 1;
      return { buffer: Buffer.from([callCount]), contentType: 'image/png' };
    };

    const route = routes.match('GET', '/api/graph');

    const res90a = createMockRes();
    await route.handler({ query: { asin: 'B000TEST', range: '90' }, headers: PRO }, res90a);
    const res90b = createMockRes();
    await route.handler({ query: { asin: 'B000TEST', range: '90' }, headers: PRO }, res90b);
    const res365 = createMockRes();
    await route.handler({ query: { asin: 'B000TEST', range: '365' }, headers: PRO }, res365);

    // 同じrange(90)への2回目はキャッシュヒットしKeepaを呼ばない → callCountは2のまま(90用に1回、365用に1回)
    assert.equal(callCount, 2);
    assert.deepEqual(res90a.binaryBody, res90b.binaryBody);
    assert.notDeepEqual(res90a.binaryBody, res365.binaryBody);

    t.after(() => {
      routes.graphCache.clear();
    });
  });
});

// ---------------------------------------------------------------------------
// keepa client: extractGraphSeries(グラフ生データ)
// ---------------------------------------------------------------------------

test('keepa client: extractGraphSeries はcsvの交互配列([keepa分,value,...])を[[unixSec,value],...]に変換する', () => {
  const keepa = require('../src/keepa/client');
  const csv = [];
  csv[0] = [5000000, 2500, 5000100, 2600]; // AMAZON
  csv[1] = [5000000, 1500, 5000100, 1600]; // NEW
  csv[2] = [5000000, 1200]; // USED
  csv[3] = [5000000, 3000]; // SALES(rank)
  const product = { csv };

  const series = keepa.extractGraphSeries(product);

  assert.equal(series.amazon.length, 2);
  assert.deepEqual(series.amazon[0], [(5000000 + 21564000) * 60, 2500]);
  assert.deepEqual(series.amazon[1], [(5000100 + 21564000) * 60, 2600]);
  assert.deepEqual(series.new[0], [(5000000 + 21564000) * 60, 1500]);
  assert.deepEqual(series.used[0], [(5000000 + 21564000) * 60, 1200]);
  assert.deepEqual(series.rank[0], [(5000000 + 21564000) * 60, 3000]);
});

test('keepa client: extractGraphSeries は-1(データなし)の値もそのまま保持する', () => {
  const keepa = require('../src/keepa/client');
  const csv = [];
  csv[1] = [5000000, 1500, 5000100, -1]; // NEW: 2点目は在庫切れ等でデータなし
  const product = { csv };

  const series = keepa.extractGraphSeries(product);
  assert.deepEqual(series.new, [
    [(5000000 + 21564000) * 60, 1500],
    [(5000100 + 21564000) * 60, -1],
  ]);
});

test('keepa client: extractGraphSeries はcsvが無い/該当系列が無い場合は空配列を返す', () => {
  const keepa = require('../src/keepa/client');
  const empty = { amazon: [], new: [], used: [], rank: [], newCount: [], usedCount: [], collectibleCount: [] };
  assert.deepEqual(keepa.extractGraphSeries(null), empty);
  assert.deepEqual(keepa.extractGraphSeries({}), empty);
  assert.deepEqual(keepa.extractGraphSeries({ csv: [] }), empty);
});

test('keepa client: extractGraphSeries は古い区間を250点へ間引き、最初と最後の点は保持する', () => {
  const keepa = require('../src/keepa/client');
  // 1年より前(最古区間)に収まるよう、現在から2〜3年前あたりへ並べる。
  const nowMinute = Math.floor(Date.now() / 60000) - 21564000;
  const startMinute = nowMinute - 3 * 365 * 24 * 60;
  const pointCount = 1001;
  const rawCsv = [];
  for (let i = 0; i < pointCount; i += 1) {
    rawCsv.push(startMinute + i * 10, 1000 + i);
  }
  const csv = [];
  csv[1] = rawCsv; // NEW
  const product = { csv };

  const series = keepa.extractGraphSeries(product);
  assert.equal(series.new.length, 250);
  assert.deepEqual(series.new[0], [(startMinute + 21564000) * 60, 1000]);
  const lastKeepaTime = startMinute + (pointCount - 1) * 10;
  assert.deepEqual(series.new[series.new.length - 1], [(lastKeepaTime + 21564000) * 60, 1000 + pointCount - 1]);
});

test('keepa client: extractGraphSeries は区間の上限以下なら間引かない', () => {
  const keepa = require('../src/keepa/client');
  const nowMinute = Math.floor(Date.now() / 60000) - 21564000;
  const startMinute = nowMinute - 3 * 365 * 24 * 60;
  const rawCsv = [];
  for (let i = 0; i < 200; i += 1) {
    rawCsv.push(startMinute + i * 10, i);
  }
  const csv = [];
  csv[0] = rawCsv;
  const product = { csv };

  const series = keepa.extractGraphSeries(product);
  assert.equal(series.amazon.length, 200);
});

test('keepa client: extractGraphSeries は直近ほど密になるよう区間ごとに配分する', () => {
  const keepa = require('../src/keepa/client');
  // 5年分を1時間おきに並べる(全区間が上限を超える密度)。
  const nowMinute = Math.floor(Date.now() / 60000) - 21564000;
  const totalHours = 5 * 365 * 24;
  const rawCsv = [];
  for (let i = totalHours; i >= 0; i -= 1) {
    rawCsv.push(nowMinute - i * 60, 100 + (i % 50));
  }
  const csv = [];
  csv[3] = rawCsv; // SALES
  const product = { csv };

  const series = keepa.extractGraphSeries(product);
  const now = Math.floor(Date.now() / 1000);
  const within = (days) => series.rank.filter((p) => p[0] >= now - days * 86400).length;

  // 合計は4区間×250の上限内。
  assert.ok(series.rank.length <= 1000, `合計 ${series.rank.length} 点`);
  // 直近1ヶ月・3ヶ月に十分な点が残る(旧実装では数点しか残らなかった)。
  assert.ok(within(30) >= 200, `1ヶ月 ${within(30)} 点`);
  assert.ok(within(90) >= 450, `3ヶ月 ${within(90)} 点`);
  // 時刻昇順であること。
  for (let i = 1; i < series.rank.length; i += 1) {
    assert.ok(series.rank[i][0] > series.rank[i - 1][0], '時刻昇順');
  }
});

// ---------------------------------------------------------------------------
// GET /api/graph-data?asin= — グラフ生データ(画像でなくJSON)
// ---------------------------------------------------------------------------

test('/api/graph-data: 無料(ヘッダーなし)は無料枠ユニットを消費して200で返す(グラフは無料開放)', async (t) => {
  await withEnv({ KEEPA_API_KEY: 'test-keepa-key' }, async () => {
    const routes = freshRoutes();
    const keepa = require('../src/keepa/client');
    keepa.getProduct = async ({ asin }) => ({ product: { asin, csv: [] } });
    routes.deviceQuota._reset();

    const req = { query: { asin: 'B000FREEGRAPH' }, headers: { 'x-device-id': 'DEV-FREE-GRAPH' } };
    const res = createMockRes();
    const route = routes.match('GET', '/api/graph-data');
    await route.handler(req, res);

    assert.equal(res.statusCode, 200);
    assert.equal(res.body.quota.unitsUsed, 1);

    t.after(() => {
      routes.graphDataCache.clear();
      routes.deviceQuota._reset();
    });
  });
});

test('/api/graph-data: 無料枠を使い切っていると429 quota_exceeded', async () => {
  await withEnv({ KEEPA_API_KEY: 'test-keepa-key' }, async () => {
    const routes = freshRoutes();
    routes.deviceQuota._reset();
    for (let i = 0; i < 5; i += 1) {
      await routes.deviceQuota.tryConsume('DEV-EXHAUSTED-GRAPH', 1);
    }

    const req = { query: { asin: 'B000EXHAUSTED' }, headers: { 'x-device-id': 'DEV-EXHAUSTED-GRAPH' } };
    const res = createMockRes();
    const route = routes.match('GET', '/api/graph-data');
    await route.handler(req, res);

    assert.equal(res.statusCode, 429);
    assert.equal(res.body.error, 'quota_exceeded');

    routes.deviceQuota._reset();
  });
});

test('/api/graph-data: tryConsumeが事前チェックとの競合で失敗しても、取得済みの結果はgraphDataCacheへ救済され無駄にならない(M-4)', async (t) => {
  await withEnv({ KEEPA_API_KEY: 'test-keepa-key' }, async () => {
    const routes = freshRoutes();
    const keepa = require('../src/keepa/client');
    routes.deviceQuota._reset();

    keepa.getProduct = async ({ asin }) => {
      const csv = [];
      csv[1] = [5000000, 1500];
      return { product: { asin, csv } };
    };

    // 事前チェック(preCheckQuota)は通す(このデバイスはまだ未消費)一方、実際のtryConsumeだけ
    // 強制的に失敗させることで、「preCheckQuota通過後・tryConsume直前に他リクエストが枠を
    // 使い切った」レースを再現する。
    const originalTryConsume = routes.deviceQuota.tryConsume;
    routes.deviceQuota.tryConsume = async () => ({ allowed: false, quota: { unitsRemaining: 0 } });
    t.after(() => {
      routes.deviceQuota.tryConsume = originalTryConsume;
      routes.deviceQuota._reset();
      routes.graphDataCache.clear();
    });

    const req = { query: { asin: 'B000RACEGRAPH' }, headers: { 'x-device-id': 'DEV-RACE-GRAPH' } };
    const res = createMockRes();
    const route = routes.match('GET', '/api/graph-data');
    await route.handler(req, res);

    // 呼び出し元自身は429 quota_exceededを受け取り、商品データは渡らない
    // (キャッシュへ救済されていても、この呼び出し自身にはデータを返さない)。
    assert.equal(res.statusCode, 429);
    assert.equal(res.body.error, 'quota_exceeded');
    assert.equal(res.body.series, undefined, '枠切れで拒否されたレスポンスに商品データが含まれてはいけない');

    // 取得済みの結果は既にgraphDataCacheへ書き込まれているはず(取得済みのKeepaトークンを
    // 無駄にしない。修正前はtryConsume失敗時にキャッシュへ一切書き込まれず、取得結果が
    // 丸ごと捨てられていた)。
    // graphDataCacheはSharedCache(L1同期 + L2 Cache API)になったためgetは非同期。
    const cached = await routes.graphDataCache.get('graphdata:B000RACEGRAPH');
    assert.ok(cached, 'tryConsume失敗時もgraphDataCacheへ結果が救済されているべき');
    assert.ok(cached.series, 'キャッシュされた内容にseriesが含まれているべき');
  });
});

test('/api/graph-data: asin未指定は400', async () => {
  await withEnv({ KEEPA_API_KEY: 'test-keepa-key' }, async () => {
    const routes = freshRoutes();
    const req = { query: {}, headers: PRO };
    const res = createMockRes();
    const route = routes.match('GET', '/api/graph-data');
    await route.handler(req, res);

    assert.equal(res.statusCode, 400);
  });
});

test('/api/graph-data: KEEPA_API_KEY未設定なら404 keepa_not_configured', async () => {
  await withEnv({ KEEPA_API_KEY: undefined }, async () => {
    const routes = freshRoutes();
    const req = { query: { asin: 'B000TEST' }, headers: PRO };
    const res = createMockRes();
    const route = routes.match('GET', '/api/graph-data');
    await route.handler(req, res);

    assert.equal(res.statusCode, 404);
    assert.equal(res.body.error, 'keepa_not_configured');
  });
});

test('/api/graph-data: 正常応答は{series:{amazon,new,used,rank}}の形で返す', async (t) => {
  await withEnv({ KEEPA_API_KEY: 'test-keepa-key' }, async () => {
    const routes = freshRoutes();
    const keepa = require('../src/keepa/client');

    keepa.getProduct = async ({ asin, history }) => {
      assert.equal(asin, 'B000GRAPHDATA');
      assert.equal(history, 1);
      const csv = [];
      csv[1] = [5000000, 1500]; // NEW
      return { product: { asin, csv } };
    };

    const req = { query: { asin: 'B000GRAPHDATA' }, headers: PRO };
    const res = createMockRes();
    const route = routes.match('GET', '/api/graph-data');
    await route.handler(req, res);

    assert.equal(res.statusCode, 200);
    assert.deepEqual(Object.keys(res.body), ['series']);
    assert.deepEqual(
      Object.keys(res.body.series).sort(),
      ['amazon', 'collectibleCount', 'new', 'newCount', 'rank', 'used', 'usedCount'].sort()
    );
    assert.deepEqual(res.body.series.new, [[(5000000 + 21564000) * 60, 1500]]);

    t.after(() => {
      routes.graphDataCache.clear();
    });
  });
});

test('/api/graph-data: キャッシュ命中時はKeepaを再度呼ばない', async (t) => {
  await withEnv({ KEEPA_API_KEY: 'test-keepa-key' }, async () => {
    const routes = freshRoutes();
    const keepa = require('../src/keepa/client');

    let callCount = 0;
    keepa.getProduct = async ({ asin }) => {
      callCount += 1;
      const csv = [];
      csv[1] = [5000000, 1500];
      return { product: { asin, csv } };
    };

    const route = routes.match('GET', '/api/graph-data');
    const req = { query: { asin: 'B000GRAPHCACHE' }, headers: PRO };

    const res1 = createMockRes();
    await route.handler(req, res1);
    const res2 = createMockRes();
    await route.handler(req, res2);

    assert.equal(callCount, 1);
    assert.deepEqual(res1.body, res2.body);

    t.after(() => {
      routes.graphDataCache.clear();
    });
  });
});

test('/api/graph-data: keepa_tokens_exhaustedは429 keepa_busy、その他エラーは502で返す', async (t) => {
  await withEnv({ KEEPA_API_KEY: 'test-keepa-key' }, async () => {
    const routes = freshRoutes();
    const keepa = require('../src/keepa/client');
    const keepaThrottle = require('../src/keepaThrottle');

    keepa.getProduct = async () => {
      const err = new Error('keepa_tokens_exhausted');
      err.code = 'keepa_tokens_exhausted';
      throw err;
    };

    const req = { query: { asin: 'B000GRAPHERR1' }, headers: PRO };
    const res = createMockRes();
    const route = routes.match('GET', '/api/graph-data');
    await route.handler(req, res);

    // 枯渇時はキュー拒否と同じ体験(429 keepa_busy)に揃える(設計書§2.1)。
    assert.equal(res.statusCode, 429);
    assert.equal(res.body.error, 'keepa_busy');

    // このテストはkeepaThrottle.reportExhausted()を実際に発火させ、共有スロットルの
    // トークン残量を0にする。プロセス内で全テストが同じ(モジュール単位の)スロットルを
    // 共有しているため、リセットしないと後続テストが補充待ち(既定は毎分5個)で
    // 数秒〜十数秒ブロックされてしまう。
    t.after(() => keepaThrottle._resetForTest());
  });
});

test('/api/graph-data: getProductが想定外エラーを投げたら502 graph_data_failed', async () => {
  await withEnv({ KEEPA_API_KEY: 'test-keepa-key' }, async () => {
    const routes = freshRoutes();
    const keepa = require('../src/keepa/client');

    keepa.getProduct = async () => {
      throw new Error('boom');
    };

    const req = { query: { asin: 'B000GRAPHERR2' }, headers: PRO };
    const res = createMockRes();
    const route = routes.match('GET', '/api/graph-data');
    await route.handler(req, res);

    assert.equal(res.statusCode, 502);
    assert.equal(res.body.error, 'graph_data_failed');
  });
});

// ---------------------------------------------------------------------------
// respondKeepaSearchResult: graphDataCacheの先入れ(トークン追加消費ゼロ化)
// ---------------------------------------------------------------------------

test('/api/search(keepa経路): history:1でgetProductを呼び、graphDataCacheへ先入れする(応答自体には含めない)', async (t) => {
  await withEnv(
    {
      LWA_CLIENT_ID: undefined,
      LWA_CLIENT_SECRET: undefined,
      LWA_REFRESH_TOKEN: undefined,
      KEEPA_API_KEY: 'test-keepa-key',
    },
    async () => {
      const routes = freshRoutes();
      const keepa = require('../src/keepa/client');

      let receivedHistory;
      keepa.getProduct = async ({ code, history }) => {
        receivedHistory = history;
        const csv = [];
        csv[1] = [5000000, 1500]; // NEW
        return {
          product: {
            asin: 'B00PREFILL01',
            title: 'グラフ先入れテスト',
            imagesCSV: 'sample.jpg',
            stats: { current: [2000, 1500, 800, 5000, 2200] },
            csv,
          },
        };
      };

      const req = { query: { code: '9784471103644' }, headers: { 'x-device-id': 'device-keepa-prefill' } };
      const res = createMockRes();
      const route = routes.match('GET', '/api/search');
      await route.handler(req, res);

      assert.equal(receivedHistory, 1);
      // 検索応答自体にはグラフ生データを含めない(契約を変えない)。
      assert.ok(!('series' in res.body));
      assert.ok(!('graph' in res.body));

      // graphDataCacheへ先入れされているため、後続の/api/graph-dataはKeepaを再度呼ばない。
      let graphDataCallCount = 0;
      const originalGetProduct = keepa.getProduct;
      keepa.getProduct = async (params) => {
        graphDataCallCount += 1;
        return originalGetProduct(params);
      };

      const graphReq = { query: { asin: 'B00PREFILL01' }, headers: PRO };
      const graphRes = createMockRes();
      const graphRoute = routes.match('GET', '/api/graph-data');
      await graphRoute.handler(graphReq, graphRes);

      assert.equal(graphDataCallCount, 0); // キャッシュ命中のためKeepaは呼ばれない
      assert.deepEqual(graphRes.body.series.new, [[(5000000 + 21564000) * 60, 1500]]);

      t.after(() => {
        routes.searchCache.clear();
        routes.graphDataCache.clear();
      });
    }
  );
});

// ---------------------------------------------------------------------------
// resolveKeepaApiKey: 利用者自身のKeepa APIキー(BYO)の解決
// ---------------------------------------------------------------------------

test('resolveKeepaApiKey: ヘッダー(X-Keepa-Key)があれば環境変数より優先される', async () => {
  await withEnv({ KEEPA_API_KEY: 'env-keepa-key' }, async () => {
    const routes = freshRoutes();
    const resolved = routes.resolveKeepaApiKey({ 'x-keepa-key': 'header-keepa-key' });
    assert.equal(resolved, 'header-keepa-key');
  });
});

test('resolveKeepaApiKey: ヘッダーが無ければ環境変数(KEEPA_API_KEY)にフォールバックする', async () => {
  await withEnv({ KEEPA_API_KEY: 'env-keepa-key' }, async () => {
    const routes = freshRoutes();
    assert.equal(routes.resolveKeepaApiKey({}), 'env-keepa-key');
    assert.equal(routes.resolveKeepaApiKey(undefined), 'env-keepa-key');
  });
});

test('resolveKeepaApiKey: ヘッダーが空白のみ(trim後に空)なら環境変数にフォールバックする', async () => {
  await withEnv({ KEEPA_API_KEY: 'env-keepa-key' }, async () => {
    const routes = freshRoutes();
    assert.equal(routes.resolveKeepaApiKey({ 'x-keepa-key': '   ' }), 'env-keepa-key');
  });
});

test('resolveKeepaApiKey: ヘッダー・環境変数ともに無ければnull', async () => {
  await withEnv({ KEEPA_API_KEY: undefined }, async () => {
    const routes = freshRoutes();
    assert.equal(routes.resolveKeepaApiKey({}), null);
  });
});

// ---------------------------------------------------------------------------
// /api/graph-data: BYOキー(X-Keepa-Key)対応
// ---------------------------------------------------------------------------

test('/api/graph-data: BYOキーヘッダー付きのとき、環境変数が未設定でもそのキーでKeepaが呼ばれる', async (t) => {
  await withEnv({ KEEPA_API_KEY: undefined }, async () => {
    const routes = freshRoutes();
    const keepa = require('../src/keepa/client');

    let receivedApiKey;
    keepa.getProduct = async ({ asin, apiKey }) => {
      receivedApiKey = apiKey;
      return { product: { asin, csv: [] } };
    };

    const req = {
      query: { asin: 'B000BYOGRAPH' },
      headers: { ...PRO, 'x-keepa-key': 'user-own-keepa-key' },
    };
    const res = createMockRes();
    const route = routes.match('GET', '/api/graph-data');
    await route.handler(req, res);

    assert.equal(res.statusCode, 200);
    assert.equal(receivedApiKey, 'user-own-keepa-key');

    t.after(() => {
      routes.graphDataCache.clear();
    });
  });
});

test('/api/graph-data: BYOキーヘッダーが無く環境変数もKEEPA_API_KEY未設定なら404 keepa_not_configured', async () => {
  await withEnv({ KEEPA_API_KEY: undefined }, async () => {
    const routes = freshRoutes();
    const req = { query: { asin: 'B000NOKEY' }, headers: PRO };
    const res = createMockRes();
    const route = routes.match('GET', '/api/graph-data');
    await route.handler(req, res);

    assert.equal(res.statusCode, 404);
    assert.equal(res.body.error, 'keepa_not_configured');
  });
});

test('/api/search: BYOキーヘッダー付きのとき、環境変数KEEPA_API_KEY未設定でもKeepa経路が動きそのキーが使われる', async (t) => {
  await withEnv(
    {
      LWA_CLIENT_ID: undefined,
      LWA_CLIENT_SECRET: undefined,
      LWA_REFRESH_TOKEN: undefined,
      KEEPA_API_KEY: undefined,
    },
    async () => {
      const routes = freshRoutes();
      const keepa = require('../src/keepa/client');

      let receivedApiKey;
      keepa.getProduct = async ({ code, apiKey }) => {
        receivedApiKey = apiKey;
        return {
          product: {
            asin: 'B00BYOSEARCH',
            title: 'BYOキー検索テスト',
            imagesCSV: 'sample.jpg',
            stats: { current: [2000, 1000, 800, 5000, 2200] },
          },
        };
      };

      const req = {
        query: { code: '9784471103644' },
        headers: { 'x-keepa-key': 'user-search-key', 'x-device-id': 'device-byo-search-key' },
      };
      const res = createMockRes();
      const route = routes.match('GET', '/api/search');
      await route.handler(req, res);

      assert.equal(res.body.source, 'keepa');
      assert.equal(res.body.asin, 'B00BYOSEARCH');
      assert.equal(receivedApiKey, 'user-search-key');

      t.after(() => {
        routes.searchCache.clear();
      });
    }
  );
});

// ---------------------------------------------------------------------------
// GET /api/keepa-test — 利用者自身のKeepa APIキーの疎通確認
// ---------------------------------------------------------------------------

test('/api/keepa-test: キー未指定(ヘッダー無し・環境変数も未設定)は400', async () => {
  await withEnv({ KEEPA_API_KEY: undefined }, async () => {
    const routes = freshRoutes();
    const req = { query: {}, headers: {} };
    const res = createMockRes();
    const route = routes.match('GET', '/api/keepa-test');
    await route.handler(req, res);

    assert.equal(res.statusCode, 400);
    assert.equal(res.body.error, 'keepa_api_key_missing');
  });
});

test('/api/keepa-test: キーが有効なら{ok:true, tokensLeft}を返す', async (t) => {
  await withEnv({ KEEPA_API_KEY: undefined }, async () => {
    const routes = freshRoutes();
    const keepa = require('../src/keepa/client');

    const originalGetTokenStatus = keepa.getTokenStatus;
    let receivedApiKey;
    keepa.getTokenStatus = async ({ apiKey }) => {
      receivedApiKey = apiKey;
      return { tokensLeft: 42, refillRate: 5, refillIn: 1000 };
    };
    t.after(() => {
      keepa.getTokenStatus = originalGetTokenStatus;
    });

    const req = { query: {}, headers: { 'x-keepa-key': 'valid-user-key' } };
    const res = createMockRes();
    const route = routes.match('GET', '/api/keepa-test');
    await route.handler(req, res);

    assert.equal(res.statusCode, 200);
    assert.equal(res.body.ok, true);
    assert.equal(res.body.tokensLeft, 42);
    assert.equal(receivedApiKey, 'valid-user-key');
  });
});

test('/api/keepa-test: キーが不正でgetTokenStatusが失敗したら{ok:false, message}を返す(200のまま)', async (t) => {
  await withEnv({ KEEPA_API_KEY: undefined }, async () => {
    const routes = freshRoutes();
    const keepa = require('../src/keepa/client');

    const originalGetTokenStatus = keepa.getTokenStatus;
    keepa.getTokenStatus = async () => {
      const err = new Error('keepa_request_failed: 401 Unauthorized');
      err.code = 'keepa_request_failed';
      throw err;
    };
    t.after(() => {
      keepa.getTokenStatus = originalGetTokenStatus;
    });

    const req = { query: {}, headers: { 'x-keepa-key': 'invalid-user-key' } };
    const res = createMockRes();
    const route = routes.match('GET', '/api/keepa-test');
    await route.handler(req, res);

    assert.equal(res.statusCode, 200);
    assert.equal(res.body.ok, false);
    assert.match(res.body.message, /401/);
  });
});

// ---------------------------------------------------------------------------
// keepa client: getTokenStatus
// ---------------------------------------------------------------------------

test('keepa client: getTokenStatusはapiKey未指定ならkeepa_api_key_missingを投げる', async () => {
  const keepa = require('../src/keepa/client');
  await assert.rejects(
    async () => keepa.getTokenStatus({}),
    (err) => err.code === 'keepa_api_key_missing'
  );
});

test('keepa client: getTokenStatusはGET /tokenを叩きtokensLeft/refillRate/refillInを返す(fetchモック)', async (t) => {
  const keepa = require('../src/keepa/client');
  const originalFetch = global.fetch;
  let requestedUrl;
  global.fetch = async (url) => {
    requestedUrl = url;
    return {
      ok: true,
      status: 200,
      json: async () => ({ tokensLeft: 77, refillRate: 5, refillIn: 2000 }),
      text: async () => '',
    };
  };
  t.after(() => {
    global.fetch = originalFetch;
  });

  const status = await keepa.getTokenStatus({ apiKey: 'test-key-for-token' });
  assert.deepEqual(status, { tokensLeft: 77, refillRate: 5, refillIn: 2000 });
  assert.match(requestedUrl, /^https:\/\/api\.keepa\.com\/token\?/);
  assert.match(requestedUrl, /key=test-key-for-token/);
});

// ---------------------------------------------------------------------------
// feeInfo / landedPrices / breakEven(成約料の有無)
// ---------------------------------------------------------------------------

test('keepa client: feeInfo はメディアのrootCategoryならhasClosingFee=true、紹介料率を引き継ぐ', () => {
  const keepa = require('../src/keepa/client');
  const mapped = keepa.mapProductToSearchResult({
    asin: 'B000FEE001', rootCategory: 465392, referralFeePercent: 15, stats: { current: [] },
  });
  assert.deepEqual(mapped.feeInfo, { referralFeePercent: 15.4, hasClosingFee: true });
});

test('keepa client: feeInfo はPCソフトなら成約料あり、ゲームなら成約料なし', () => {
  const keepa = require('../src/keepa/client');
  const of = (rootCategory) =>
    keepa.mapProductToSearchResult({ asin: 'A', rootCategory, stats: {} }).feeInfo.hasClosingFee;
  assert.equal(of(637392), true);
  assert.equal(of(637394), false);
});

test('keepa client: feeInfo は非メディアのrootCategoryならhasClosingFee=false', () => {
  const keepa = require('../src/keepa/client');
  const mapped = keepa.mapProductToSearchResult({
    asin: 'B000FEE002', rootCategory: 2277721051, referralFeePercent: 8, stats: { current: [] },
  });
  assert.deepEqual(mapped.feeInfo, { referralFeePercent: 8, hasClosingFee: false });
});

test('keepa client: feeInfo はrootCategory無しならproductGroupで判定し、どちらも無ければnull', () => {
  const keepa = require('../src/keepa/client');
  assert.equal(keepa.mapProductToSearchResult({ asin: 'A', productGroup: 'Book', stats: {} }).feeInfo.hasClosingFee, true);
  assert.equal(keepa.mapProductToSearchResult({ asin: 'A', productGroup: 'Toy', stats: {} }).feeInfo.hasClosingFee, false);
  assert.deepEqual(keepa.mapProductToSearchResult({ asin: 'A', stats: {} }).feeInfo, {
    referralFeePercent: null, hasClosingFee: null,
  });
});

test('keepa client: landedPrices は新品[7,10]・中古[19-22]の有効値最小を取り、-1は無視する', () => {
  const keepa = require('../src/keepa/client');
  const current = new Array(23).fill(-1);
  current[7] = 1800; current[10] = 1600;
  current[19] = -1; current[20] = 900; current[21] = 700; current[22] = 800;
  assert.deepEqual(keepa.mapProductToSearchResult({ asin: 'A', stats: { current } }).landedPrices, {
    new: 1600, used: 700,
  });
  const none = new Array(23).fill(-1);
  assert.deepEqual(keepa.mapProductToSearchResult({ asin: 'A', stats: { current: none } }).landedPrices, {
    new: null, used: null,
  });
  current[10] = -1;
  assert.equal(keepa.mapProductToSearchResult({ asin: 'A', stats: { current } }).landedPrices.new, 1800);
});

test('Keepaの損益分岐点: 非メディアは成約料140円を引かず、メディア/不明は引く(消費税込み)', () => {
  const fees = require('../src/spapi/fees');
  const breakEven = (product, landed, hasClosingFee) => {
    const feeInfo = { referralFeePercent: product && product.referralFeePercent, hasClosingFee };
    return fees.breakEvenFor(fees.buildKeepaFeeTable(product, { new: landed, used: null }, feeInfo), [landed]);
  };
  const product = { referralFeePercent: 10, fbaFees: { pickAndPackFee: 300 } };
  assert.equal(breakEven(product, 2000, false), 1480); // 2000-(200+20)-300
  assert.equal(breakEven(product, 2000, true), 1326); // 2000-(200+140+34)-300
  assert.equal(breakEven(product, 2000, null), 1326);
  // 料率・FBA手数料が無いときの書籍想定(15.4%)でも、非メディアなら成約料を引かない
  assert.equal(breakEven(null, 1000, false), 831); // 1000-(154+15)
  assert.equal(breakEven(null, 1000, null), 677); // 1000-(154+140+29)
});

// ---------------------------------------------------------------------------
// keepa client: タイムアウト
// ---------------------------------------------------------------------------

test('keepa client: fetchに25秒のタイムアウトsignalを渡す', async (t) => {
  const keepa = require('../src/keepa/client');
  const timeout = t.mock.method(AbortSignal, 'timeout');
  let options;
  t.mock.method(global, 'fetch', async (url, opts) => {
    options = opts;
    return { ok: true, status: 200, json: async () => ({ tokensLeft: 1 }) };
  });

  await keepa.getTokenStatus({ apiKey: 'secret-key' });

  assert.ok(options.signal instanceof AbortSignal);
  assert.deepEqual(timeout.mock.calls[0].arguments, [25_000]);
});

for (const stage of ['fetch', 'res.json']) {
  test(`keepa client: ${stage}中の時間切れはkeepa_request_failedになり、キーを含まない`, async (t) => {
    const keepa = require('../src/keepa/client');
    const fail = async () => {
      throw new DOMException('timeout https://api.keepa.com/token?key=secret-key', 'TimeoutError');
    };
    t.mock.method(global, 'fetch', stage === 'fetch' ? fail : async () => ({ ok: true, status: 200, json: fail }));

    await assert.rejects(keepa.getTokenStatus({ apiKey: 'secret-key' }), (err) => {
      assert.equal(err.code, 'keepa_request_failed');
      assert.doesNotMatch(err.message, /secret-key|keepa\.com/);
      return true;
    });
  });
}
