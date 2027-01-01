'use strict';

/**
 * Keepa API (https://api.keepa.com) クライアント。依存ゼロ(標準fetch使用)。
 *
 * 実装前の公式ドキュメント裏取り(2026-07-04時点、WebSearch/web_fetchで確認):
 * - Keepa公式Java SDK (api_backend) のソースコードを一次情報として参照した。
 *   - Product/Stats: https://github.com/keepacom/api_backend/blob/master/src/main/java/com/keepa/api/backend/structs/Stats.java
 *   - Offer:         https://github.com/keepacom/api_backend/blob/master/src/main/java/com/keepa/api/backend/structs/Offer.java
 *   - CsvType (index定義): https://raw.githubusercontent.com/keepacom/api_backend/master/src/main/java/com/keepa/api/backend/structs/Product.java
 *
 * 【domain(ロケール)ID】
 *   1=com, 2=co.uk, 3=de, 4=fr, 5=co.jp, 6=ca, 8=it, 9=es, 10=in, 11=com.mx
 *   → 日本(amazon.co.jp)は仕様どおり domain=5 (Product.javaのDomainId列挙 / 各種フォーラム記載と一致)。
 *
 * 【stats.current 配列のインデックス(Product.CsvType enum, 0始まり)】
 *   0 = AMAZON              Amazon本体の価格
 *   1 = NEW                 3rd party 新品最安値
 *   2 = USED                3rd party 中古最安値
 *   ※ amazon.co.jp では NEW/USED の値は送料込み(商品代+配送料)であることを実データで確認した
 *     (2026-10-12、ISBN 9784581109536: 新品1,320円+送料480円=1,800円、中古188円+送料257円=445円と一致)。
 *   3 = SALES               売れ筋ランキング(Sales Rank)
 *   4 = LISTPRICE           定価
 *   11 = COUNT_NEW          新品出品者数
 *   12 = COUNT_USED         中古出品者数
 *   14 = COUNT_COLLECTIBLE  コレクター出品者数
 *   18 = BUY_BOX_SHIPPING   Buy Box価格(送料込み)。Buy Box不成立時は-1。
 *   ※ CHANGES-v6.mdの記載(0=Amazon,1=新品最安,2=中古最安,3=ランキング,18=BuyBox)と一致することを確認済み。
 *   ※ COUNT_NEW/COUNT_USED/COUNT_COLLECTIBLEもisExtraData=false(offersパラメータ不要、現行リクエストのレスポンスに含まれる)であることを確認済み。
 *   価格はすべて日本円などその通貨の最小単位の整数。データなしは -1。
 *
 * 【画像URL】
 *   imagesCSV の先頭ファイル名を `https://images-na.ssl-images-amazon.com/images/I/{name}` に組み立てる
 *   (Keepa公式ドキュメント記載のCDNパターン。Product Objectの `imagesCSV` はカンマ区切りの画像ファイル名リスト)。
 *
 * 【トークン枯渇】
 *   Keepa APIはレスポンスJSONに tokensLeft を含む。tokensLeft < 0 の場合や
 *   HTTP 429 (Too Many Requests) はトークン枯渇として扱い、呼び出し元には
 *   { error: 'keepa_tokens_exhausted' } を投げ、ルート側でHTTP 503にマップする。
 */

const { toTaxIncludedJpy } = require('../taxUtil');
const { normalizeBrand } = require('../brandUtil');
const { correctReferralPercent } = require('../spapi/fees');

const KEEPA_BASE_URL = 'https://api.keepa.com';
const JP_DOMAIN_ID = 5; // amazon.co.jp
const KEEPA_TIMEOUT_MS = 25_000;

// Product.CsvType インデックス(公式Java SDKソースより)
const CSV_TYPE = {
  AMAZON: 0,
  NEW: 1,
  USED: 2,
  SALES: 3,
  LISTPRICE: 4,
  COUNT_NEW: 11,
  COUNT_USED: 12,
  COUNT_COLLECTIBLE: 14,
  BUY_BOX_SHIPPING: 18,
  // 送料込み最安値の算出用(公式Java SDK Product.CsvType)。
  // 注: offersパラメータ無しのstats.currentにこれらが入っているかは実データ未検証。
  // 入っていなければ landedPrices は null になり、アプリ側は prices(日本では送料込み)へフォールバックする。
  NEW_FBM_SHIPPING: 7,
  NEW_FBA: 10, // FBA出品の新品価格(配送料無料扱いで送料込み)
  USED_NEW_SHIPPING: 19,
  USED_VERY_GOOD_SHIPPING: 20,
  USED_GOOD_SHIPPING: 21,
  USED_ACCEPTABLE_SHIPPING: 22,
};

