'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');

const fees = require('../src/spapi/fees');
const pricing = require('../src/spapi/pricing');
const keepa = require('../src/keepa/client');

const amount = (v) => ({ CurrencyCode: 'JPY', Amount: v });
const detail = (FeeType, v) => ({ FeeType, FeeAmount: amount(v), FinalFee: amount(v) });

/** FBA=trueの本の見積り(販売手数料15.4%、成約料140、FBA 252)。 */
function success(price, { fba = 252 } = {}) {
  const list = [detail('ReferralFee', Math.round(price * 0.154)), detail('VariableClosingFee', 140), detail('PerItemFee', 0)];
  if (fba != null) list.push(detail('FBAFees', fba));
  return { Status: 'Success', FeesEstimate: { FeeDetailList: list, TotalFeesEstimate: amount(0) } };
}
const failure = () => ({ Status: 'ClientError', Error: { Message: 'size unknown' } });

const range = (from, n, step = 10) => Array.from({ length: n }, (_, i) => from + i * step);
const uniqueCount = (a) => new Set(a).size;

// --- 価格の選び方 ---

test('selectFeePrices: 両側25種類超は安い順に交互に取って20件(各側10件)', () => {
  const newL = range(1000, 30);
  const usedL = range(2000, 30);
  const selected = fees.selectFeePrices(newL, usedL);
  assert.deepEqual(selected, [...newL.slice(0, 10), ...usedL.slice(0, 10)]);
});

test('selectFeePrices: 片側が少なければ余った枠を相手側へ回し、最安値は必ず含む', () => {
  const selected = fees.selectFeePrices(range(5000, 30), [100, 200, 300]);
  assert.equal(selected.length, 20);
  assert.deepEqual(selected.slice(0, 3), [100, 200, 300]);
  assert.deepEqual(selected.slice(3), range(5000, 17));
});

test('selectFeePrices: 重複(同じ側・新品と中古で同額)はまとめ、空いた枠を使い切る。0以下は除く', () => {
  const both = range(1000, 25);
  const selected = fees.selectFeePrices([0, -1, ...both, ...both], both);
  assert.equal(selected.length, 20);
  assert.equal(uniqueCount(selected), 20);
  assert.deepEqual(selected, range(1000, 20));
  assert.deepEqual(fees.selectFeePrices([500, 500], [500, 400]), [400, 500]);
  assert.deepEqual(fees.selectFeePrices([], []), []);
});

// --- 見積り1件の解釈 ---

test('parseFeeEstimate: 本3,540円はfbm=754、fba=1006(FBA手数料には消費税を足さない)', () => {
  const parsed = fees.parseFeeEstimate(success(3540));
  assert.equal(parsed.fbm, 754);
  assert.equal(parsed.fba, 1006);
});

test('parseFeeEstimate: ラップ形・Status無しは成功扱い、失敗Status・明細なしはnull、FBA行が無ければfba=null', () => {
  const { Status, ...noStatus } = success(3540);
  assert.equal(Status, 'Success');
  assert.equal(fees.parseFeeEstimate(noStatus).fba, 1006);
  assert.equal(fees.parseFeeEstimate({ FeesEstimateResult: success(3540) }).fba, 1006);
  assert.equal(fees.parseFeeEstimate(failure()), null);
  assert.equal(fees.parseFeeEstimate(undefined), null);
  assert.equal(fees.parseFeeEstimate({ Status: 'Success', FeesEstimate: { TotalFeesEstimate: amount(300) } }), null);
  assert.equal(fees.parseFeeEstimate(success(3540, { fba: null })).fba, null);
});

// --- 手数料表(逆算・2回目・通信失敗) ---

function recorder(handler) {
  const calls = [];
  const estimate = async (items) => {
    calls.push(items);
    return handler(items, calls.length);
  };
  return { calls, estimate };
}

test('buildSpApiFeeTable: 全部成功なら1回だけ。20件から漏れた価格は一番近い実額から逆算する', async () => {
  const newL = range(1000, 25, 100);
  const { calls, estimate } = recorder((items) => items.map((i) => success(i.price)));
  const table = await fees.buildSpApiFeeTable({ asin: 'A', newLandeds: newL, usedLandeds: [], estimate });
  assert.equal(calls.length, 1);
  assert.equal(calls[0].length, 20);
  assert.equal(uniqueCount(calls[0].map((i) => i.identifier)), 20);
  assert.deepEqual(table.map((r) => r.landed), newL);
  assert.equal(table[0].estimated, false);
  // 基準は2900円: 販売手数料=round(3400*round(2900*0.154)/2900)=524、成約料140、FBA252、消費税66
  assert.deepEqual(table[24], { landed: 3400, fbm: 730, fba: 982, estimated: true });
});

test('buildSpApiFeeTable: 個別に失敗した価格だけをFBAなしでもう1回問い合わせる', async () => {
  const { calls, estimate } = recorder((items, n) => {
    if (n === 1) return items.map((i) => (i.price === 1000 ? failure() : success(i.price)));
    return items.map((i) => success(i.price, { fba: 0 }));
  });
  const table = await fees.buildSpApiFeeTable({ asin: 'A', newLandeds: [1000], usedLandeds: [2000], estimate });
  assert.equal(calls.length, 2);
  assert.deepEqual(calls[1].map((i) => [i.price, i.isAmazonFulfilled]), [[1000, false]]);
  assert.deepEqual(table[0], { landed: 1000, fbm: 323, fba: null, estimated: false });
  assert.equal(table[1].fba, 308 + 140 + 45 + 252);
});

