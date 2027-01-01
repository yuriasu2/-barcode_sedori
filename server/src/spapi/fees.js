'use strict';

/**
 * 手数料の純粋な計算(消費税・手数料表・逆算・概算)。通信は呼び出し側が渡すestimateで行う。
 *
 * 前提: 販売手数料・成約料は税抜きなので消費税10%が加わる。FBA手数料は税込みの額なので足さない。
 * 手数料表(feeTable)の1行: { landed, fbm(FBAを使わないときの税込み合計),
 *   fba(FBAを使うときの税込み合計。FBA手数料が不明ならnull), estimated(概算・逆算ならtrue) }
 */

const TAX_RATE = 0.1;
// カテゴリ既定(書籍)の概算料率: 販売手数料15.4% + 成約料140円。
// 2027-01-01にSP-APIの実額(3,540円の本で545円+140円)と照合済み。
const FALLBACK_FEE_RATE = 0.154;
const FALLBACK_CLOSING_FEE = 140;
const FALLBACK_REFERRAL_PERCENT = FALLBACK_FEE_RATE * 100;
const MIN_REFERRAL_FEE = 30;
// getMyFeesEstimatesの1回あたりの上限件数。
const MAX_ESTIMATE_ITEMS = 20;

/**
 * FeeDetailListの1件(FeeType)を、アプリ向けのtype/labelに分類する。
 * ReferralFee→販売手数料 / VariableClosingFee・FixedClosingFee→カテゴリ成約料 /
 * PerItemFee→基本成約料(小口出品の100円。大口は0円で返る) /
 * FBAFees・FBAPerUnitFulfillmentFee等FBA系(FeeTypeが"FBA"始まり)→FBA手数料。
 * 未知のFeeTypeは金額を落とさずother(labelはFeeType文字列そのまま)として扱う。
 */
function mapFeeDetailType(feeType) {
  if (feeType === 'ReferralFee') return { type: 'referral', label: '販売手数料' };
  if (feeType === 'VariableClosingFee' || feeType === 'FixedClosingFee') {
    return { type: 'closing', label: 'カテゴリ成約料' };
  }
  if (feeType === 'PerItemFee') return { type: 'perItem', label: '基本成約料' };
  if (typeof feeType === 'string' && feeType.startsWith('FBA')) {
    return { type: 'fba', label: 'FBA手数料' };
  }
  return { type: 'other', label: feeType || '手数料' };
}

/** FeeDetail1件の金額(FeeAmount優先、無ければFinalFee、どちらも無ければ0)。 */
function detailAmount(detail) {
  if (detail.FeeAmount && typeof detail.FeeAmount.Amount === 'number') return detail.FeeAmount.Amount;
  if (detail.FinalFee && typeof detail.FinalFee.Amount === 'number') return detail.FinalFee.Amount;
  return 0;
}

/**
 * FeeDetailListから /api/fees-estimate のレスポンス(total/breakdown)を組み立てる。
 * 消費税: 各FeeDetailのTaxAmountの合計。全て0/欠落の場合は、FBA手数料を除いた小計の
 * 10%(Math.round)を概算として計上する。実応答ではTaxAmountは欠落する(2027-01-01確認)。
 * FBA手数料は税込みの額で返る(公式料金表の税込み額と一致)ため、足すと二重になる。
 * 基本成約料(PerItemFee)は0円なら行を出さない。
 * totalはbreakdown各行の合計値(SP-APIのTotalFeesEstimateはそのまま使わない。
 * 消費税を概算計上した場合でも整合させるため)。
 */
function buildFeesBreakdown(feeDetailList) {
  const rows = new Map();
  let taxableSubtotal = 0;
  let taxSum = 0;
  let hasNonZeroTax = false;

  for (const detail of feeDetailList || []) {
    if (!detail) continue;
    const { type, label } = mapFeeDetailType(detail.FeeType);
    const amount = detailAmount(detail);
    if (type !== 'fba') taxableSubtotal += amount;
    if (type === 'perItem' && amount === 0) continue;

    const key = `${type}:${label}`;
    if (rows.has(key)) {
      rows.get(key).amount += amount;
    } else {
      rows.set(key, { type, label, amount });
    }

    const taxAmount =
      detail.TaxAmount && typeof detail.TaxAmount.Amount === 'number' ? detail.TaxAmount.Amount : 0;
    if (taxAmount !== 0) hasNonZeroTax = true;
    taxSum += taxAmount;
  }

  const breakdown = Array.from(rows.values()).map((row) => ({ ...row, amount: Math.round(row.amount) }));
  const taxAmount = hasNonZeroTax ? Math.round(taxSum) : Math.round(taxableSubtotal * TAX_RATE);
  breakdown.push({ type: 'tax', label: '消費税', amount: taxAmount });

  const total = breakdown.reduce((sum, row) => sum + row.amount, 0);
  return { total, breakdown };
}