// 成約料(140円)が掛かるメディア系カテゴリのamazon.co.jpルートカテゴリID。
// 本・洋書・ミュージック・DVDは2027-01-01に本番の実商品で判定を確認済み。PCソフトのIDは
// amazon.co.jpのカテゴリページで確認した値。ゲームは成約料の対象外なので入れない。
const MEDIA_ROOT_CATEGORY_IDS = new Set([
  465392, // 本
  52033011, // 洋書
  561956, // ミュージック
  561958, // DVD
  637392, // PCソフト
]);
// productGroupがメディア系かの判定(小文字化して比較)。こちらも実データ未検証。
const MEDIA_PRODUCT_GROUPS = new Set([
  'book', 'books', 'music', 'dvd', 'video', 'ビデオ', '本', 'ミュージック', '洋書', 'software',
]);

/**
 * メディア系カテゴリ(成約料140円あり)か判定する。true=メディア、false=非メディア、null=不明。
 * rootCategoryを優先し、無ければproductGroupで判定する。どちらも無ければnull。
 */
function detectHasClosingFee(product) {
  if (!product) return null;
  if (typeof product.rootCategory === 'number') {
    return MEDIA_ROOT_CATEGORY_IDS.has(product.rootCategory);
  }
  if (typeof product.productGroup === 'string' && product.productGroup.trim() !== '') {
    return MEDIA_PRODUCT_GROUPS.has(product.productGroup.trim().toLowerCase());
  }
  return null;
}

/**
 * Keepa商品の手数料情報(カテゴリ紹介料率と成約料の有無)。アプリの簡易手数料見積り用。
 */
function extractFeeInfo(product) {
  let referralFeePercent = null;
  if (product) {
    if (typeof product.referralFeePercent === 'number') referralFeePercent = product.referralFeePercent;
    else if (typeof product.referralFeePercentage === 'number') referralFeePercent = product.referralFeePercentage;
  }
  const hasClosingFee = detectHasClosingFee(product);
  return { referralFeePercent: correctReferralPercent(referralFeePercent, hasClosingFee), hasClosingFee };
}

/** 有効値(>=0)のうち最小を返す。無ければnull。 */
function minValid(current, indexes) {
  let min = null;
  for (const i of indexes) {
    const v = normalizePrice(current[i]);
    if (v != null && (min == null || v < min)) min = v;
  }
  return min;
}

function getApiKey() {
  return process.env.KEEPA_API_KEY || null;
}

/**
 * -1 / -2 (データなし/取得不可)を null に変換する。
 */
function normalizePrice(value) {
  if (typeof value !== 'number' || value < 0) return null;
  return value;
}

/**
 * Keepa APIへGETリクエストを送る共通関数。
 * @param {string} path 例: '/product'
 * @param {object} params クエリパラメータ(keyは自動付与)
 * @param {string} [apiKey] 呼び出し元が明示した場合はこちらを使う(利用者自身のKeepaキー=BYO)。
 *   省略時は従来どおり環境変数(getApiKey())を使う。
 */