test('buildSpApiFeeTable: 2回目でも取れなければ基準から逆算、基準が無ければ既定概算', async () => {
  const partial = recorder((items, n) => (n === 1 ? items.map((i) => (i.price === 1000 ? failure() : success(i.price))) : items.map(failure)));
  const table = await fees.buildSpApiFeeTable({ asin: 'A', newLandeds: [1000, 2000], usedLandeds: [], estimate: partial.estimate });
  // 販売手数料=round(1000*308/2000)=154、成約料140、消費税29、FBA252
  assert.deepEqual(table[0], { landed: 1000, fbm: 323, fba: 575, estimated: true });

  const none = recorder((items) => items.map(failure));
  const fallback = await fees.buildSpApiFeeTable({ asin: 'A', newLandeds: [3540], usedLandeds: [], estimate: none.estimate });
  assert.equal(none.calls.length, 2);
  assert.deepEqual(fallback, [{ landed: 3540, fbm: 754, fba: null, estimated: true }]);
});

test('buildSpApiFeeTable: 1回目の通信失敗は2回目を呼ばず既定概算、対象が無ければAPIを呼ばず[]', async () => {
  const boom = recorder(() => {
    throw new Error('boom');
  });
  const table = await fees.buildSpApiFeeTable({ asin: 'A', newLandeds: [3540], usedLandeds: [], estimate: boom.estimate });
  assert.equal(boom.calls.length, 1);
  assert.deepEqual(table, [{ landed: 3540, fbm: 754, fba: null, estimated: true }]);

  const empty = recorder(() => []);
  assert.deepEqual(await fees.buildSpApiFeeTable({ asin: 'A', newLandeds: [0], usedLandeds: [], estimate: empty.estimate }), []);
  assert.equal(empty.calls.length, 0);
});

// --- Keepa ---

test('Keepa: 本の料率15%は15.4%に補正する(feeInfoと手数料表)', () => {
  const product = { asin: 'A', rootCategory: 465392, referralFeePercent: 15, fbaFees: { pickAndPackFee: 252 }, stats: {} };
  assert.equal(keepa.mapProductToSearchResult(product).feeInfo.referralFeePercent, 15.4);
  assert.deepEqual(fees.buildKeepaFeeTable(product, { new: 3540, used: 3540 }, keepa.extractFeeInfo(product)), [
    { landed: 3540, fbm: 754, fba: 1006, estimated: true },
  ]);
  // 非メディアの15%は補正しない
  const toy = { asin: 'A', rootCategory: 1, referralFeePercent: 15, stats: {} };
  assert.equal(keepa.extractFeeInfo(toy).referralFeePercent, 15);
});

test('Keepa: 非メディアの750円以下は5%・販売手数料は最低30円(feeInfoは変えない)', () => {
  const product = { rootCategory: 1, referralFeePercent: 8, stats: {} };
  const info = keepa.extractFeeInfo(product);
  assert.equal(info.referralFeePercent, 8);
  assert.deepEqual(fees.buildKeepaFeeTable(product, { new: 751, used: 750 }, info), [
    { landed: 750, fbm: 42, fba: null, estimated: true }, // 38 + 4
    { landed: 751, fbm: 66, fba: null, estimated: true }, // 60 + 6
  ]);
  assert.deepEqual(fees.buildKeepaFeeTable(product, { new: 300, used: null }, info), [
    { landed: 300, fbm: 33, fba: null, estimated: true }, // 最低30 + 3
  ]);
  assert.deepEqual(fees.buildKeepaFeeTable(product, { new: null, used: null }, info), []);
});

test('breakEvenFor: landed - (fba ?? fbm)。該当行が無ければnull', () => {
  const table = [
    { landed: 1000, fbm: 300, fba: null, estimated: true },
    { landed: 2000, fbm: 500, fba: 800, estimated: false },
  ];
  assert.equal(fees.breakEvenFor(table, [1000, 2000]), 700);
  assert.equal(fees.breakEvenFor(table, [2000]), 1200);
  assert.equal(fees.breakEvenFor(table, [0, null]), null);
});

// --- 出品者数 ---

test('extractOffersSummary: 出品者数はNumberOfOffersの要求条件の合計(TotalOfferCountは使わない)', () => {
  const resp = {
    payload: {
      Summary: {
        TotalOfferCount: 91,
        NumberOfOffers: [
          { condition: 'new', fulfillmentChannel: 'Amazon', OfferCount: 1 },
          { condition: 'new', fulfillmentChannel: 'Merchant', OfferCount: 18 },
          { condition: 'used', fulfillmentChannel: 'Merchant', OfferCount: 68 },
          { condition: 'used', fulfillmentChannel: 'Amazon', OfferCount: 1 },
          { condition: 'collectible', fulfillmentChannel: 'Merchant', OfferCount: 3 },
        ],
      },
      Offers: [],
    },
  };
  assert.equal(pricing.extractOffersSummary(resp, 'New').totalOfferCount, 19);
  assert.equal(pricing.extractOffersSummary(resp, 'Used').totalOfferCount, 69);
  assert.equal(pricing.extractOffersSummary(resp).totalOfferCount, 91);
});