/**
 * getMyFeesEstimatesの応答を項目の配列にする。本番実機で確認済みの応答形はトップレベルが素の配列。
 * payloadで包まれる形などは構造揺れに備えた防御的フォールバック。配列が取り出せなければnull。
 */
function toEstimateList(feesResp) {
  if (Array.isArray(feesResp)) return feesResp;
  const payload = feesResp && feesResp.payload;
  if (Array.isArray(payload)) return payload;
  if (payload && Array.isArray(payload.FeesEstimateResultList)) return payload.FeesEstimateResultList;
  return null;
}

const isFba = (detail) => mapFeeDetailType(detail.FeeType).type === 'fba';

/**
 * 見積り1件を { fbm, fba, details } にする。失敗(StatusがSuccess以外、明細なし)はnull。
 * Statusキー自体が無くFeesEstimateがある場合は成功扱い。
 */
function parseFeeEstimate(entry) {
  const result = entry && (entry.FeesEstimateResult || entry);
  if (!result || (result.Status != null && result.Status !== 'Success')) return null;
  const list = result.FeesEstimate && result.FeesEstimate.FeeDetailList;
  const details = Array.isArray(list) ? list.filter(Boolean) : [];
  if (!details.length) return null;
  return {
    fbm: buildFeesBreakdown(details.filter((d) => !isFba(d))).total,
    fba: details.some(isFba) ? buildFeesBreakdown(details).total : null,
    details,
  };
}

const positiveUnique = (values) =>
  [...new Set((values || []).filter((v) => typeof v === 'number' && v > 0))].sort((a, b) => a - b);

/**
 * 手数料を問い合わせる価格を最大max件選ぶ(昇順)。新品と中古から安い順に交互に1つずつ取るので、
 * 各側の最安値は必ず含まれ、片側が少なければ残りの枠は相手側に回る。
 */
function selectFeePrices(newLandeds, usedLandeds, max = MAX_ESTIMATE_ITEMS) {
  const queues = [positiveUnique(newLandeds), positiveUnique(usedLandeds)];
  const selected = new Set();
  while (selected.size < max && queues.some((q) => q.length)) {
    for (const queue of queues) {
      while (queue.length && selected.has(queue[0])) queue.shift();
      if (queue.length && selected.size < max) selected.add(queue.shift());
    }
  }
  return positiveUnique([...selected]);
}

/** 料率からの概算(税込みの手数料合計。FBA手数料は含まない)。 */
function estimateFbmFee(landed, referralPercent, closingFee) {
  const referralFee = Math.max(MIN_REFERRAL_FEE, Math.round((landed * referralPercent) / 100));
  return referralFee + closingFee + Math.round((referralFee + closingFee) * TAX_RATE);
}

/** 実額の取れた価格(base)から逆算する。販売手数料だけ価格に比例させ、他の行は同額。 */
function deriveFromBase(landed, base) {
  let referral = 0;
  const others = [];
  for (const d of base.details) {
    if (mapFeeDetailType(d.FeeType).type === 'referral') referral += detailAmount(d);
    else others.push({ FeeType: d.FeeType, FeeAmount: { Amount: detailAmount(d) } });
  }
  const details = [
    { FeeType: 'ReferralFee', FeeAmount: { Amount: Math.round((landed * referral) / base.landed) } },
    ...others,
  ];
  const parsed = parseFeeEstimate({ FeesEstimate: { FeeDetailList: details } });
  // 基準のFBA手数料が不明(fba=null)なら、逆算した側もFBA行が無いのでnullになる。
  return { landed, fbm: parsed.fbm, fba: parsed.fba, estimated: true };
}

/**
 * SP-API経路の手数料表。
 * @param {{asin: string, newLandeds: number[], usedLandeds: number[],
 *   estimate: (items: object[]) => Promise<any>}} args estimateはgetMyFeesEstimatesの呼び出し。
 */