async function keepaFetch(path, params, apiKey) {
  const resolvedApiKey = apiKey || getApiKey();
  if (!resolvedApiKey) {
    const err = new Error('keepa_api_key_missing');
    err.code = 'keepa_api_key_missing';
    throw err;
  }

  const query = new URLSearchParams({ key: resolvedApiKey, ...params });
  const url = `${KEEPA_BASE_URL}${path}?${query.toString()}`;

  // 応答が返らないと呼び出し元(とコアレッシング中の後続)が待ち続けるため、時間で打ち切る。
  // signalは本文の読み取りにも効く。時間切れの文言は固定にする(URL=APIキーを混ぜない)。
  const signal = AbortSignal.timeout(KEEPA_TIMEOUT_MS);
  const isTimeout = (err) => err.name === 'TimeoutError' || err.name === 'AbortError';

  let res;
  try {
    res = await fetch(url, { signal });
  } catch (err) {
    const wrapped = new Error(`keepa_request_failed: ${isTimeout(err) ? 'timeout' : err.message}`);
    wrapped.code = 'keepa_request_failed';
    throw wrapped;
  }

  if (res.status === 429) {
    const err = new Error('keepa_tokens_exhausted');
    err.code = 'keepa_tokens_exhausted';
    throw err;
  }

  if (!res.ok) {
    const text = await res.text().catch(() => '');
    const err = new Error(`keepa_request_failed: ${res.status} ${text}`);
    err.code = 'keepa_request_failed';
    err.status = res.status;
    throw err;
  }

  let json;
  try {
    json = await res.json();
  } catch (err) {
    if (!isTimeout(err)) throw err;
    const wrapped = new Error('keepa_request_failed: timeout');
    wrapped.code = 'keepa_request_failed';
    throw wrapped;
  }

  if (typeof json.tokensLeft === 'number' && json.tokensLeft < 0) {
    const err = new Error('keepa_tokens_exhausted');
    err.code = 'keepa_tokens_exhausted';
    throw err;
  }

  return json;
}

/**
 * imagesCSV先頭の画像ファイル名からフルURLを組み立てる(旧形式フォールバック)。
 * @param {string|null|undefined} imagesCsv
 */
function buildImageUrl(imagesCsv) {
  if (!imagesCsv || typeof imagesCsv !== 'string') return null;
  const first = imagesCsv.split(',')[0];
  if (!first) return null;
  return `https://images-na.ssl-images-amazon.com/images/I/${first}`;
}

/**
 * Keepa Product から画像URLを解決する。
 * Keepaは旧 `imagesCSV`(カンマ区切りファイル名)を廃止し、構造化された `images` 配列
 * (Image{ l: 大, m: 中 }) へ移行済み。そのため現在の応答では imagesCSV が null になり画像が出ない。
 * 新形式(images[0].l)を優先し、無ければ旧形式(imagesCSV)にフォールバックする。
 * @param {object|null|undefined} product Keepa Product Object
 */
function resolveImageUrl(product) {
  if (!product) return null;
  if (Array.isArray(product.images) && product.images.length) {
    const img = product.images[0] || {};
    const name = img.l || img.m || null;
    if (name && typeof name === 'string') {
      return `https://images-na.ssl-images-amazon.com/images/I/${name}`;
    }
  }
  return buildImageUrl(product.imagesCSV);
}

/**
 * Keepa product リクエスト。
 * GET /product?key=&domain=5&(code=|asin=)&stats=90&history=0|1
 * history=1にしてもトークン消費はhistory=0と同じ1個(実測済み)。
 * グラフ生データ(csv配列)が必要な呼び出し元のみ history:true を指定する。
 * offersパラメータ(個別オファー取得)は旧第2段階(/api/offers)専用でトークン消費が大きく、
 * 現在は呼び出し元が存在しないため受け付けない(誤って大量トークンを消費する事故を防ぐ)。
 * @param {{code?: string, asin?: string, history?: boolean, apiKey?: string}} params
 *   apiKeyを渡すと利用者自身のKeepaキー(BYO)で呼び出す。省略時は従来どおり環境変数を使う。
 */
async function getProduct({ code, asin, history, apiKey } = {}) {
  if (!code && !asin) {
    throw new Error('getProduct: code または asin が必要です');
  }

  const query = {
    domain: JP_DOMAIN_ID,
    stats: 90,
    history: history ? 1 : 0,
  };
  if (code) query.code = code;
  if (asin) query.asin = asin;

  const json = await keepaFetch('/product', query, apiKey);
  const products = json && json.products;
  const product = Array.isArray(products) && products.length ? products[0] : null;
  return { product, tokensLeft: json ? json.tokensLeft : undefined };
}

/**
 * Keepaキーの疎通確認・トークン残量取得。
 * GET /token?key=XXX (公式ドキュメント記載のトークン残量確認用エンドポイント)。
 * BYOキー(利用者自身のKeepa APIキー)の検証用。キー不正時はkeepaFetchと同じ流儀
 * (code付きError)でエラーを投げる(401等はkeepaFetch内の!res.okでkeepa_request_failedになる)。
 * @param {{apiKey: string}} params
 * @returns {Promise<{tokensLeft: number, refillRate: number, refillIn: number}>}
 */
async function getTokenStatus({ apiKey } = {}) {
  if (!apiKey) {
    const err = new Error('keepa_api_key_missing');
    err.code = 'keepa_api_key_missing';
    throw err;
  }
  const json = await keepaFetch('/token', {}, apiKey);
  return {
    tokensLeft: typeof json.tokensLeft === 'number' ? json.tokensLeft : null,
    refillRate: typeof json.refillRate === 'number' ? json.refillRate : null,
    refillIn: typeof json.refillIn === 'number' ? json.refillIn : null,
  };
}

// グラフ生データとして抽出する系列とcsvインデックスの対応(Product.CsvType)。
// newCount/usedCount/collectibleCountは出品者数チャート用(価格ではなく人数の推移)。
const GRAPH_SERIES_CSV_INDEX = {
  amazon: CSV_TYPE.AMAZON,
  new: CSV_TYPE.NEW,
  used: CSV_TYPE.USED,
  rank: CSV_TYPE.SALES,
  newCount: CSV_TYPE.COUNT_NEW,
  usedCount: CSV_TYPE.COUNT_USED,
  collectibleCount: CSV_TYPE.COUNT_COLLECTIBLE,
};

/**
 * 各系列の間引き配分。アプリのグラフは期間(1ヶ月/3ヶ月/1年/全期間)を切り替えて表示するため、
 * 全履歴を一律に間引くと短い期間に点がほとんど残らない(11年分を1000点に均すと直近3ヶ月に数点)。
 * 「今日からの経過日数」で区間を分け、区間ごとに上限を持たせて配分する。
 * スマホの描画幅では1画面あたり200〜300点を超えると視覚的に区別できないため、
 * 各区間250点あれば足り、合計は従来と同じ1000点に収まる。
 * maxAgeDays が null の区間は「それ以前すべて」を表す。
 */
const GRAPH_SERIES_BUCKETS = [
  { maxAgeDays: 30, maxPoints: 250 },
  { maxAgeDays: 90, maxPoints: 250 },
  { maxAgeDays: 365, maxPoints: 250 },
  { maxAgeDays: null, maxPoints: 250 },
];

/**
 * Keepa時刻(分)→unix秒 のオフセット(実測により確認済み)。
 * グラフ生データの絶対時刻変換専用に使う。
 */
const GRAPH_TIME_OFFSET_MINUTES = 21564000;

function keepaMinuteToUnixSecForGraph(keepaMinute) {
  return (keepaMinute + GRAPH_TIME_OFFSET_MINUTES) * 60;
}

/**
 * 点列(時刻昇順)を最大maxPoints点まで間引く。
 * 最初と最後の点は必ず残し、間は等間隔なインデックスで抽出する。
 * @param {Array} points
 * @param {number} maxPoints
 */
function decimatePoints(points, maxPoints) {
  const n = points.length;
  if (n <= maxPoints) return points;
  if (maxPoints <= 1) return [points[0]];

  const result = [];
  const step = (n - 1) / (maxPoints - 1);
  let lastIndex = -1;
  for (let i = 0; i < maxPoints; i += 1) {
    let idx = Math.round(i * step);
    if (idx <= lastIndex) idx = lastIndex + 1;
    if (idx > n - 1) idx = n - 1;
    result.push(points[idx]);
    lastIndex = idx;
  }
  return result;
}

/**
 * csvの1系列([keepa分, value, keepa分, value, ...]のフラット配列)を
 * [[unixSec, value], ...]に変換する。-1(データなし)もそのまま含める。
 * @param {number[]|null|undefined} csvSeries
 */
function csvSeriesToPoints(csvSeries) {
  if (!Array.isArray(csvSeries) || csvSeries.length < 2) return [];
  const points = [];
  for (let i = 0; i + 1 < csvSeries.length; i += 2) {
    const keepaTime = csvSeries[i];
    const value = csvSeries[i + 1];
    if (typeof keepaTime !== 'number') continue;
    points.push([keepaMinuteToUnixSecForGraph(keepaTime), value]);
  }
  return decimateByAge(points, nowSec());
}

// 現在時刻(unix秒)。テストから固定値を注入できるよう関数に切り出す。
function nowSec() {
  return Math.floor(Date.now() / 1000);
}