async function buildSpApiFeeTable({ asin, newLandeds, usedLandeds, estimate }) {
  const prices = positiveUnique([...newLandeds, ...usedLandeds]);
  if (!prices.length) return [];

  const actual = new Map(); // landed -> parseFeeEstimateの結果 + landed
  const request = async (targets, isAmazonFulfilled) => {
    let list = null;
    try {
      list = toEstimateList(
        await estimate(
          targets.map((price) => ({
            asin,
            price,
            identifier: `${isAmazonFulfilled ? 'fba' : 'fbm'}-${price}`,
            isAmazonFulfilled,
          }))
        )
      );
    } catch (err) {
      console.error('[fees] getMyFeesEstimates failed:', err.message);
    }
    if (!list) return false;
    targets.forEach((landed, i) => {
      const parsed = parseFeeEstimate(list[i]);
      if (parsed) actual.set(landed, { ...parsed, landed, fba: isAmazonFulfilled ? parsed.fba : null });
    });
    return true;
  };

  const selected = selectFeePrices(newLandeds, usedLandeds);
  if (await request(selected, true)) {
    // サイズ未登録の商品はFBAありの見積りだけが失敗するので、その分をFBAなしで取り直す。
    const failed = selected.filter((p) => !actual.has(p));
    if (failed.length) await request(failed, false);
  }

  const bases = prices.filter((p) => actual.has(p)).map((p) => actual.get(p));
  return prices.map((landed) => {
    const hit = actual.get(landed);
    if (hit) return { landed, fbm: hit.fbm, fba: hit.fba, estimated: false };
    if (!bases.length) {
      const fbm = estimateFbmFee(landed, FALLBACK_REFERRAL_PERCENT, FALLBACK_CLOSING_FEE);
      return { landed, fbm, fba: null, estimated: true };
    }
    const nearest = bases.reduce((a, b) => (Math.abs(b.landed - landed) < Math.abs(a.landed - landed) ? b : a));
    return deriveFromBase(landed, nearest);
  });
}

/** Keepaは本の料率を15%で返すが実際は15.4%。成約料ありでちょうど15なら補正する。 */
function correctReferralPercent(percent, hasClosingFee) {
  return hasClosingFee === true && percent === 15 ? FALLBACK_REFERRAL_PERCENT : percent;
}

/**
 * Keepa経路の手数料表(すべて概算)。
 * @param {object|null} product Keepa Product Object
 * @param {{new: number|null, used: number|null}} prices
 * @param {{referralFeePercent: number|null, hasClosingFee: boolean|null}|null} feeInfo
 *   keepa.extractFeeInfoの結果(料率は15.4補正済み)。
 */
function buildKeepaFeeTable(product, prices, feeInfo) {
  const { referralFeePercent, hasClosingFee } = feeInfo || {};
  const percent = referralFeePercent > 0 ? referralFeePercent : FALLBACK_REFERRAL_PERCENT;
  // 成約料は非メディアと判明しているときだけ0円。カテゴリ不明は書籍想定で引く。
  const closingFee = hasClosingFee === false ? 0 : FALLBACK_CLOSING_FEE;
  const pickAndPack = product && product.fbaFees && product.fbaFees.pickAndPackFee;
  return positiveUnique([prices.new, prices.used]).map((landed) => {
    // 非メディアの750円以下は料率が5%。
    const rate = hasClosingFee === false && landed <= 750 ? Math.min(percent, 5) : percent;
    const fbm = estimateFbmFee(landed, rate, closingFee);
    const fba = typeof pickAndPack === 'number' && pickAndPack > 0 ? fbm + pickAndPack : null;
    return { landed, fbm, fba, estimated: true };
  });
}

/**
 * 手数料表から、指定した価格群の最安値の損益分岐点(landed - (fba ?? fbm))を返す。無ければnull。
 */
function breakEvenFor(feeTable, landeds) {
  const cheapest = positiveUnique(landeds)[0];
  const row = feeTable.find((r) => r.landed === cheapest);
  return row ? row.landed - (row.fba != null ? row.fba : row.fbm) : null;
}

module.exports = {
  FALLBACK_FEE_RATE,
  FALLBACK_CLOSING_FEE,
  mapFeeDetailType,
  buildFeesBreakdown,
  toEstimateList,
  parseFeeEstimate,
  selectFeePrices,
  buildSpApiFeeTable,
  correctReferralPercent,
  buildKeepaFeeTable,
  breakEvenFor,
};