/**
 * GRAPH_SERIES_BUCKETSの配分で間引く。新しい区間から順に切り出し、
 * 各区間の中では従来どおり等間隔(先頭・末尾を保持)で間引く。
 * 返り値は時刻昇順。
 * @param {Array<[number, number]>} points 時刻昇順の点列
 * @param {number} now 基準時刻(unix秒)
 */
function decimateByAge(points, now) {
  if (!points.length) return points;

  const result = [];
  // 古い区間から順に詰めることで、結果は時刻昇順のまま組み立てられる。
  for (let i = GRAPH_SERIES_BUCKETS.length - 1; i >= 0; i -= 1) {
    const bucket = GRAPH_SERIES_BUCKETS[i];
    // この区間が受け持つ時間範囲 [from, to)。
    // fromは自身のmaxAgeDays(nullなら下限なし)、toは1つ新しい区間の下限
    // (最新区間は上限なし=未来日付の点も拾う)。
    const from = bucket.maxAgeDays === null ? -Infinity : now - bucket.maxAgeDays * 86400;
    const newerBucket = i > 0 ? GRAPH_SERIES_BUCKETS[i - 1] : null;
    const to = newerBucket ? now - newerBucket.maxAgeDays * 86400 : Infinity;
    const slice = points.filter((p) => p[0] >= from && p[0] < to);
    result.push(...decimatePoints(slice, bucket.maxPoints));
  }
  return result;
}

/**
 * Keepa Product(history=1で取得したもの)のcsv配列から、
 * グラフ描画用の生データ7系列(amazon/new/used/rank/newCount/usedCount/collectibleCount)を抽出する。
 * @param {object|null|undefined} product Keepa Product Object
 * @returns {{amazon: Array<[number, number]>, new: Array<[number, number]>, used: Array<[number, number]>, rank: Array<[number, number]>, newCount: Array<[number, number]>, usedCount: Array<[number, number]>, collectibleCount: Array<[number, number]>}}
 */
function extractGraphSeries(product) {
  const csv = product && product.csv;
  const result = { amazon: [], new: [], used: [], rank: [], newCount: [], usedCount: [], collectibleCount: [] };
  if (!Array.isArray(csv)) return result;
  for (const key of Object.keys(GRAPH_SERIES_CSV_INDEX)) {
    result[key] = csvSeriesToPoints(csv[GRAPH_SERIES_CSV_INDEX[key]]);
  }
  return result;
}

/**
 * Keepa Product.releaseDate(int)をアプリ契約のISO日付文字列("YYYY-MM-DD")に変換する。
 * Keepaのreleasedateは YYYY / YYYYMM / YYYYMMDD のいずれかの桁数(公式Java SDK Product.java記載)で、
 * -1は取得不可を表す。日単位まで判明している(8桁)場合のみSP-APIと同形式のISO文字列に整形して返す。
 * 年のみ・年月のみ(4桁/6桁)は日が確定しないためアプリの表示契約(ISO日付文字列パース)に乗せられず、nullにする。
 * @param {number|null|undefined} releaseDateInt
 * @returns {string|null}
 */
function mapKeepaReleaseDate(releaseDateInt) {
  if (typeof releaseDateInt !== 'number' || releaseDateInt < 0) return null;
  const str = String(releaseDateInt);
  if (str.length !== 8) return null;
  const year = str.slice(0, 4);
  const month = str.slice(4, 6);
  const day = str.slice(6, 8);
  return `${year}-${month}-${day}`;
}

/**
 * getProductの結果を /api/search 契約(第1段階、offersなし)にマッピングする。
 * @param {object} product Keepa Product Object
 */
function mapProductToSearchResult(product) {
  if (!product) return null;

  const current = (product.stats && product.stats.current) || [];
  const salesRank = normalizePrice(current[CSV_TYPE.SALES]);
  const newPrice = normalizePrice(current[CSV_TYPE.NEW]);
  const usedPrice = normalizePrice(current[CSV_TYPE.USED]);
  // KeepaのLISTPRICE(stats.current[4])も税抜の生値であることを実データで確認済み
  // (SP-APIのattributes.list_priceと完全一致)。SP-API経路(extractListPriceJpy)と同じく
  // 消費税10%で税込換算する(書籍は軽減税率の対象外のため一律10%でよい)。
  const listPrice = toTaxIncludedJpy(normalizePrice(current[CSV_TYPE.LISTPRICE]));
  // 出品者数。0件は有効値のためnormalizePrice(-1のみnull)を使う。
  const sellerCounts = {
    new: normalizePrice(current[CSV_TYPE.COUNT_NEW]),
    used: normalizePrice(current[CSV_TYPE.COUNT_USED]),
  };
  const releaseDate = mapKeepaReleaseDate(product.releaseDate);

  return {
    asin: product.asin || null,
    title: product.title || null,
    imageUrl: resolveImageUrl(product),
    salesRank,
    listPrice,
    releaseDate,
    brand: normalizeBrand(product.brand),
    sellerCounts,
    // 以下2つは追加フィールド(旧アプリは無視する)。
    feeInfo: extractFeeInfo(product),
    // 送料込み最安値。出品者出荷(送料別)と FBA(送料込み)の安い方。
    landedPrices: {
      new: minValid(current, [CSV_TYPE.NEW_FBM_SHIPPING, CSV_TYPE.NEW_FBA]),
      used: minValid(current, [
        CSV_TYPE.USED_NEW_SHIPPING,
        CSV_TYPE.USED_VERY_GOOD_SHIPPING,
        CSV_TYPE.USED_GOOD_SHIPPING,
        CSV_TYPE.USED_ACCEPTABLE_SHIPPING,
      ]),
    },
    prices: {
      cart: null, // BuyBox取得には追加トークンが必要なため第1段階ではnull
      new: newPrice,
      used: usedPrice,
      points: { cart: null, new: null, used: null },
    },
  };
}

/**
 * Keepaグラフ画像を取得する(プロキシ用)。
 * GET /graphimage?key=&domain=5&asin=&salesrank=1&amazon=1&new=1&used=1&range=90&width=1000&height=400
 * @param {string} asin
 * @param {number} [range] グラフ期間(日数)。省略時は90。
 * @returns {Promise<{buffer: Buffer, contentType: string}>}
 */
async function getGraphImage(asin, range, options) {
  const apiKey = getApiKey();
  if (!apiKey) {
    const err = new Error('keepa_api_key_missing');
    err.code = 'keepa_api_key_missing';
    throw err;
  }

  const opts = options || {};
  const query = new URLSearchParams({
    key: apiKey,
    domain: String(JP_DOMAIN_ID),
    asin,
    salesrank: '1',
    amazon: '1',
    new: '1',
    used: '1',
    range: String(range || 90),
    // Keepaのフォント・線幅はピクセル固定のため、大きなキャンバスで取ると画面上で文字が極小になる。
    // iPhoneの表示幅(約1100px)より小さめに取り、画面幅へ拡大表示させることで文字・線を相対的に大きく見せる。
    width: String(opts.width || 600),
    height: String(opts.height || 300),
  });
  // タイトル・凡例の描画有無。アプリ側で凡例を自前描画する場合は0を指定して
  // プロット領域を横いっぱいに使う。
  if (opts.title != null) query.set('title', String(opts.title));
  if (opts.legend != null) query.set('legend', String(opts.legend));
  const url = `${KEEPA_BASE_URL}/graphimage?${query.toString()}`;

  let res;
  try {
    res = await fetch(url);
  } catch (err) {
    const wrapped = new Error(`keepa_request_failed: ${err.message}`);
    wrapped.code = 'keepa_request_failed';
    throw wrapped;
  }

  if (res.status === 429) {
    const err = new Error('keepa_tokens_exhausted');
    err.code = 'keepa_tokens_exhausted';
    throw err;
  }

  if (!res.ok) {
    const text = await res.text().catch(() => '');
    const err = new Error(`keepa_request_failed: ${res.status} ${text}`);
    err.code = 'keepa_request_failed';
    err.status = res.status;
    throw err;
  }

  const contentType = res.headers.get('content-type') || 'image/png';
  const arrayBuffer = await res.arrayBuffer();
  return { buffer: Buffer.from(arrayBuffer), contentType };
}

module.exports = {
  extractFeeInfo,
  JP_DOMAIN_ID,
  CSV_TYPE,
  getApiKey,
  normalizePrice,
  buildImageUrl,
  resolveImageUrl,
  getProduct,
  getTokenStatus,
  mapKeepaReleaseDate,
  mapProductToSearchResult,
  getGraphImage,
  extractGraphSeries,
};
