'use strict';

const crypto = require('crypto');

const { MiniRouter } = require('./miniRouter');
const { convertCode, CODE_TYPES } = require('./instore/convert');
const { LruCache } = require('./cache');
const { SharedCache } = require('./sharedCache');
const pricing = require('./spapi/pricing');
const spapiAuth = require('./spapi/auth');
const oauth = require('./oauth');
const keepa = require('./keepa/client');
const deviceQuota = require('./deviceQuota');
const keepaThrottle = require('./keepaThrottle');
const keepaTokenAlert = require('./keepaTokenAlert');
const keepaCoalesce = require('./keepaCoalesce');
const ipRateLimit = require('./ipRateLimit');
const admobSsv = require('./admobSsv');
const listings = require('./spapi/listings');
const batteryDeclaration = require('./batteryDeclaration');
const billing = require('./billing/service');
const spapiClient = require('./spapi/client');

/**
 * グラフ生データ(/api/graph-data)のTTL。既定6時間。
 * Keepaの価格履歴は日次に近い粒度で、1時間キャッシュは共有トークンを無駄に消費するだけだった
 * (グラフは「現在価格」ではなく履歴の表示であり、直近数時間の欠落は判断を誤らせない)。
 * 検索結果(価格そのもの)のTTL(KEEPA_CACHE_TTL_MS=30分)とは意図的に別にしている。
 * 環境変数で調整可能(デプロイのみで変えられるようにする。KVまでは要らないと判断)。
 */
const GRAPH_CACHE_TTL_MS = parseInt(process.env.GRAPH_CACHE_TTL_MS, 10) > 0
  ? parseInt(process.env.GRAPH_CACHE_TTL_MS, 10)
  : 6 * 60 * 60 * 1000;

/**
 * 検索結果キャッシュ。Keepa経路(`keepa:`接頭辞)だけをコロケーション共有のL2へ載せる。
 * SP-API経路はキーに利用者の認証情報ハッシュを含む個人ごとの結果で、しかも共有Keepa
 * トークンを消費しない(各自のAmazon枠)ため、共有キャッシュへ出す利点が無い。
 */
const searchCache = new SharedCache({
  name: 'search',
  ttlMs: 5 * 60 * 1000,
  maxSize: 500,
  shouldShare: (key) => key.startsWith('keepa:'),
});
// グラフ画像(/api/graph): 1時間キャッシュ。現行アプリは/api/graph-dataで生データを取得して
// 端末側で描画するためこのエンドポイントは呼ばれない。共有L2へ載せる価値が無いのでL1のまま残す。
const graphCache = new LruCache({ ttlMs: 60 * 60 * 1000, maxSize: 200 });
// グラフ生データ: 共有L2あり(Keepa共有トークンを最も節約できる経路)。
const graphDataCache = new SharedCache({ name: 'graphdata', ttlMs: GRAPH_CACHE_TTL_MS, maxSize: 200 });
const adsConfigCache = new LruCache({ ttlMs: 60 * 1000, maxSize: 2 }); // 広告配信設定(iOS用・Android用の2枠): 60秒キャッシュ(KV読み取り抑制)
const noticeCache = new LruCache({ ttlMs: 60 * 1000, maxSize: 1 }); // 障害告知: 60秒キャッシュ(KV読み取り抑制。KV書き換え後、最大60秒は古い告知が配信され得る=ads設定と同じ挙動)

/**
 * /api/graph-dataのキャッシュキー。respondKeepaSearchResultでの先入れとエンドポイント本体で
 * 同一キーになるよう共通化する。
 */
function graphDataCacheKey(asin) {
  return `graphdata:${asin}`;
}

/**
 * Keepa経路の結果は長め(30分)にキャッシュする。
 * KeepaはサーバーのAPIキー(共有コスト・トークン制)を消費するため、
 * 同一コードの再検索での再取得を抑える。SP-API経路はBYO(各自の枠)のため既定TTL(5分)のまま。
 */
const KEEPA_CACHE_TTL_MS = 30 * 60 * 1000;

const router = new MiniRouter(billing.authorize);
billing.register(router);

// Amazon.co.jp本体のセラーID。出品者一覧でAmazon自身の在庫を判別するために使う
// (実データで確認: 販売元がAmazon.co.jpの商品ページにこのmerchantIdが出現する)。
const AMAZON_JP_SELLER_ID = 'AN1VRQENFRJN5';

const SPAPI_CREDENTIALS_MISSING_MESSAGE = 'SP-API連携またはサーバーのKeepa設定が必要です';
const PLAN_REQUIRED_MESSAGE = 'この機能はProプランでご利用いただけます。';
const SPAPI_LINK_REQUIRED_MESSAGE = '出品にはSP-API連携が必要です。設定タブでAmazon連携を行ってください。';
const SELLER_ID_REQUIRED_MESSAGE = '出品にはAmazon連携のやり直しが必要です。設定タブでAmazon連携を行い直してください。';

/**
 * 出品系APIが受理するconditionType(Listings Items APIのcondition_type値)。
 * アプリの出品フォームと同じ5種(新品+中古4種)を受理する。
 */
const LISTING_CONDITION_TYPES = [
  'new_new',
  'used_like_new',
  'used_very_good',
  'used_good',
  'used_acceptable',
];

/**
 * 入口で署名とセッションを検証した結果だけを参照する。
 * X-App-Planは一切信用しない。
 */
function isProRequest(headers) {
  return billing.isPro(headers);
}

/**
 * リクエストヘッダーからデバイスID(端末識別子)を取り出す。無ければnull。
 */
function deviceIdOf(headers) {
  const id = headers && (headers['x-device-id'] || headers['X-Device-Id']);
  return id ? String(id) : null;
}

/**
 * デバイスID(X-Device-Id)が必須の経路で、ヘッダーが無いときの応答。
 *
 * 以前はdeviceIdが無い場合を「無制限」として扱っていた(deviceIdを取れないクライアントを
 * 誤ってブロックしないための安全側)。しかしこれは、ヘッダーを付けないだけで無料枠を
 * 無制限に使えるという迂回路そのものだったため必須へ変更した。
 * アプリはKeychain永続のUUID(iOS側DeviceIdentifier)を必ず送るため、
 * 正規クライアントがここで弾かれることはない。
 */
function sendDeviceIdRequired(res) {
  return res.status(400).json({
    error: 'device_id_required',
    message: 'デバイス識別子が取得できませんでした。アプリを再起動してお試しください。',
  });
}

/**
 * クライアントIPを取り出す。CloudflareがCF-Connecting-IPを必ず付与する。
 * Node/Render経由やテストでは存在しないためnullになり、その場合レート制限は素通しする
 * (Workers本番以外は攻撃対象ではないため)。
 */
function clientIpOf(headers) {
  const ip = headers && (headers['cf-connecting-ip'] || headers['CF-Connecting-IP']);
  return ip ? String(ip) : null;
}

/**
 * 定数時間文字列比較。タイミング攻撃(応答時間の差からトークンを1文字ずつ推測される)を防ぐ。
 * crypto.timingSafeEqualは長さが異なるとエラーになるため、先にSHA-256で固定長へ揃えてから
 * 比較する(この方式なら長さの違い自体もタイミングに現れない)。oauth.jsのHMAC検証と
 * 同じ「タイミングセーフに倒す」方針。
 */
function timingSafeEqualString(a, b) {
  const ah = crypto.createHash('sha256').update(String(a)).digest();
  const bh = crypto.createHash('sha256').update(String(b)).digest();
  return crypto.timingSafeEqual(ah, bh);
}

/**
 * 開発者向け管理操作(X-Admin-Token)の認証。ADMIN_TOKEN未設定なら常にfalse
 * (フェイルクローズ。OAUTH_STATE_SECRET未設定時に/oauth/loginを503にするのと同じ方針で、
 * 秘密鍵が無い状態で「誰でも通す」側に倒さない)。
 */
function isAdminAuthorized(headers) {
  const configured = process.env.ADMIN_TOKEN;
  if (!configured) return false;
  const provided = headers && (headers['x-admin-token'] || headers['X-Admin-Token']);
  if (!provided) return false;
  return timingSafeEqualString(String(provided), configured);
}

/** IPレート制限に掛かったときの応答(429)。 */
function sendRateLimited(res, retryAfterSec) {
  return res.status(429).json({
    error: 'rate_limited',
    message: 'アクセスが集中しています。しばらく時間を空けてお試しください。',
    retryAfterSec: retryAfterSec || 60,
  });
}

/**
 * 非Proリクエスト専用: res.json()呼び出し時にquotaフィールドを注入するよう
 * res.jsonを差し替える。respondKeepaSearchResult/graph-dataのフェッチ後のres.json呼び出し
 * (成功・エラー問わず)を変更せずに済ませるため、resオブジェクト自体を差し替えるのではなく
 * jsonメソッドだけ一時的に上書きする(resはリクエストごとに新規生成されるため他リクエストへの
 * 影響はない)。
 * deviceQuota.computeQuota/tryConsumeがDO経由の非同期I/Oになったため、res.json呼び出し時点で
 * 都度計算することはできない(res.jsonは同期メソッドのまま維持したいため)。代わりに、
 * 呼び出し側が既に確定させたquotaのスナップショットを引数で渡す方式にしている
 * (消費した経路ではtryConsumeの戻り値result.quotaをそのまま渡せば、DOへの追加アクセスなしで済む)。
 * quotaがnull(DO障害で残量不明)のときは何も注入しない。クライアントはサーバーが返した
 * quotaで自分のローカル残量を上書きする設計のため、不明な状態で誤った値を載せるより
 * 「載せない=クライアントのローカル値を維持させる」方が安全なため。
 * @param {object} res
 * @param {object|null} quota deviceQuota.computeQuota/tryConsume/grantAdの戻り値のquota
 */
function attachQuota(res, quota) {
  if (!quota) return res;
  const originalJson = res.json;
  res.json = (body) => originalJson.call(res, { ...body, quota });
  return res;
}

/**
 * 出品系API共通ゲート: Pro + BYOトークン(X-Spapi-Refresh-Token)+ sellerId(X-Spapi-Seller-Id)必須。
 * .envのLWA_REFRESH_TOKENにはフォールバックしない(他人のsellerで出品してしまう事故防止)。
 * sellerIdはSellers APIには含まれず取得不可能なため、OAuth認可時のコールバック
 * (selling_partner_id)でアプリが受け取り保持した値をこのヘッダーで送ってもらう方式にしている。
 * 通過時はsellerId込みのcredentialsを返し、弾いた場合はresへ403/503を書き込んでnullを返す。
 *
 * かつては「Amazon連携で7日間Proお試し」(sellerTrial.js。出品者ID単位のwrite-once)が有効な
 * 場合もここだけは通していたが、App Store審査のGuideline 5.6(有料機能を外部アカウントの
 * 連携と引き換えに無料開放している、との指摘)を受けて2026-08-21に廃止した。無料体験は
 * StoreKitの導入オファー(7日間無料)へ移し、その期間中は通常のサブスク加入者として
 * 署名検証済みのAPI利用資格を送るため、このゲートはPro判定だけを参照する。
 */
async function requireProByoCredentials(req, res) {
  const sellerId =
    req.headers && (req.headers['x-spapi-seller-id'] || req.headers['X-Spapi-Seller-Id']);
  const headerToken =
    req.headers && (req.headers['x-spapi-refresh-token'] || req.headers['X-Spapi-Refresh-Token']);

  if (!isProRequest(req.headers)) {
    res.status(403).json({ error: 'plan_required', message: PLAN_REQUIRED_MESSAGE });
    return null;
  }
  if (!headerToken) {
    res.status(403).json({ error: 'spapi_link_required', message: SPAPI_LINK_REQUIRED_MESSAGE });
    return null;
  }
  const credentials = resolveSpApiCredentials(req.headers);
  if (!credentials) {
    // clientId/clientSecret未設定(サーバー構成不備)。
    res.status(503).json({ error: 'spapi_credentials_missing', message: SPAPI_CREDENTIALS_MISSING_MESSAGE });
    return null;
  }
  if (!sellerId) {
    res.status(403).json({ error: 'seller_id_required', message: SELLER_ID_REQUIRED_MESSAGE });
    return null;
  }
  return { ...credentials, sellerId };
}

/**
 * Listings Restrictions API応答をアプリ向けに要約する。
 * restrictionsが1件でもあれば制限あり。理由メッセージは全件を改行連結し、
 * 解除申請リンクは最初に見つかったlinks[].resourceを使う。
 */
function summarizeRestrictions(response) {
  const restrictions = (response && response.restrictions) || [];
  if (!Array.isArray(restrictions) || !restrictions.length) {
    return { restricted: false, message: null, approvalUrl: null };
  }
  const reasons = restrictions.flatMap((r) => (r && r.reasons) || []);
  const messages = reasons.map((r) => r && r.message).filter(Boolean);
  const links = reasons.flatMap((r) => (r && r.links) || []);
  const firstLink = links.find((l) => l && l.resource);
  return {
    restricted: true,
    message: messages.length ? messages.join('\n') : '出品制限があります。',
    approvalUrl: firstLink ? firstLink.resource : null,
  };
}

// SKUの許容形式: 英数字とハイフン・ドット・アンダースコア、1〜40文字(Amazonの一般的なSKU制約に合わせる)。
const SKU_PATTERN = /^[A-Za-z0-9._-]{1,40}$/;

/**
 * POST /api/listings が受理するfulfillmentChannel値。
 * DEFAULT=自己発送(従来通り)、AMAZON_JP=FBA(納品プラン作成は別途セラーセントラルで行う)。
 */
const FULFILLMENT_CHANNELS = ['DEFAULT', 'AMAZON_JP'];

// batteryInput.energy の単位ごとの範囲。
const BATTERY_ENERGY_RANGES = {
  watt_hours: [0.01, 100],
  milliampere_hour: [1, 30000],
};

const isPlainObject = (x) => typeof x === 'object' && x !== null && !Array.isArray(x);

/**
 * dangerousGoods.batteryInput(アプリで入力した電池の値)を検証し、知っているキーだけ返す。
 * 入力値はログに出さない。
 * @returns {{ok:true, value:object}|{ok:false, message:string}}
 */
function validateBatteryInput(raw) {
  if (!isPlainObject(raw)) return { ok: false, message: 'dangerousGoods.batteryInputはオブジェクトで指定してください' };
  const value = {};
  for (const key of ['batteryCount', 'ionCells']) {
    const n = raw[key];
    if (n === undefined || n === null) continue;
    if (!Number.isInteger(n) || n < 1 || n > 20) {
      return { ok: false, message: `dangerousGoods.batteryInput.${key}は1〜20の整数で指定してください` };
    }
    value[key] = n;
  }
  const { energy } = raw;
  if (energy !== undefined && energy !== null) {
    if (!isPlainObject(energy) || !Object.keys(BATTERY_ENERGY_RANGES).includes(energy.unit)) {
      return {
        ok: false,
        message: 'dangerousGoods.batteryInput.energy.unitは watt_hours / milliampere_hour のいずれかを指定してください',
      };
    }
    const [min, max] = BATTERY_ENERGY_RANGES[energy.unit];
    if (!Number.isFinite(energy.value) || energy.value < min || energy.value > max) {
      return { ok: false, message: `dangerousGoods.batteryInput.energy.valueは${min}〜${max}の数値で指定してください` };
    }
    value.energy = { value: energy.value, unit: energy.unit };
  }
  return { ok: true, value };
}

/**
 * POST /api/listings の入力を検証する。
 * @param {object} body リクエストボディ
 * @returns {{ok:true, value:object}|{ok:false, message:string}}
 */
function validateListingInput(body) {
  const asin = String((body && body.asin) || '').trim();
  const sku = String((body && body.sku) || '').trim();
  const conditionType = String((body && body.conditionType) || '').trim();
  const price = body && body.price;
  const quantity = body && body.quantity;
  const conditionNote = String((body && body.conditionNote) || '');
  const fulfillmentChannelRaw = body && body.fulfillmentChannel;
  const fulfillmentChannel =
    fulfillmentChannelRaw === undefined || fulfillmentChannelRaw === null || fulfillmentChannelRaw === ''
      ? 'DEFAULT'
      : String(fulfillmentChannelRaw).trim();

  if (!asin) return { ok: false, message: 'asinは必須です' };
  if (!SKU_PATTERN.test(sku)) return { ok: false, message: 'skuは英数字と-._の1〜40文字で指定してください' };
  if (!LISTING_CONDITION_TYPES.includes(conditionType)) {
    return { ok: false, message: `conditionTypeは ${LISTING_CONDITION_TYPES.join(' / ')} のいずれかを指定してください` };
  }
  if (!Number.isInteger(price) || price <= 0) return { ok: false, message: 'priceは1以上の整数(円)で指定してください' };
  if (!Number.isInteger(quantity) || quantity <= 0) return { ok: false, message: 'quantityは1以上の整数で指定してください' };
  if (!FULFILLMENT_CHANNELS.includes(fulfillmentChannel)) {
    return { ok: false, message: `fulfillmentChannelは ${FULFILLMENT_CHANNELS.join(' / ')} のいずれかを指定してください` };
  }

  // 危険物・電池の申告(任意。旧バージョンのアプリは送らない)。FBA出品ではAmazonが
  // 「危険物規制」「電池本体、電池が必要な商品」を必須とするため、新しいアプリは常に送る。
  let dangerousGoods;
  const dgRaw = body && body.dangerousGoods;
  if (dgRaw !== undefined && dgRaw !== null) {
    const hazmat = dgRaw && dgRaw.hazmat;
    const batteries = dgRaw && dgRaw.batteries;
    if (!['none', 'applicable'].includes(hazmat)) {
      return { ok: false, message: 'dangerousGoods.hazmatは none / applicable のいずれかを指定してください' };
    }
    if (!['none', 'required'].includes(batteries)) {
      return { ok: false, message: 'dangerousGoods.batteriesは none / required のいずれかを指定してください' };
    }
    dangerousGoods = { hazmat, batteries };

    // 電池の申告(任意)。batteriesIncludedを送らないアプリには従来どおりの動きをする。
    const { batteriesIncluded, cellComposition } = dgRaw;
    if (batteriesIncluded !== undefined && batteriesIncluded !== null && typeof batteriesIncluded !== 'boolean') {
      return { ok: false, message: 'dangerousGoods.batteriesIncludedは true / false で指定してください' };
    }
    if (cellComposition !== undefined && cellComposition !== null && typeof cellComposition !== 'string') {
      return { ok: false, message: 'dangerousGoods.cellCompositionは文字列で指定してください' };
    }
    const { hazmatConfirmed } = dgRaw;
    if (hazmatConfirmed !== undefined && hazmatConfirmed !== null && typeof hazmatConfirmed !== 'boolean') {
      return { ok: false, message: 'dangerousGoods.hazmatConfirmedは true / false で指定してください' };
    }
    let batteryInput;
    if (dgRaw.batteryInput !== undefined && dgRaw.batteryInput !== null) {
      const checked = validateBatteryInput(dgRaw.batteryInput);
      if (!checked.ok) return checked;
      batteryInput = checked.value;
    }
    if (typeof batteriesIncluded === 'boolean') {
      dangerousGoods.batteriesIncluded = batteriesIncluded;
      dangerousGoods.cellComposition = cellComposition;
      if (batteryInput) dangerousGoods.batteryInput = batteryInput;
      // キーが無い(古いアプリ)と false(未選択)を区別するため、指定があるときだけ入れる。
      if (typeof hazmatConfirmed === 'boolean') dangerousGoods.hazmatConfirmed = hazmatConfirmed;
    }
  }

  return { ok: true, value: { asin, sku, conditionType, price, quantity, conditionNote, fulfillmentChannel, dangerousGoods } };
}

// カタログ上の電池・危険物情報の短期キャッシュ(ASIN単位・約1時間)。一括出品で同じASINを
// 続けて出すときにSP-APIを叩き直さないため。成功した結果だけ保存する(失敗は毎回やり直す)。
const DANGEROUS_GOODS_CACHE_TTL_MS = 60 * 60 * 1000;
const dangerousGoodsCache = new Map();

// 返す値は内部用(details を含む)。応答には toPublicDangerousGoods を通す。
async function lookupDangerousGoods(asin, credentials) {
  const hit = dangerousGoodsCache.get(asin);
  if (hit && hit.expiresAt > Date.now()) return hit.value;
  const response = await pricing.getCatalogItemDangerousGoods(asin, credentials);
  const value = {
    ...summarizeDangerousGoods(response),
    details: batteryDeclaration.parseCatalogBattery(response),
  };
  dangerousGoodsCache.set(asin, { value, expiresAt: Date.now() + DANGEROUS_GOODS_CACHE_TTL_MS });
  return value;
}

function toPublicDangerousGoods({ details, ...summary }) {
  return { ...summary, battery: batteryDeclaration.publicBattery(details) };
}

const DANGEROUS_GOODS_CATALOG_MESSAGE =
  'Amazonのカタログ上、電池・危険物を含む商品です。セラーセントラルから出品してください。';

const DANGEROUS_GOODS_UNSUPPORTED_MESSAGE =
  '電池・危険物を含む商品はアプリからFBA出品できません。セラーセントラルから出品してください。';

/**
 * カタログ情報から電池・危険物の注意表示が必要そうなproductType(ヒューリスティック・未検証)。
 * 電池を使う商品が多いカテゴリで、カタログに申告属性が無いときだけ「確認してください」の
 * 注意を出すために使う。網羅性や正確なproductType名は実機で未確認。
 */
const BATTERY_PRONE_PRODUCT_TYPES = new Set([
  'HEADPHONES',
  'CELLULAR_PHONE',
  'CONSUMER_ELECTRONICS',
  'PERSONAL_CARE_APPLIANCE',
  'VIDEO_GAME_HARDWARE',
  'CAMERA_DIGITAL',
  'TOY',
  'FLASHLIGHT',
  'WATCH',
  'HAIR_DRYER',
  'ELECTRIC_TOOTHBRUSH',
  'PORTABLE_ELECTRONIC_DEVICE',
  'ELECTRONIC_DEVICE',
]);

/**
 * getCatalogItem応答から電池・危険物情報を要約する。
 * 属性が無い(null)ことと「無い」(false/not_applicable)ことは区別する。
 */
function summarizeDangerousGoods(response) {
  const attributes = (response && response.attributes) || {};
  const firstValue = (arr) => (Array.isArray(arr) && arr[0] ? arr[0].value : undefined);

  let batteriesRequired = null;
  const req = firstValue(attributes.batteries_required);
  if (typeof req === 'boolean') {
    batteriesRequired = req;
  } else if (Array.isArray(attributes.batteries_included) && attributes.batteries_included.length) {
    // batteries_requiredが無くても「電池付属」の記載があれば電池ありとして扱う。
    batteriesRequired = true;
  }

  let hazmat = null;
  // 「不明」は該当とは限らないため、新しいアプリが利用者に選んでもらえるように区別する。
  let hazmatUnknown = false;
  const hz = attributes.supplier_declared_dg_hz_regulation;
  if (Array.isArray(hz) && hz.length) {
    const values = hz.map((x) => x && x.value).filter(Boolean);
    if (values.length) {
      hazmat = values.every((v) => v === 'not_applicable') ? 'not_applicable' : 'applicable';
      hazmatUnknown =
        values.includes('unknown') && values.every((v) => v === 'unknown' || v === 'not_applicable');
    }
  }

  const types = (response && response.productTypes) || [];
  const productType = (Array.isArray(types) && types[0] && types[0].productType) || null;
  const caution =
    (batteriesRequired === null || hazmat === null) &&
    productType !== null &&
    BATTERY_PRONE_PRODUCT_TYPES.has(productType);
  return { batteriesRequired, hazmat, hazmatUnknown, productType, caution };
}

/**
 * putListingsItemのリクエストボディを組み立てる(spec準拠・PRODUCT/LISTING_OFFER_ONLY固定)。
 * conditionNoteが空のときはcondition_note属性自体を含めない。
 * fulfillmentChannelがAMAZON_JP(FBA)のときはquantityを送らない
 * (FBA在庫は納品数で決まるため。DEFAULT(自己発送)は従来通りquantity付き)。
 * @param {{asin:string, conditionType:string, price:number, quantity:number, conditionNote:string, fulfillmentChannel:string}} input
 * @param {string} marketplaceId
 * @param {object} [declaration] 電池の申告(batteriesIncludedを送るアプリのみ)
 */
function buildListingItemBody(input, marketplaceId, declaration) {
  const fulfillmentAvailability =
    input.fulfillmentChannel === 'AMAZON_JP'
      ? [{ fulfillment_channel_code: 'AMAZON_JP' }]
      : [{ fulfillment_channel_code: 'DEFAULT', quantity: input.quantity }];
  const attributes = {
    merchant_suggested_asin: [{ value: input.asin, marketplace_id: marketplaceId }],
    condition_type: [{ value: input.conditionType, marketplace_id: marketplaceId }],
    purchasable_offer: [
      {
        currency: 'JPY',
        marketplace_id: marketplaceId,
        our_price: [{ schedule: [{ value_with_tax: input.price }] }],
      },
    ],
    fulfillment_availability: fulfillmentAvailability,
  };
  if (input.conditionNote) {
    attributes.condition_note = [
      { language_tag: 'ja_JP', value: input.conditionNote, marketplace_id: marketplaceId },
    ];
  }
  // FBAでは危険物規制・電池の申告が必須(未送信だとAmazonが「必須ですが入力されていません」で拒否する)。
  // 自己発送(DEFAULT)は従来どおり送らない。
  if (input.fulfillmentChannel === 'AMAZON_JP' && input.dangerousGoods) {
    attributes.supplier_declared_dg_hz_regulation = [
      { value: 'not_applicable', marketplace_id: marketplaceId },
    ];
    Object.assign(
      attributes,
      batteryDeclaration.buildBatteryAttributes(declaration || { type: 'none' }, marketplaceId)
    );
  }
  return {
    productType: 'PRODUCT',
    requirements: 'LISTING_OFFER_ONLY',
    attributes,
  };
}

/**
 * リクエストヘッダーからSP-API(LWA)認証情報を解決する。
 * clientId / clientSecret は常にサーバーの .env (LWA_CLIENT_ID / LWA_CLIENT_SECRET) を使用する
 * (ヘッダーは一切見ない。アプリ配布用のOAuthフローに一本化したため)。
 * refreshToken のみ、ヘッダー(X-Spapi-Refresh-Token)を優先し、
 * 無ければ .env (LWA_REFRESH_TOKEN) にフォールバックする(利用者ごとの部分オーバーライド)。
 * いずれか一つでも欠ければnull。
 */
function resolveSpApiCredentials(headers) {
  const clientId = process.env.LWA_CLIENT_ID || null;
  const clientSecret = process.env.LWA_CLIENT_SECRET || null;
  const refreshToken =
    (headers && (headers['x-spapi-refresh-token'] || headers['X-Spapi-Refresh-Token'])) ||
    process.env.LWA_REFRESH_TOKEN ||
    null;

  if (!clientId || !clientSecret || !refreshToken) return null;
  return { clientId, clientSecret, refreshToken };
}

/**
 * リクエストヘッダーから利用者自身のKeepa APIキー(BYO)を解決する。
 * ヘッダー(X-Keepa-Key、trim後に非空)があればそれを優先し、無ければサーバーの
 * .env(KEEPA_API_KEY、keepa.getApiKey())にフォールバックする。どちらも無ければnull。
 * BYOキーを使う目的は、Keepaグラフ取得の消費先を「サーバー共有のトークン」から
 * 「利用者自身のトークン」へ切り替えること(PriceHistoryChartViewの5秒待ちが不要になる)。
 */
function resolveKeepaApiKey(headers) {
  const headerKey = headers && (headers['x-keepa-key'] || headers['X-Keepa-Key']);
  const trimmed = headerKey ? String(headerKey).trim() : '';
  if (trimmed) return trimmed;
  return keepa.getApiKey();
}

/** BYO Keepaキー(X-Keepa-Key)が付いたリクエストか。BYOは本人の枠を使うためスロットル対象外。 */
function hasByoKeepaKey(headers) {
  const headerKey = headers && (headers['x-keepa-key'] || headers['X-Keepa-Key']);
  return Boolean(headerKey && String(headerKey).trim());
}

/** スロットル拒否(残量0による即時拒否)・Keepa枯渇時の共通レスポンス(設計書§2.1・§8。文言は正確にこの通りとする)。 */
const KEEPA_BUSY_MESSAGE = '混み合っているので時間を空けてお試しください。';
function sendKeepaBusy(res) {
  return res.status(429).json({ error: 'keepa_busy', message: KEEPA_BUSY_MESSAGE });
}

/** 無料枠ユニット切れ時の共通メッセージ(KEEPA_BUSY_MESSAGEと同じく文言は正確にこの通りとする)。 */
const QUOTA_EXCEEDED_MESSAGE = '本日の無料スキャン上限に達しました。';

/**
 * X-Keepa-Demoヘッダー(非空)が付いたリクエストか。デモモードでは、スロットルの
 * 判定(許可/適応ブレーキによる遅延/お断り。キューは無い)だけを本番と隔離された
 * 'demo'インスタンスに対して行う(hasByoKeepaKey/hasKeepaDebugHeaderと同じ形)。
 */
function hasKeepaDemoHeader(headers) {
  const headerValue = headers && (headers['x-keepa-demo'] || headers['X-Keepa-Demo']);
  return Boolean(headerValue && String(headerValue).trim());
}

/**
 * このリクエストが使うべきスロットルのインスタンス名を返す。
 * X-Keepa-Demoが付いていれば'demo'(本番の共有インスタンスには一切影響しない隔離された
 * インスタンス)、無ければ従来通り'global'。
 *
 * ただしX-Keepa-Demoだけで'demo'へ切り替えると、共有Keepaキーを実際に消費する
 * リクエスト(BYOキー無し)がヘッダー1つで本番の共有スロットル(global。毎分5トークン)を
 * 丸ごと迂回できてしまう(demoは別のトークン残量を持つため実質無制限。かつ
 * fetchKeepaProductCoalescedはisDemoのとき残量報告もしないため、本番側の推定が
 * 実消費と食い違い正規ユーザーが429で締め出される)。BYOキー(X-Keepa-Key)を
 * 提示している利用者は自分のKeepaキーを消費するだけで共有キーには一切触れないため、
 * デモ経路へ逃がしても実害が無い。そこで「X-Keepa-Demoが付いていて、かつBYOキーも
 * 提示されている」ときだけ'demo'を返し、BYOキーが無ければ(=共有キーを消費する
 * リクエストであれば)常に'global'を返す。
 */
function keepaThrottleInstanceFor(headers) {
  return hasKeepaDemoHeader(headers) && hasByoKeepaKey(headers) ? 'demo' : 'global';
}

/**
 * X-Keepa-Debugヘッダー(非空)が付いたリクエストか。開発者が実行時にスロットルの
 * 内部状態(待ち時間・推定残量など)をアプリ上で見るためのデバッグ機能を有効化する
 * (hasByoKeepaKeyと同じ形)。
 */
function hasKeepaDebugHeader(headers) {
  const headerValue = headers && (headers['x-keepa-debug'] || headers['X-Keepa-Debug']);
  return Boolean(headerValue && String(headerValue).trim());
}

/** キャッシュヒットで即返す経路での_keepaDebug(消費なし・待ちなし)。 */
function cacheBypassKeepaDebug() {
  return { bypass: 'cache', waitedMs: 0, allowed: true, reason: null, snapshot: null };
}

/** debugがあれば_keepaDebugを混ぜたコピーを、無ければ元のオブジェクトをそのまま返す。 */
function attachKeepaDebug(body, debug) {
  return debug ? { ...body, _keepaDebug: debug } : body;
}

/**
 * 共有Keepaキーのスロットル許可+Keepa本体呼び出しを1つの単位として扱い、
 * 同一商品への同時リクエストをコアレッシングでまとめる(設計書2026-08-03改訂)。
 * BYOキーはスロットルを経由しない(束ねる意味はあるので、コアレッシング自体は行う)。
 * @param {{instance: string, coalesceKey: string, fetchParams: object,
 *   priority: 'pro'|'free', isByo: boolean, isDemo: boolean}} params
 * @returns {Promise<{product: object, tokensLeft: number|undefined}>}
 */
async function fetchKeepaProductCoalesced({ instance, coalesceKey, fetchParams, priority, isByo, isDemo }) {
  return keepaCoalesce.coalesce(coalesceKey, async () => {
    if (!isByo) {
      const acquired = await keepaThrottle.acquire(priority, instance);
      if (!acquired.allowed) {
        const err = new Error('keepa throttle busy');
        err.code = 'keepa_busy';
        throw err;
      }
    }
    try {
      const result = await keepa.getProduct(fetchParams);
      // 共有キーのときだけ実残量をスロットルへ報告する(BYOキーの残量で共有側の推定を
      // 壊さないようにする)。デモモードのときも報告しない(seedした値を維持するため)。
      if (!isByo && !isDemo && Number.isFinite(result.tokensLeft)) {
        await keepaThrottle.reportTokensLeft(result.tokensLeft, instance);
        // 残量が少ないときだけSlackへ通知(1時間に1回まで)。検索を遅らせない・失敗させないため
        // awaitせず、Workersではwaitを延長するためctx.waitUntilへ渡す(worker.jsがglobalThisへ橋渡し)。
        const alertPromise = keepaTokenAlert.maybeAlertLowTokens(result.tokensLeft);
        const execCtx = globalThis.__execCtx;
        // 同じisolateで並行する別リクエストのctxを指している可能性があり、そのリクエストが
        // 終了済みだとwaitUntilが例外を投げ得るため、ここで握りつぶして検索に影響させない。
        try {
          if (execCtx && typeof execCtx.waitUntil === 'function') execCtx.waitUntil(alertPromise);
        } catch (_) { /* 通知は取りこぼしてよい */ }
      }
      return result;
    } catch (err) {
      if (err.code === 'keepa_tokens_exhausted') {
        // 推定より実残量が少なかった稀なケース。残量0へ補正し、スロットル拒否
        // (残量0による即時拒否)と同じ文言で返す(体験を1種類に揃える。設計書§2.1・§8)。
        if (!isByo && !isDemo) await keepaThrottle.reportExhausted(instance);
        const busyErr = new Error('keepa throttle busy');
        busyErr.code = 'keepa_busy';
        throw busyErr;
      }
      throw err;
    }
  });
}

/**
 * ヘッダーからBYO/デバッグ/デモの各判定を行い、fetchKeepaProductCoalescedを呼ぶ。
 * X-Keepa-Debug有効時のみ実測(waitedMs)とスナップショットを添えたdebug情報を返す。
 *
 * コアレッシングkeyの組み立て方針(隔離の安全設計。設計書§2.1・keepaCoalesce.jsのJSDoc
 * `${instanceName}:${byoKeyOrShared}:${productCode}` に従う):
 * - 必ずinstance('global'/'demo')を含める。デモモード・本番共有が絶対に混ざらないようにするため。
 * - 共有キー(非BYO)は更にpriority('pro'/'free')を含める。含めないと、Proと無料の同時
 *   リクエストが束ねられたとき先着側のpriorityが後着側にも適用されてしまい、
 *   keepaThrottleの適応ブレーキ(§2.6。BRAKE_SAFE_TTE_MIN_PRO=2 vs FREE=10)で
 *   Proが受けるはずの短い安全圏を、無料が先着だと丸ごと失う(その逆も同様)。
 *   トレードオフとして、同一商品への同時Keepa呼び出しが最悪でも「pro用1本+free用1本」の
 *   最大2本まで増えうるが、束ねずにNリクエストがそのまま飛ぶよりは遥かに少なく、
 *   Pro優先という設計意図(§1)を保つ方を優先する。
 * - BYOキーは更に「BYOキー自体のハッシュ」を含める(priorityは含めない: BYOはスロットルを
 *   一切経由しないため、priorityの取り違えという問題自体がそもそも発生しない)。
 *   異なるKeepaキーを持つBYO利用者同士が束ねられると、片方のキーだけが実際にKeepaへ送られ、
 *   もう片方の課金・失敗(無効キーなら502)が無関係な利用者に伝播してしまうため
 *   (credentialsHashPrefixと同じ考え方で、生のAPIキーそのものはキーに含めない)。
 * @param {object} headers
 * @param {{coalesceKey: string, fetchParams: object, priority: 'pro'|'free'}} params
 * @returns {Promise<{product: {product: object, tokensLeft: number|undefined}, debug: object|null}>}
 */
async function fetchKeepaProductWithDebug(headers, { coalesceKey, fetchParams, priority }) {
  // IPレート制限。実際にKeepaを呼ぶ経路だけを対象にするため、この関数の入口で判定する
  // (キャッシュヒットはそもそもここへ到達せず、SP-API経路はこの関数を呼ばない)。
  // BYOキー利用者も対象に含める: BYO判定はヘッダー値の有無だけで決まるため、除外すると
  // デタラメなX-Keepa-Keyを付けるだけで制限を迂回できてしまう。
  // 呼び出し元へはkeepa_busyと同じくerr.code付きの例外で伝える(3箇所のcatchが既にこの形)。
  const rateLimitResult = await ipRateLimit.checkAndCount(clientIpOf(headers));
  if (!rateLimitResult.allowed) {
    const err = new Error('ip rate limited');
    err.code = 'rate_limited';
    err.retryAfterSec = rateLimitResult.retryAfterSec;
    throw err;
  }

  const isByo = hasByoKeepaKey(headers);
  const instance = keepaThrottleInstanceFor(headers);
  // isDemoは「実際にdemoインスタンスを使っているか」であり、instanceの決定結果と揃える
  // (単にhasKeepaDemoHeaderを見てしまうと、BYO無しでX-Keepa-Demoだけ付けたリクエストが
  // instance='global'なのにisDemo=trueと判定され、fetchKeepaProductCoalesced内の
  // 「isDemoのときは残量報告しない」という分岐がglobalインスタンスの残量報告を誤って
  // スキップしてしまう=本番の推定が壊れるため)。
  const isDemo = instance === 'demo';
  const debugEnabled = hasKeepaDebugHeader(headers);

  if (isByo) {
    // isByoがtrueのとき、fetchParams.apiKeyは必ずresolveKeepaApiKey()がX-Keepa-Keyヘッダー
    // (trim後・非空)をそのまま返したもの(hasByoKeepaKeyと同じヘッダーを見て判定しているため)。
    // 生のキーそのものはコアレッシングkeyに含めず、ハッシュ化した値のみを混ぜる。
    const byoKeyHash = keepaByoKeyHashPrefix(fetchParams.apiKey);
    const product = await fetchKeepaProductCoalesced({
      instance, coalesceKey: `${instance}:byo:${byoKeyHash}:${coalesceKey}`, fetchParams, priority, isByo: true, isDemo,
    });
    return {
      product,
      debug: debugEnabled ? { bypass: 'byo', waitedMs: 0, allowed: true, reason: null, snapshot: null } : null,
    };
  }

  if (!debugEnabled) {
    const product = await fetchKeepaProductCoalesced({
      instance, coalesceKey: `${instance}:${priority}:${coalesceKey}`, fetchParams, priority, isByo: false, isDemo,
    });
    return { product, debug: null };
  }

  // 判定直前のスナップショットを取ってから実測する(束ねられて待つ時間も含めて計測する)。
  const snapshot = await keepaThrottle.debugSnapshot(instance);
  const startedAt = Date.now();
  const product = await fetchKeepaProductCoalesced({
    instance, coalesceKey: `${instance}:${priority}:${coalesceKey}`, fetchParams, priority, isByo: false, isDemo,
  });
  const waitedMs = Date.now() - startedAt;
  return { product, debug: { bypass: null, waitedMs, allowed: true, reason: null, snapshot } };
}

/**
 * 認証情報から、キャッシュキーに混ぜて使うためのハッシュ(先頭8文字)を生成する。
 * 異なるアカウント間でキャッシュ結果が混ざらないようにする目的であり、
 * 機密情報そのものをキーに含めない。
 */
function credentialsHashPrefix(credentials) {
  if (!credentials) return 'noauth';
  const hash = crypto
    .createHash('sha256')
    .update(`${credentials.clientId}:${credentials.refreshToken}`)
    .digest('hex');
  return hash.slice(0, 8);
}

/**
 * BYO Keepaキー(X-Keepa-Key)から、コアレッシングkeyに混ぜて使うためのハッシュ(先頭8文字)を
 * 生成する。credentialsHashPrefixと同じ考え方: 異なるKeepaキーを持つBYO利用者同士のリクエストが
 * 同一のin-flight呼び出しへコアレッシングされてしまう事故(片方のキーだけがKeepaへ送られ、
 * 他方の課金・失敗が無関係な利用者に伝播する)を防ぐ目的であり、生のAPIキーそのものは
 * キーに含めない。
 */
function keepaByoKeyHashPrefix(byoKey) {
  const hash = crypto.createHash('sha256').update(String(byoKey || '')).digest('hex');
  return hash.slice(0, 8);
}

/**
 * SP-APIのsearchCatalogItemsレスポンスから、検索に使ったidentifierに対応する
 * 最初のアイテム(summaries/images/salesRanks込み)を抽出する。
 */
function pickCatalogItem(catalogResponse) {
  const items = catalogResponse && catalogResponse.items;
  if (!items || !items.length) return null;
  return items[0];
}

function extractCatalogFields(item) {
  if (!item) {
    return {
      asin: null,
      title: null,
      imageUrl: null,
      salesRank: null,
      listPrice: null,
      releaseDate: null,
      modelNumber: null,
      brand: null,
    };
  }
  const asin = item.asin || null;
  const summary = (item.summaries && item.summaries[0]) || {};
  const title = summary.itemName || null;
  const images = (item.images && item.images[0] && item.images[0].images) || [];
  const imageUrl = images.length ? images[0].link : null;
  const salesRanks = item.salesRanks || [];
  let salesRank = null;
  if (salesRanks.length) {
    const displayRanks = salesRanks[0].displayGroupRanks || salesRanks[0].classificationRanks || [];
    if (displayRanks.length) salesRank = displayRanks[0].rank;
  }
  const listPrice = extractListPriceJpy(item);
  // summaries[0].releaseDateはISO日付文字列("2019-05-30"等)。整形はアプリ側で行うためそのまま渡す。
  const releaseDate = summary.releaseDate || null;
  // 型番。summaries[0].modelNumberが基本だが、無ければpartNumberにフォールバックする
  // (カテゴリによってどちらかしか入っていないことがあるため)。書籍にはそもそも型番の概念が無く
  // 両方欠落するため、その場合はnullのまま返す(呼び出し側でタイトル検索へフォールバックする)。
  const modelNumber = summary.modelNumber || summary.partNumber || null;
  const brand = normalizeBrand(summary.brand);
  return { asin, title, imageUrl, salesRank, listPrice, releaseDate, modelNumber, brand };
}

// SP-APIのCatalog Items API(2022-04-01)がattributes.list_priceで返す定価は税抜。
// 売値・Keepaの定価(税込)と比較できるよう、消費税10%で税込換算する
// (書籍は軽減税率の対象外のため一律10%でよい)。
const { toTaxIncludedJpy } = require('./taxUtil');
const { normalizeBrand } = require('./brandUtil');

/**
 * カタログitemのattributes.list_price(税抜)から、税込定価(円・整数丸め)を抽出する。
 * attributes.list_price: [{"currency":"JPY","value":1300,"marketplace_id":"..."}] という形式で
 * 書籍カテゴリで返ることを実データで確認済み(旧実装では「実質取得不可」としてnull固定していたが誤り)。
 * 配列が無い/空/valueが数値でない場合はnullを返す。
 */
function extractListPriceJpy(item) {
  const listPriceArr = item && item.attributes && item.attributes.list_price;
  if (!Array.isArray(listPriceArr) || !listPriceArr.length) return null;
  const value = listPriceArr[0] && listPriceArr[0].value;
  return toTaxIncludedJpy(value);
}

/**
 * ポイント推定(Amazonポイント表示は取得APIが別途必要なため、価格の一定割合で概算)。
 * DESIGN.mdのレスポンス例に合わせて cart/new/used 各値に対応するポイントを付与する。
 * 実データ取得ができない場合は概算(価格の約2/3程度、例示値ベース)ではなく、
 * 明確化のためnullを許容しつつ簡易推定(price*0.665程度)を行う。
 * 注: SP-APIには直接的な「ポイント」フィールドが無いため、ここでは
 * ポイント制度の一般的な還元率が取得できないケースに備えnullを返す設計とし、
 * 呼び出し側で価格のみ表示できるようにする。
 */
function estimatePoints() {
  return null;
}

/**
 * Keepa Product本体の手数料情報からbreakEven(手数料控除後の売値)を計算する。
 * referralFeePercent/fbaFees.pickAndPackFeeはProduct本体の属性でoffersパラメータ不要なため、
 * respondKeepaSearchResultのprofitInputs算出にそのまま使える。
 * 取得できなければ書籍フォールバック(15.4%+140円、pricing.fallbackFees)で近似する。
 * @param {object|null} product Keepa Product Object
 * @param {number} landed 送料込み価格
 * @param {boolean|null} [hasClosingFee] 成約料140円の有無。true=メディア系/false=非メディア(成約料なし)/
 *   null・未指定=カテゴリ不明。不明時は140円を引く(書籍中心のアプリのため書籍想定を維持)。
 * @returns {number} breakEven(小数あり得る)
 */
function computeKeepaBreakEven(product, landed, hasClosingFee) {
  const referralFeePercent =
    product && typeof product.referralFeePercent === 'number' ? product.referralFeePercent : null;
  const fbaPickAndPackFee =
    product && product.fbaFees && typeof product.fbaFees.pickAndPackFee === 'number'
      ? product.fbaFees.pickAndPackFee
      : null;

  if (referralFeePercent != null && fbaPickAndPackFee != null) {
    const referralFee = landed * (referralFeePercent / 100);
    // 成約料140円は日本ではメディア系カテゴリのみ。非メディアと判明しているときだけ0円にする。
    const closingFee = hasClosingFee === false ? 0 : pricing.FALLBACK_CLOSING_FEE;
    return Math.round((landed - referralFee - closingFee - fbaPickAndPackFee) * 100) / 100;
  }
  // 書籍フォールバック: 15.4%手数料 + 成約料140円(非メディアと判明していれば成約料なし)
  return Math.round((landed - pricing.fallbackFees(landed, hasClosingFee)) * 100) / 100;
}

async function resolveAsinFromCode(codeType, converted) {
  // isbn/jan は isbn13 または jan を持つのでそれをidentifierとしてCatalog検索
  const identifier = converted.isbn13 || converted.jan;
  if (!identifier) return { identifier: null, asin: null };
  return { identifier, asin: null };
}

/**
 * SP-API経路での/api/search処理(既存ロジック)。source:"spapi"を付与する。
 */
async function handleSearchViaSpApi(req, res, code, credentials, cacheKey) {
  try {
    const converted = convertCode(code);

    if (converted.codeType === CODE_TYPES.UNRESOLVED) {
      const body = {
        codeType: CODE_TYPES.UNRESOLVED,
        asin: null,
        title: null,
        isbn13: null,
        imageUrl: null,
        salesRank: null,
        releaseDate: null,
        modelNumber: null,
        brand: null,
        prices: null,
        profitInputs: null,
        reason: converted.reason || 'unresolved',
        source: 'spapi',
      };
      return res.json(body);
    }

    const { identifier, asin: knownAsin } = await resolveAsinFromCode(converted.codeType, converted);

    let asin = knownAsin;
    let title = null;
    let imageUrl = null;
    let salesRank = null;
    let isbn13 = converted.isbn13 || null;
    let listPrice = null;
    let releaseDate = null;
    let modelNumber = null;
    let brand = null;

    if (!asin) {
      if (!identifier) {
        return res.json({
          codeType: CODE_TYPES.UNRESOLVED,
          asin: null,
          title: null,
          isbn13: null,
          imageUrl: null,
          salesRank: null,
          releaseDate: null,
          modelNumber: null,
          brand: null,
          prices: null,
          profitInputs: null,
          reason: 'no_identifier',
          source: 'spapi',
        });
      }
      const catalogResponse = await pricing.searchCatalogItems(identifier, credentials);
      const item = pickCatalogItem(catalogResponse);
      if (!item) {
        return res.json({
          codeType: CODE_TYPES.UNRESOLVED,
          asin: null,
          title: null,
          isbn13,
          imageUrl: null,
          salesRank: null,
          releaseDate: null,
          modelNumber: null,
          brand: null,
          prices: null,
          profitInputs: null,
          reason: 'catalog_not_found',
          source: 'spapi',
        });
      }
      const fields = extractCatalogFields(item);
      asin = fields.asin;
      title = fields.title;
      imageUrl = fields.imageUrl;
      salesRank = fields.salesRank;
      listPrice = fields.listPrice;
      releaseDate = fields.releaseDate;
      // 型番。書籍には型番が無くfields.modelNumberはnullのまま(想定どおり)。
      modelNumber = fields.modelNumber;
      brand = fields.brand;
    }

    if (!asin) {
      return res.json({
        codeType: converted.codeType,
        asin: null,
        title,
        isbn13,
        imageUrl,
        salesRank,
        releaseDate,
        modelNumber,
        brand,
        prices: null,
        profitInputs: null,
        reason: 'asin_not_resolved',
        source: 'spapi',
      });
    }

    const [newOffersResp, usedOffersResp] = await Promise.all([
      pricing.getItemOffers(asin, 'New', credentials).catch(() => null),
      pricing.getItemOffers(asin, 'Used', credentials).catch(() => null),
    ]);

    const newSummary = pricing.extractOffersSummary(newOffersResp, 'New');
    const usedSummary = pricing.extractOffersSummary(usedOffersResp, 'Used');

    const cart = newSummary.buyBoxLandedPrice;
    const newPrice = newSummary.lowestLandedPrice;
    const usedPrice = usedSummary.lowestLandedPrice;

    // SP-APIは取得済みのオファーを/api/searchの応答へそのまま同梱する
    // (別リクエストでの再取得は行わない設計。旧/api/offersエンドポイントは撤去済み)。
    const offers = buildSpApiOffersPayload(newSummary, usedSummary);
    const profitInputs = await buildProfitInputs(asin, newSummary, usedSummary, offers, listPrice, credentials);

    const responseBody = {
      codeType: converted.codeType,
      asin,
      title,
      isbn13,
      imageUrl,
      salesRank,
      releaseDate,
      // 型番。SP-API経路のみ取得できる(Keepa経路はnull固定)。書籍は型番自体が無いためnull。
      modelNumber,
      brand,
      prices: {
        cart: cart != null ? cart : null,
        new: newPrice != null ? newPrice : null,
        used: usedPrice != null ? usedPrice : null,
        points: {
          cart: estimatePoints(cart),
          new: estimatePoints(newPrice),
          used: estimatePoints(usedPrice),
        },
      },
      offers,
      profitInputs,
      source: 'spapi',
    };

    await searchCache.set(cacheKey, responseBody);
    res.json(responseBody);
  } catch (err) {
    console.error(`[search] code=${code} failed:`, err.message);
    res.status(502).json({ error: 'search_failed', message: err.message });
  }
}

/**
 * 取得済みのKeepa product(または未取得=convertCode段階での早期リターン)から
 * レスポンスを組み立てて送信する。handleSearchViaKeepaの後継(2026-08-03、
 * コアレッシング導入に伴い「Keepa呼び出し」と「レスポンス構築」を分離した)。
 * @param {import('express').Response} res
 * @param {{codeType: string, isbn13?: string|null, jan?: string|null, reason?: string}} converted convertCodeの戻り値
 * @param {string|null} isbn13
 * @param {object|null} product willCallKeepaがfalseの場合はnull(unresolved/no_identifierを返す)
 * @param {string} cacheKey
 * @param {object|null} keepaDebug
 */
async function respondKeepaSearchResult(res, converted, isbn13, product, cacheKey, keepaDebug) {
  if (converted.codeType === CODE_TYPES.UNRESOLVED) {
    return res.json(attachKeepaDebug({
      codeType: CODE_TYPES.UNRESOLVED,
      asin: null,
      title: null,
      isbn13: null,
      imageUrl: null,
      salesRank: null,
      releaseDate: null,
      modelNumber: null,
      brand: null,
      prices: null,
      profitInputs: null,
      reason: converted.reason || 'unresolved',
      source: 'keepa',
    }, keepaDebug));
  }

  const janOrIsbn = converted.isbn13 || converted.jan;
  if (!janOrIsbn) {
    return res.json(attachKeepaDebug({
      codeType: CODE_TYPES.UNRESOLVED,
      asin: null,
      title: null,
      isbn13,
      imageUrl: null,
      salesRank: null,
      releaseDate: null,
      modelNumber: null,
      brand: null,
      prices: null,
      profitInputs: null,
      reason: 'no_identifier',
      source: 'keepa',
    }, keepaDebug));
  }

  const mapped = keepa.mapProductToSearchResult(product);
  if (!mapped) {
    return res.json(attachKeepaDebug({
      codeType: converted.codeType,
      asin: null,
      title: null,
      isbn13,
      imageUrl: null,
      salesRank: null,
      releaseDate: null,
      modelNumber: null,
      brand: null,
      prices: null,
      profitInputs: null,
      reason: 'catalog_not_found',
      source: 'keepa',
    }, keepaDebug));
  }

  if (mapped.asin) {
    await graphDataCache.set(graphDataCacheKey(mapped.asin), { series: keepa.extractGraphSeries(product) });
  }

  const hasClosingFee = mapped.feeInfo ? mapped.feeInfo.hasClosingFee : null;
  const profitInputs = {
    listPrice: mapped.listPrice,
    sellerCounts: mapped.sellerCounts,
    breakEven: {
      new: mapped.prices.new != null ? computeKeepaBreakEven(product, mapped.prices.new, hasClosingFee) : null,
      used: mapped.prices.used != null ? computeKeepaBreakEven(product, mapped.prices.used, hasClosingFee) : null,
    },
  };

  const responseBody = {
    codeType: converted.codeType,
    asin: mapped.asin,
    title: mapped.title,
    isbn13,
    imageUrl: mapped.imageUrl,
    salesRank: mapped.salesRank,
    releaseDate: mapped.releaseDate,
    modelNumber: null,
    brand: mapped.brand,
    prices: mapped.prices,
    // Keepa経路のみの追加フィールド(旧アプリは無視する)
    feeInfo: mapped.feeInfo,
    landedPrices: mapped.landedPrices,
    profitInputs,
    source: 'keepa',
  };

  await searchCache.set(cacheKey, responseBody, KEEPA_CACHE_TTL_MS);
  res.json(attachKeepaDebug(responseBody, keepaDebug));
}

// GET /api/search?code=
router.get('/api/search', async (req, res) => {
  const code = String(req.query.code || '').trim();
  if (!code) {
    return res.status(400).json({ error: 'code query parameter is required' });
  }

  const isPro = isProRequest(req.headers);
  const deviceId = deviceIdOf(req.headers);

  const credentials = resolveSpApiCredentials(req.headers);

  if (credentials) {
    // SP-API経路: BYOトークン(各自の枠)のため無料枠ユニットは消費しない(quotaも付けない)。
    // キャッシュキーにプランを含める(spapi:<hash>:<plan>:<code>)。
    // プラン非依存だと無料での検索結果が、30分以内のPro再検索に誤って返ってしまうため。
    const plan = isPro ? 'pro' : 'free';
    const cacheKey = `spapi:${credentialsHashPrefix(credentials)}:${plan}:${code}`;
    const cached = await searchCache.get(cacheKey);
    if (cached) return res.json(cached);
    // キャッシュヒットは何も消費しないので対象外。ミスのときだけIP単位で数える。
    // X-Spapi-Refresh-Tokenは中身を検証せず受け付けるため、無制限だと偽トークンを
    // 大量に送ってAmazonのLWAを叩かせ、こちらのLWAクライアントをスロットルさせられる。
    // Keepa経路(20回/分)とは別枠(namespace)にして、正規の連携ユーザーの高速スキャンを
    // 妨げないよう上限は高め(既定60回/分)にしている。
    const spapiLimit = parseInt(process.env.SPAPI_IP_RATE_LIMIT_PER_MIN, 10);
    const spapiRateLimit = await ipRateLimit.checkAndCount(clientIpOf(req.headers), {
      namespace: 'spapi',
      limit: Number.isFinite(spapiLimit) && spapiLimit > 0 ? spapiLimit : 60,
    });
    if (!spapiRateLimit.allowed) return sendRateLimited(res, spapiRateLimit.retryAfterSec);
    return handleSearchViaSpApi(req, res, code, credentials, cacheKey);
  }

  // BYOキー(X-Keepa-Key)があればそれを、無ければサーバーの環境変数にフォールバックする。
  const keepaApiKey = resolveKeepaApiKey(req.headers);
  if (keepaApiKey) {
    // キャッシュキーはBYOキーの有無で分けない(共有キー: `keepa:${code}`)。
    // キャッシュヒットはヒットさせた側・元々取得した側のどちらのKeepaトークンも消費しないため、
    // 「誰のキーで引いたか」を区別する必要が無い(むしろ分けるとBYOユーザー同士・共有ユーザー間で
    // 同じ商品を無駄に再取得することになりコスト面で不利)。
    const cacheKey = `keepa:${code}`;
    const cached = await searchCache.get(cacheKey);

    if (!isPro) {
      // 冒頭では消費せず、Keepa経路(サーバーのAPIキー消費)が確定してから判定する。
      // 無料枠を数える経路なので端末IDは必須(無ければ枠が無制限になる)。
      if (!deviceId) return sendDeviceIdRequired(res);
      if (cached) {
        // deviceIdは自己申告値であり検証もされないため、computeQuotaを呼ぶ前にIP単位の
        // レート制限を掛ける(/api/quotaと同じ理由)。この分岐は既に!isProの内側なので、
        // Keepa呼び出し経路と同様Proはそもそも通らない(Proの挙動を変えない)。
        const rateLimitResult = await ipRateLimit.checkAndCount(clientIpOf(req.headers));
        if (!rateLimitResult.allowed) return sendRateLimited(res, rateLimitResult.retryAfterSec);
        attachQuota(res, await deviceQuota.computeQuota(deviceId));
        return res.json(
          hasKeepaDebugHeader(req.headers) ? attachKeepaDebug(cached, cacheBypassKeepaDebug()) : cached
        );
      }
      const converted = convertCode(code);
      const isbn13 = converted.isbn13 || null;
      const janOrIsbn = converted.isbn13 || converted.jan;
      const willCallKeepa = converted.codeType !== CODE_TYPES.UNRESOLVED && Boolean(janOrIsbn);

      if (!willCallKeepa) {
        attachQuota(res, await deviceQuota.computeQuota(deviceId));
        return respondKeepaSearchResult(res, converted, isbn13, null, cacheKey, null);
      }

      // 残ユニットの事前チェック(消費はしない)。コアレッシング導入でKeepa呼び出しが
      // tryConsumeより前に来るため、これが無いと枠切れユーザーのリクエストでKeepaトークン
      // だけが消費される。実際の消費は従来どおり成功後のtryConsumeで行う(拒否された処理に
      // ユニットを消費させない原則は維持)。
      const preCheckQuota = await deviceQuota.computeQuota(deviceId);
      if (preCheckQuota && preCheckQuota.unitsRemaining !== undefined && preCheckQuota.unitsRemaining <= 0) {
        return res.status(429).json({
          error: 'quota_exceeded',
          message: QUOTA_EXCEEDED_MESSAGE,
          quota: preCheckQuota,
        });
      }

      let fetched;
      try {
        fetched = await fetchKeepaProductWithDebug(req.headers, {
          coalesceKey: cacheKey,
          fetchParams: { code: janOrIsbn, history: 1, apiKey: keepaApiKey },
          priority: 'free',
        });
      } catch (err) {
        if (err.code === 'rate_limited') return sendRateLimited(res, err.retryAfterSec);
        if (err.code === 'keepa_busy') return sendKeepaBusy(res);
        console.error(`[search:keepa] code=${code} failed:`, err.message);
        return res.status(502).json({ error: 'search_failed', message: err.message });
      }

      // M-3: 無料枠ユニットはKeepa呼び出し成功後・レスポンス構築(respondKeepaSearchResult)の
      // 前に消費する。直後のrespondKeepaSearchResultが失敗して502になっても、この消費は
      // 取り消さない(意図的: Keepaトークンは既に実際に使ってしまっているため、無料枠ユニット
      // 側もそれに合わせて消費して回収する。/api/graph-dataはM-4の都合でこの順序を入れ替えて
      // いるため挙動が異なる点に注意)。
      const consumeResult = await deviceQuota.tryConsume(deviceId, 1);
      if (!consumeResult.allowed) {
        return res.status(429).json({
          error: 'quota_exceeded',
          message: QUOTA_EXCEEDED_MESSAGE,
          quota: consumeResult.quota,
        });
      }
      attachQuota(res, consumeResult.quota);
      try {
        return respondKeepaSearchResult(res, converted, isbn13, fetched.product.product, cacheKey, fetched.debug);
      } catch (err) {
        // mapProductToSearchResult以降のレスポンス構築で例外が起きても、素の500ではなく
        // handleSearchViaSpApi/旧handleSearchViaKeepaと同じ502 search_failedへ揃える。
        console.error(`[search:keepa] code=${code} response construction failed:`, err.message);
        return res.status(502).json({ error: 'search_failed', message: err.message });
      }
    }

    if (cached) {
      return res.json(
        hasKeepaDebugHeader(req.headers) ? attachKeepaDebug(cached, cacheBypassKeepaDebug()) : cached
      );
    }
    const converted = convertCode(code);
    const isbn13 = converted.isbn13 || null;
    const janOrIsbn = converted.isbn13 || converted.jan;
    if (converted.codeType === CODE_TYPES.UNRESOLVED || !janOrIsbn) {
      return respondKeepaSearchResult(res, converted, isbn13, null, cacheKey, null);
    }

    let fetched;
    try {
      fetched = await fetchKeepaProductWithDebug(req.headers, {
        coalesceKey: cacheKey,
        fetchParams: { code: janOrIsbn, history: 1, apiKey: keepaApiKey },
        priority: 'pro',
      });
    } catch (err) {
      if (err.code === 'rate_limited') return sendRateLimited(res, err.retryAfterSec);
      if (err.code === 'keepa_busy') return sendKeepaBusy(res);
      console.error(`[search:keepa] code=${code} failed:`, err.message);
      return res.status(502).json({ error: 'search_failed', message: err.message });
    }
    try {
      return respondKeepaSearchResult(res, converted, isbn13, fetched.product.product, cacheKey, fetched.debug);
    } catch (err) {
      console.error(`[search:keepa] code=${code} response construction failed:`, err.message);
      return res.status(502).json({ error: 'search_failed', message: err.message });
    }
  }

  return res.status(503).json({ error: 'spapi_credentials_missing', message: SPAPI_CREDENTIALS_MISSING_MESSAGE });
});

/**
 * SP-APIのSubCondition文字列を統一契約のcondition文字列に変換する。
 * SP-APIのSubConditionは実運用上ケースの揺れが確認されている
 * (GitHub Issue amzn/selling-partner-api-models#2902: ドキュメント上の表記と実際のレスポンスの大文字/小文字が異なる)ため、
 * 小文字化・区切り除去して緩く一致させる。
 * 値の一覧(MWS/SP-API文書由来): New, Mint, VeryGood/Very Good, Good, Acceptable, Poor, Club, Refurbished, OEM, Warranty, Open Box, Other
 */
function subConditionToString(subCondition) {
  if (!subCondition) return 'acceptable';
  const normalized = String(subCondition).toLowerCase().replace(/[\s_-]/g, '');
  if (normalized === 'new') return 'new';
  if (normalized === 'mint' || normalized === 'likenew') return 'like_new';
  if (normalized === 'verygood') return 'very_good';
  if (normalized === 'good') return 'good';
  if (normalized === 'acceptable') return 'acceptable';
  // poor/club/refurbished/openbox/oem/warranty/other等は契約外のため中古下位(acceptable)にフォールバック
  return 'acceptable';
}

/**
 * spapi: 取得済みのnew/used summaryからオファー本体(/api/searchのoffersフィールド)を組み立てる。
 * handleSearchViaSpApiが呼ぶ唯一のヘルパー(旧/api/offersエンドポイントは撤去済み)。
 * @returns {{referencePrice: number|null, newCount: number, usedCount: number, new: object[], used: object[]}}
 */
function buildSpApiOffersPayload(newSummary, usedSummary) {
  const allOffers = [
    ...newSummary.offers.map((o) => ({ ...o, _bucket: 'new' })),
    ...usedSummary.offers.map((o) => ({ ...o, _bucket: 'used' })),
  ];

  function toOfferDto(o) {
    return {
      price: o.price,
      shipping: o.shipping,
      landed: o.landed,
      condition: o._bucket === 'new' ? 'new' : subConditionToString(o.condition),
      isBuyBox: o.isBuyBox,
      // Amazon本体の在庫か(アプリで「新品(Ama)」と表示して区別する)。
      isAmazon: o.sellerId === AMAZON_JP_SELLER_ID,
    };
  }

  const newDtos = [];
  const usedDtos = [];
  allOffers.forEach((o) => {
    const dto = toOfferDto(o);
    if (o._bucket === 'new') newDtos.push(dto);
    else usedDtos.push(dto);
  });

  return {
    // 取得元。/api/searchへ同梱される場合もアプリが経路を判別できるよう必ず付ける
    // (送料0を「送無料」と表示してよいのはSP-API経路のみのため)。
    source: 'spapi',
    referencePrice: newSummary.buyBoxLandedPrice || newSummary.lowestLandedPrice || null,
    newCount: newDtos.length,
    usedCount: usedDtos.length,
    new: newDtos,
    used: usedDtos,
  };
}

/**
 * offersPayload(new/used各配列、要素にlanded)からlanded最安のオファーを取り出す。
 * オファー0件はnull。
 */
function pickCheapestOffer(dtos) {
  if (!dtos || !dtos.length) return null;
  return dtos.reduce((min, o) => (o.landed < min.landed ? o : min), dtos[0]);
}

/**
 * spapi経路: /api/search の profitInputs を組み立てる。
 * listPriceはCatalog Items APIのattributes.list_price(税抜)を税込換算した値
 * (extractListPriceJpy)。取得できない商品はnull。sellerCountsはSummary.TotalOfferCount。
 * breakEvenは利益アラート(ProfitAlertEvaluator)の粗利判定にのみ使う値のため、
 * new/usedそれぞれのlanded最安オファー(offersPayload)を対象にここで手数料見積りを取り算出する。
 * 手数料見積りAPIが失敗してもprofitInputs全体が壊れないよう、失敗時は書籍フォールバック料率
 * (pricing.fallbackFees)で近似する。
 */
async function buildProfitInputs(asin, newSummary, usedSummary, offersPayload, listPrice, credentials) {
  const cheapestNew = pickCheapestOffer(offersPayload.new);
  const cheapestUsed = pickCheapestOffer(offersPayload.used);

  const sellerCounts = {
    new: newSummary.totalOfferCount,
    used: usedSummary.totalOfferCount,
  };
  const resolvedListPrice = listPrice != null ? listPrice : null;

  const targets = [];
  if (cheapestNew) targets.push({ key: 'new', landed: cheapestNew.landed });
  if (cheapestUsed) targets.push({ key: 'used', landed: cheapestUsed.landed });

  const breakEven = { new: null, used: null };
  if (!targets.length) {
    return { listPrice: resolvedListPrice, sellerCounts, breakEven };
  }

  let feesList = null;
  try {
    const feesResp = await pricing.getMyFeesEstimatesBatch(
      targets.map((t) => ({ asin, price: t.landed, identifier: t.key })),
      credentials
    );
    // getMyFeesEstimatesの200応答はトップレベルが素の配列(各要素がFeesEstimateResult)。
    // payloadで包まれる形は旧実装が想定していた誤りだが、防御的に両対応を残す。
    feesList = Array.isArray(feesResp) ? feesResp : (feesResp && feesResp.payload) || [];
  } catch (err) {
    feesList = null; // 全ターゲットともフォールバック計算へ
  }

  targets.forEach((t, index) => {
    const entry = feesList ? feesList[index] : null;
    const feesEstimate =
      (entry &&
        entry.FeesEstimateResult &&
        entry.FeesEstimateResult.FeesEstimate &&
        entry.FeesEstimateResult.FeesEstimate.TotalFeesEstimate) ||
      (entry && entry.FeesEstimate && entry.FeesEstimate.TotalFeesEstimate);
    const totalFees =
      feesEstimate && typeof feesEstimate.Amount === 'number'
        ? feesEstimate.Amount
        : pricing.fallbackFees(t.landed);
    breakEven[t.key] = Math.round((t.landed - totalFees) * 100) / 100;
  });

  return { listPrice: resolvedListPrice, sellerCounts, breakEven };
}

// range クエリの許可値(CHANGES-v6.1.md)。それ以外・未指定は90扱い。
const ALLOWED_GRAPH_RANGES = [90, 365, 1095];

/**
 * range クエリパラメータを検証し、許可値(90/365/1095)のいずれかに正規化する。
 * 不正値・未指定は90を返す。
 * @param {*} rawRange req.query.range
 * @returns {number}
 */
function normalizeGraphRange(rawRange) {
  const parsed = parseInt(rawRange, 10);
  if (ALLOWED_GRAPH_RANGES.includes(parsed)) return parsed;
  return 90;
}

// GET /api/graph?asin=&range= — Keepaグラフ画像プロキシ(APIキーをアプリに晒さないため必須)
router.get('/api/graph', async (req, res) => {
  const asin = String(req.query.asin || '').trim();
  if (!asin) {
    return res.status(400).json({ error: 'asin query parameter is required' });
  }

  // グラフはKeepa鍵消費(サーバー共有コスト)のためPro限定。
  if (!isProRequest(req.headers)) {
    return res.status(403).json({ error: 'plan_required', message: 'グラフはProプランでご利用いただけます。' });
  }

  if (!keepa.getApiKey()) {
    return res.status(404).json({ error: 'keepa_not_configured' });
  }

  const range = normalizeGraphRange(req.query.range);
  // タイトル・凡例の描画有無(0/1)。アプリが自前で凡例を描く場合に0を渡す。
  const title = req.query.title === '0' ? 0 : undefined;
  const legend = req.query.legend === '0' ? 0 : undefined;
  // 高さ(px)。指定が無ければKeepaへ渡す既定値(300)を使う。
  const height = parseNonNegativeIntQuery(req.query.height) || undefined;

  const cacheKey = `graph:${asin}:${range}:${title ?? 1}:${legend ?? 1}:${height ?? 300}`;
  const cached = graphCache.get(cacheKey);
  if (cached) {
    return res.binary(cached.buffer, cached.contentType);
  }

  try {
    const { buffer, contentType } = await keepa.getGraphImage(asin, range, { title, legend, height });
    graphCache.set(cacheKey, { buffer, contentType });
    res.binary(buffer, contentType);
  } catch (err) {
    if (err.code === 'keepa_tokens_exhausted') {
      return res.status(503).json({ error: 'keepa_tokens_exhausted', message: err.message });
    }
    console.error(`[graph] asin=${asin} failed:`, err.message);
    res.status(502).json({ error: 'graph_failed', message: err.message });
  }
});

// GET /api/graph-data?asin= — Keepa価格履歴の生データ(グラフを画像でなくアプリ側で描画するため)
// キャッシュヒットは誰であっても消費なしで最優先返却。ミス時は無料枠ユニットを消費する
// (Pro/連携済みは無制限。無料はここでKeepa鍵を消費するため)。
// /api/search(Keepa経由)の検索で既にgraphDataCacheへ先入れされていれば、
// ここでKeepaを追加で呼ぶことはない。
router.get('/api/graph-data', async (req, res) => {
  const asin = String(req.query.asin || '').trim();
  if (!asin) {
    return res.status(400).json({ error: 'asin query parameter is required' });
  }

  // BYOキー(X-Keepa-Key)があればそれを、無ければサーバーの環境変数にフォールバックする。
  // BYOキーがあれば環境変数が未設定でも動く(利用者が自分のKeepaキーだけで使える)。
  const keepaApiKey = resolveKeepaApiKey(req.headers);
  if (!keepaApiKey) {
    return res.status(404).json({ error: 'keepa_not_configured' });
  }

  const isPro = isProRequest(req.headers);
  const deviceId = deviceIdOf(req.headers);

  // 無料枠を数える経路なので端末IDは必須。Proは消費対象外のため要求しない。
  if (!isPro && !deviceId) return sendDeviceIdRequired(res);

  const cacheKey = graphDataCacheKey(asin);
  const cached = await graphDataCache.get(cacheKey);
  if (cached) {
    // キャッシュヒットはPro判定より前に返す(誰であっても消費なし)。非Proにはquotaを同梱する。
    // BYOキーの有無に関わらずキャッシュキー(graphDataCacheKey)は共通のまま
    // (キャッシュヒット時は誰のKeepaトークンも消費しないため、キーを分ける必要がない)。
    if (!isPro) {
      // deviceIdは自己申告値であり検証もされないため、computeQuotaを呼ぶ前にIP単位の
      // レート制限を掛ける(/api/quota・/api/searchと同じ理由)。
      const rateLimitResult = await ipRateLimit.checkAndCount(clientIpOf(req.headers));
      if (!rateLimitResult.allowed) return sendRateLimited(res, rateLimitResult.retryAfterSec);
      attachQuota(res, await deviceQuota.computeQuota(deviceId));
    }
    return res.json(
      hasKeepaDebugHeader(req.headers) ? attachKeepaDebug(cached, cacheBypassKeepaDebug()) : cached
    );
  }

  // 残ユニットの事前チェック(消費はしない)。理由は/api/searchの同等処理と同じ。
  if (!isPro) {
    // 同上の理由でIP単位のレート制限を先に掛ける。
    const rateLimitResult = await ipRateLimit.checkAndCount(clientIpOf(req.headers));
    if (!rateLimitResult.allowed) return sendRateLimited(res, rateLimitResult.retryAfterSec);
    const preCheckQuota = await deviceQuota.computeQuota(deviceId);
    if (preCheckQuota && preCheckQuota.unitsRemaining !== undefined && preCheckQuota.unitsRemaining <= 0) {
      return res.status(429).json({
        error: 'quota_exceeded',
        message: QUOTA_EXCEEDED_MESSAGE,
        quota: preCheckQuota,
      });
    }
  }

  let fetched;
  try {
    fetched = await fetchKeepaProductWithDebug(req.headers, {
      coalesceKey: cacheKey,
      fetchParams: { asin, history: 1, apiKey: keepaApiKey },
      priority: isPro ? 'pro' : 'free',
    });
  } catch (err) {
    if (err.code === 'rate_limited') return sendRateLimited(res, err.retryAfterSec);
    if (err.code === 'keepa_busy') return sendKeepaBusy(res);
    console.error(`[graph-data] asin=${asin} failed:`, err.message);
    return res.status(502).json({ error: 'graph_data_failed', message: err.message });
  }
  const keepaDebug = fetched.debug;

  // レビュー指摘(M-4): レスポンス本体の構築とgraphDataCacheへの書き込みは、
  // tryConsume(無料枠ユニット消費)より前に行う。tryConsumeは事前チェック(preCheckQuota)との
  // 競合でまれに失敗しうるが(残ユニットぎりぎりの並行リクエスト)、その場合でも既にKeepa
  // トークンを消費して取得済みの結果をここで先にキャッシュへ書いておけば、この呼び出し自身は
  // 429を返して破棄されても、直後の別リクエスト(キャッシュヒット)がその結果を無駄にせず
  // 使い回せる(取得済みのKeepaトークンを腐らせない)。
  let responseBody;
  try {
    responseBody = { series: keepa.extractGraphSeries(fetched.product.product) };
  } catch (err) {
    // extractGraphSeriesでの構築失敗は、素の500ではなく/api/searchのresponse construction
    // failedと同じ502 graph_data_failedへ揃える。ここはtryConsumeより前なので、この経路では
    // 無料枠ユニットはまだ消費していない。
    console.error(`[graph-data] asin=${asin} response construction failed:`, err.message);
    return res.status(502).json({ error: 'graph_data_failed', message: err.message });
  }
  await graphDataCache.set(cacheKey, responseBody);

  if (!isPro) {
    // M-3: 無料枠ユニットはKeepaトークンを消費した後に消費する。ここでtryConsumeが失敗しても
    // (quota_exceeded)、直前のgraphDataCache.setで結果は既に救済済みなので、このリクエスト自身が
    // 429で終わってもKeepaトークンを無駄にしない(拒否された呼び出しへユニットを課さない原則も
    // そのまま維持: 429を返すこの呼び出し自体は無料枠ユニットを消費していない)。
    const consumeResult = await deviceQuota.tryConsume(deviceId, 1);
    if (!consumeResult.allowed) {
      return res.status(429).json({
        error: 'quota_exceeded',
        message: QUOTA_EXCEEDED_MESSAGE,
        quota: consumeResult.quota,
      });
    }
    attachQuota(res, consumeResult.quota);
  }

  return res.json(attachKeepaDebug(responseBody, keepaDebug));
});

/**
 * POST /api/keepa-throttle-demo/seed — デモ専用: 'demo'インスタンスのスロットル状態
 * (残量・消費レート)を任意の値に注入する。常にseedDemoState()経由で'demo'インスタンス
 * のみへ作用するため、本番の共有インスタンス('global')・実利用者には一切影響しない。
 */
router.post('/api/keepa-throttle-demo/seed', async (req, res) => {
  // デモ専用だが認証が無いため、Durable Objectへのリクエストを外部から連打されないよう
  // IP単位で制限する(/api/quota・/api/searchと同じ理由)。
  const rateLimitResult = await ipRateLimit.checkAndCount(clientIpOf(req.headers));
  if (!rateLimitResult.allowed) return sendRateLimited(res, rateLimitResult.retryAfterSec);

  const tokensRaw = req.query.tokens;
  const rateRaw = req.query.ratePerMin;
  const refillRaw = req.query.refillPerMin;
  const tokens = tokensRaw !== undefined && tokensRaw !== '' ? parseFloat(tokensRaw) : undefined;
  const ratePerMin = rateRaw !== undefined && rateRaw !== '' ? parseFloat(rateRaw) : undefined;
  const refillPerMin = refillRaw !== undefined && refillRaw !== '' ? parseFloat(refillRaw) : undefined;
  if (tokens === undefined && ratePerMin === undefined) {
    return res.status(400).json({ error: 'invalid_request', message: 'tokensまたはratePerMinのいずれかを指定してください' });
  }
  if (tokens !== undefined && !Number.isFinite(tokens)) {
    return res.status(400).json({ error: 'invalid_request', message: 'tokensは数値で指定してください' });
  }
  if (ratePerMin !== undefined && (!Number.isFinite(ratePerMin) || ratePerMin < 0)) {
    return res.status(400).json({ error: 'invalid_request', message: 'ratePerMinは0以上の数値で指定してください' });
  }
  if (refillPerMin !== undefined && (!Number.isFinite(refillPerMin) || refillPerMin < 0)) {
    return res.status(400).json({ error: 'invalid_request', message: 'refillPerMinは0以上の数値で指定してください' });
  }
  const snapshot = await keepaThrottle.seedDemoState({ tokens, ratePerMin, refillPerMin });
  res.json({ ok: true, snapshot });
});

/**
 * POST /api/keepa-throttle-demo/probe?priority=pro|free — デモ専用: 実際のKeepa呼び出し・
 * キャッシュ・履歴記録を一切行わず、'demo'インスタンスのスロットル判定(acquire)だけを試す。
 * キューは無い(2026-08-03改訂で撤去済み。設計書§8)ため、1回のprobeが観察できるのは
 * 「即座に許可されるか、即座に拒否(exhausted)されるか」と、許可された場合の適応ブレーキ
 * (§2.6)による遅延(waitedMs)のみ。curlでの本番検証に引き続き使うため、エンドポイント自体は
 * 維持する。X-Keepa-Debug/X-Keepa-Demoヘッダーの有無に関わらず常に'demo'インスタンス限定で
 * 動く(実験用のデバッグ機能でありヘッダー切り替えの対象にする意味が無いため。'global'には
 * 一切作用しない)。
 */
router.post('/api/keepa-throttle-demo/probe', async (req, res) => {
  // デモ専用だが認証が無いため、Durable Objectへのリクエストを外部から連打されないよう
  // IP単位で制限する(/api/quota・/api/searchと同じ理由)。
  const rateLimitResult = await ipRateLimit.checkAndCount(clientIpOf(req.headers));
  if (!rateLimitResult.allowed) return sendRateLimited(res, rateLimitResult.retryAfterSec);

  const priority = req.query.priority === 'pro' ? 'pro' : 'free';
  const startedAt = Date.now();
  const result = await keepaThrottle.acquire(priority, 'demo');
  const waitedMs = Date.now() - startedAt;
  const snapshot = await keepaThrottle.debugSnapshot('demo');
  res.json({ priority, waitedMs, allowed: result.allowed, reason: result.reason || null, snapshot });
});

// GET /api/quota — フリーミアムv2: 現在のデバイスの無料枠ユニット残量を返す。
// v2ヘッダーの有無で挙動を変えない(このエンドポイント自体が新クライアント専用のため)。
router.get('/api/quota', async (req, res) => {
  if (isProRequest(req.headers)) {
    return res.json({ unlimited: true, reason: 'pro' });
  }
  const deviceId = deviceIdOf(req.headers);
  if (!deviceId) return sendDeviceIdRequired(res);
  // deviceIdは自己申告値であり検証もされないため、これをそのままDOのID(idFromName)に
  // 使ってcomputeQuotaを呼ぶ前にIP単位のレート制限を掛ける。無ければ任意の値を大量に
  // 送るだけでDurable Objectsインスタンス(課金対象)を無制限に生成できてしまう。
  // 応答形式はKeepa呼び出し経路(fetchKeepaProductWithDebug)のrate_limited応答と揃える。
  const rateLimitResult = await ipRateLimit.checkAndCount(clientIpOf(req.headers));
  if (!rateLimitResult.allowed) return sendRateLimited(res, rateLimitResult.retryAfterSec);
  const quota = await deviceQuota.computeQuota(deviceId);
  // 現在の無料枠設定(KV可変)をアプリへ伝える。アプリは「無料は1日◯回まで」等の文言を
  // この値から組み立てるため、KVで回数を変えてもアプリ更新なしで文言が追従する。
  // quotaMath.buildQuota()には含めない(あれはユニット残量の計算結果を表す型であり、
  // 設定値はデバイス状態ではないため。既存のquota応答の形を壊さない狙いもある)。
  const lim = await deviceQuota.limits();
  res.json({
    ...quota,
    limits: { baseDailyUnits: lim.base, unitsPerAd: lim.perAd, maxDailyUnits: lim.max },
  });
});

/**
 * POST /api/admin/quota-reset — 開発者向け: X-Device-Idで指定したデバイスの
 * 当日分の無料枠消費・広告付与をすべて0に戻す。
 *
 * X-Admin-Token(ADMIN_TOKEN secretと一致)が無いと403、ADMIN_TOKEN自体が
 * サーバーに未設定なら503で拒否する(フェイルクローズ。OAUTH_STATE_SECRETと同じ方針)。
 * デバイス単位の実データを書き換えるエンドポイントのため、'demo'インスタンス限定の
 * keepa-throttle-demo/*とは異なり認証を必須にしている。
 */
router.post('/api/admin/quota-reset', async (req, res) => {
  if (!process.env.ADMIN_TOKEN) {
    return res.status(503).json({ error: 'admin_disabled', message: 'ADMIN_TOKEN未設定のため無効です。' });
  }
  if (!isAdminAuthorized(req.headers)) {
    return res.status(403).json({ error: 'forbidden', message: 'X-Admin-Tokenが不正です。' });
  }
  const deviceId = deviceIdOf(req.headers);
  if (!deviceId) return sendDeviceIdRequired(res);

  const result = await deviceQuota.resetQuota(deviceId);
  if (!result.ok) {
    return res.status(502).json({ error: 'reset_failed', message: 'リセットに失敗しました。' });
  }
  const quota = await deviceQuota.computeQuota(deviceId);
  res.json({ ok: true, quota });
});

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

/**
 * getMyFeesEstimatesBatch(1件)の応答からFeesEstimateResult相当のエントリを取り出す
 * (Status/FeesEstimate/Errorをまとめて持つオブジェクト)。
 * 本番実機で確認済みの応答形はトップレベルが素の配列(各要素がFeesEstimateResult)。
 * payloadで包まれる形などは構造揺れに備えた防御的フォールバック。
 */
function extractFeesEstimateEntry(feesResp) {
  const payload = feesResp && feesResp.payload;
  const list = Array.isArray(feesResp)
    ? feesResp
    : Array.isArray(payload)
    ? payload
    : payload && Array.isArray(payload.FeesEstimateResultList)
    ? payload.FeesEstimateResultList
    : null;
  const entry = list ? list[0] : payload;
  if (!entry) return null;
  return entry.FeesEstimateResult || entry;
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
    const amount =
      detail.FeeAmount && typeof detail.FeeAmount.Amount === 'number'
        ? detail.FeeAmount.Amount
        : detail.FinalFee && typeof detail.FinalFee.Amount === 'number'
        ? detail.FinalFee.Amount
        : 0;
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
  const taxAmount = hasNonZeroTax ? Math.round(taxSum) : Math.round(taxableSubtotal * 0.1);
  breakdown.push({ type: 'tax', label: '消費税', amount: taxAmount });

  const total = breakdown.reduce((sum, row) => sum + row.amount, 0);
  return { total, breakdown };
}

// price クエリ(円)を検証する。正の整数文字列のみ許可(小数・負数・非数値は不正)。
function parsePositiveIntQuery(raw) {
  if (raw === undefined || raw === null) return null;
  const str = String(raw).trim();
  if (!/^\d+$/.test(str)) return null;
  const n = parseInt(str, 10);
  return n > 0 ? n : null;
}

// shipping クエリ(円)を検証する。0以上の整数文字列のみ許可(小数・負数・非数値は不正)。
function parseNonNegativeIntQuery(raw) {
  if (raw === undefined || raw === null) return null;
  const str = String(raw).trim();
  if (!/^\d+$/.test(str)) return null;
  return parseInt(str, 10);
}

// GET /api/fees-estimate?asin=&price=&shipping=&fba=1|0 — 手数料見積り(Pro+BYOトークン必須)
//
// 入力バリデーションを先に行い、その後にゲートを通す(/api/listings/restrictionsと同じ理由:
// サーバー側のLWA_CLIENT_ID/LWA_CLIENT_SECRET未設定時に400を503化させないため)。
// 手数料はSKU非依存・出品内容を含まないためDPP上の懸念はないが、方針としてasin等はログに出さない。
router.get('/api/fees-estimate', async (req, res) => {
  const asin = String(req.query.asin || '').trim();
  if (!asin) {
    return res.status(400).json({ error: 'invalid_request', message: 'asinは必須です' });
  }
  const price = parsePositiveIntQuery(req.query.price);
  if (price == null) {
    return res.status(400).json({ error: 'invalid_request', message: 'priceは1以上の整数(円)で指定してください' });
  }
  const shippingRaw = req.query.shipping;
  const shipping =
    shippingRaw === undefined || shippingRaw === null || shippingRaw === '' ? 0 : parseNonNegativeIntQuery(shippingRaw);
  if (shipping == null) {
    return res.status(400).json({ error: 'invalid_request', message: 'shippingは0以上の整数(円)で指定してください' });
  }
  const fbaRaw = req.query.fba === undefined || req.query.fba === null || req.query.fba === '' ? '0' : String(req.query.fba);
  if (fbaRaw !== '0' && fbaRaw !== '1') {
    return res.status(400).json({ error: 'invalid_request', message: 'fbaは1または0で指定してください' });
  }
  const fba = fbaRaw === '1';

  const credentials = await requireProByoCredentials(req, res);
  if (!credentials) return;

  try {
    const feesResp = await pricing.getMyFeesEstimatesBatch(
      [{ asin, price, identifier: asin, isAmazonFulfilled: fba, shipping }],
      credentials
    );
    const entry = extractFeesEstimateEntry(feesResp);
    // SP-APIはStatus(Success/ClientError等)を項目ごとに返す。例えばFBA用の梱包サイズ・重量が
    // カタログに未登録のASINは、FBA見積り(fba=1)だけStatus:ClientErrorでFeesEstimateが
    // 返らないことがある。ここを見ずにFeeDetailList欠落をそのまま処理すると「手数料0円」という
    // 誤った正常応答になってしまう(実際に本番で確認された不具合)。
    if (!entry || entry.Status !== 'Success' || !entry.FeesEstimate) {
      const amazonMessage = entry && entry.Error && entry.Error.Message;
      console.error(
        `[fees-estimate] asin=${asin} fba=${fba} status=${entry && entry.Status}: SP-APIが手数料見積りを返さなかった`,
        amazonMessage || '(Errorメッセージなし)'
      );
      return res.status(502).json({
        error: 'fees_estimate_unavailable',
        message: amazonMessage
          ? `Amazonから手数料情報を取得できませんでした: ${amazonMessage}`
          : 'この商品の手数料情報を取得できませんでした。FBA未登録などの理由で見積りが提供されない場合があります。',
      });
    }
    const feeDetailList = entry.FeesEstimate.FeeDetailList || [];
    const { total, breakdown } = buildFeesBreakdown(feeDetailList);
    res.json({ total, breakdown });
  } catch (err) {
    console.error('[fees-estimate] failed:', err.message);
    res.status(502).json({ error: 'fees_estimate_failed', message: err.message });
  }
});

// GET /api/listings/restrictions?asin=&condition= — 出品制限の事前チェック(Pro+BYOトークン必須)
//
// 入力バリデーション(asin/condition)を先に行い、その後にPro+BYOトークンのゲートを通す。
// 逆順(ゲート→入力検証)にすると、サーバー側のLWA_CLIENT_ID/LWA_CLIENT_SECRET未設定時に
// 400で返すべき不正入力が503(spapi_credentials_missing)に化けてしまう
// (resolveSpApiCredentialsがclientId/clientSecret欠落でnullを返すため)。
router.get('/api/listings/restrictions', async (req, res) => {
  const asin = String(req.query.asin || '').trim();
  if (!asin) {
    return res.status(400).json({ error: 'asin query parameter is required' });
  }
  const condition = String(req.query.condition || '').trim();
  if (!LISTING_CONDITION_TYPES.includes(condition)) {
    return res.status(400).json({ error: 'invalid_condition', message: `conditionは ${LISTING_CONDITION_TYPES.join(' / ')} のいずれかを指定してください` });
  }

  const credentials = await requireProByoCredentials(req, res);
  if (!credentials) return;

  try {
    const response = await listings.getListingsRestrictions({
      asin,
      sellerId: credentials.sellerId,
      conditionType: condition,
      credentials,
    });
    res.json(summarizeRestrictions(response));
  } catch (err) {
    console.error(`[listings:restrictions] asin=${asin} failed:`, err.message);
    res.status(502).json({ error: 'restrictions_failed', message: err.message });
  }
});

// GET /api/listings/dangerous-goods?asin= — カタログ上の電池・危険物情報(Pro+BYOトークン必須)
// アプリのFBA出品フォームが既定値(なし/あり)と注意表示を決めるために使う。
router.get('/api/listings/dangerous-goods', async (req, res) => {
  const asin = String(req.query.asin || '').trim();
  if (!asin) {
    return res.status(400).json({ error: 'asin query parameter is required' });
  }
  const credentials = await requireProByoCredentials(req, res);
  if (!credentials) return;

  try {
    res.json(toPublicDangerousGoods(await lookupDangerousGoods(asin, credentials)));
  } catch (err) {
    console.error(`[listings:dangerous-goods] asin=${asin} failed:`, err.message);
    res.status(502).json({ error: 'dangerous_goods_failed', message: err.message });
  }
});

// POST /api/listings — オファー出品(putListingsItem)。Pro+BYOトークン必須。
// トークン・出品内容はサーバーに保存しない(DPP整合)。応答のstatus/issuesはそのまま透過する。
router.post('/api/listings', async (req, res) => {
  const credentials = await requireProByoCredentials(req, res);
  if (!credentials) return;

  const validated = validateListingInput(req.body);
  if (!validated.ok) {
    return res.status(400).json({ error: 'invalid_request', message: validated.message });
  }
  const input = validated.value;

  const isFbaDeclared = input.fulfillmentChannel === 'AMAZON_JP' && Boolean(input.dangerousGoods);
  const hasBatteryDeclaration = isFbaDeclared && typeof input.dangerousGoods.batteriesIncluded === 'boolean';

  // 電池の申告が無いアプリからの電池・危険物ありのFBA出品は、追加情報が無いためAmazonへ送らず止める。
  if (
    isFbaDeclared &&
    !hasBatteryDeclaration &&
    (input.dangerousGoods.hazmat === 'applicable' || input.dangerousGoods.batteries === 'required')
  ) {
    return res.status(422).json({
      error: 'dangerous_goods_unsupported',
      message: DANGEROUS_GOODS_UNSUPPORTED_MESSAGE,
    });
  }

  // アプリが「なし」で保存していても(カタログ確認の完了前に保存した等)、Amazonのカタログが
  // 電池・危険物ありと言う商品はここで止める。カタログ取得に失敗したときは従来どおり進める。
  if (isFbaDeclared && !hasBatteryDeclaration) {
    try {
      const dg = await lookupDangerousGoods(input.asin, credentials);
      if (dg.batteriesRequired === true || dg.hazmat === 'applicable') {
        return res.status(422).json({
          error: 'dangerous_goods_unsupported',
          message: DANGEROUS_GOODS_CATALOG_MESSAGE,
        });
      }
    } catch (err) {
      console.error(`[listings:dg-precheck] asin=${input.asin} failed (continuing):`, err.message);
    }
  }

  // 電池の申告があるFBA出品は、カタログと突き合わせて可否と送る内容を決める。
  let declaration;
  if (hasBatteryDeclaration) {
    let catalog = null;
    // 申告が危険物該当なら、カタログを取得するまでもなく止まる。
    if (input.dangerousGoods.hazmat !== 'applicable') {
      try {
        catalog = await lookupDangerousGoods(input.asin, credentials);
      } catch (err) {
        console.error(`[listings:dg-precheck] asin=${input.asin} failed:`, err.message);
      }
    }
    const decision = batteryDeclaration.decideDeclaration(input.dangerousGoods, catalog);
    if (!decision.ok) {
      return res.status(422).json({ error: 'dangerous_goods_unsupported', message: decision.message });
    }
    declaration = decision.declaration;
  }

  try {
    const body = buildListingItemBody(input, spapiClient.getMarketplaceId(), declaration);
    const response = await listings.putListingsItem({
      sellerId: credentials.sellerId,
      sku: input.sku,
      body,
      credentials,
    });
    res.json({
      status: (response && response.status) || null,
      submissionId: (response && response.submissionId) || null,
      issues: (response && response.issues) || [],
    });
  } catch (err) {
    console.error(`[listings:put] asin=${input.asin} failed:`, err.message);
    res.status(502).json({ error: 'listing_failed', message: err.message });
  }
});

// GET /api/spapi/test
// ヘッダー(なければ.env)の認証情報でLWAトークン取得を1回試行し、疎通確認する。
// SP-API本体(Catalog/Pricing等)は呼ばない。トークン取得成功=連携成功とみなす。
router.get('/api/spapi/test', async (req, res) => {
  const credentials = resolveSpApiCredentials(req.headers);
  if (!credentials) {
    return res.json({ ok: false, message: SPAPI_CREDENTIALS_MISSING_MESSAGE });
  }

  try {
    await spapiAuth.getAccessToken(credentials);
    return res.json({ ok: true });
  } catch (err) {
    return res.json({ ok: false, message: err.message });
  }
});

// GET /api/keepa-test
// 利用者自身のKeepa APIキー(BYO)の疎通確認。resolveKeepaApiKeyでキーを解決し、
// (ヘッダー優先・環境変数フォールバック)、キーが無ければ400を返す
// (/api/spapi/testと違い「未設定」は入力エラーとして扱う。BYOキーは設定画面の接続テスト
// ボタンからのみ呼ばれ、未入力状態でボタンを押すこと自体が想定外のためこちらの方が分かりやすい)。
// キーがあればKeepaの /token を1回叩いてトークン残量を取得する。
router.get('/api/keepa-test', async (req, res) => {
  const apiKey = resolveKeepaApiKey(req.headers);
  if (!apiKey) {
    return res.status(400).json({ error: 'keepa_api_key_missing', message: 'Keepa APIキーが未設定です' });
  }

  try {
    const status = await keepa.getTokenStatus({ apiKey });
    return res.json({ ok: true, tokensLeft: status.tokensLeft });
  } catch (err) {
    return res.json({ ok: false, message: err.message });
  }
});

// ============================================================
// 広告配信(ads) — サーバー管理型広告。アプリ更新・サーバーデプロイなしで
// KVの内容を差し替えるだけで広告の追加・停止ができる(設計書参照)。
// ============================================================

const ADS_CONFIG_KV_KEY = 'config';
const ADS_CONFIG_CACHE_KEY = 'ads_config';
// Android用は別キー。無いときも iOS用 config へはフォールバックしない(iOSの広告ユニットIDを配らないため)。
const ADS_CONFIG_KV_KEY_ANDROID = 'config-android';
const ADS_CONFIG_CACHE_KEY_ANDROID = 'ads_config_android';
// KV未設定・キー無し・JSON破損時の安全側デフォルト(=全スロット非表示・アフィリエイトなし)。
const ADS_DEFAULT_CONFIG = { version: 0, slots: {}, affiliates: {} };

/**
 * worker.js が env.ADS_CONFIG(KVバインディング)を橋渡しした globalThis.__adsKv を取得する。
 * namespace未作成・ローカル実行など未設定時はnull。
 */
function getAdsKv() {
  return globalThis.__adsKv || null;
}

/**
 * GET /api/ads の本体(広告配信設定+アフィリエイトID)をKVから読み込む。
 * Workerメモリで60秒キャッシュしKV読み取り回数を抑える。
 * KV未設定・キー無し・JSON破損はすべて安全側(ADS_DEFAULT_CONFIG)にフォールバックする
 * (配信者=自分自身のためスロット値の検証はしないが、パース失敗だけは握りつぶす)。
 *
 * affiliates: サービス名 → アフィリエイトID(例: {"rakuten":"xxxx.xxxx..."})の文字列マップ。
 * 楽天アフィリエイトIDはアプリ運営者(自分)の収益に結びつくものであり、アプリを使う各利用者が
 * 持つものではないため、広告ユニットIDと同じくサーバー側で一元管理する
 * (アプリ本体に埋め込むとID変更のたびにアプリ更新・審査が必要になるため)。
 */
async function loadAdsConfig(platform) {
  const isAndroid = platform === 'android';
  const kvKey = isAndroid ? ADS_CONFIG_KV_KEY_ANDROID : ADS_CONFIG_KV_KEY;
  const cacheKey = isAndroid ? ADS_CONFIG_CACHE_KEY_ANDROID : ADS_CONFIG_CACHE_KEY;
  const cached = adsConfigCache.get(cacheKey);
  if (cached) return cached;

  const kv = getAdsKv();
  if (!kv) {
    adsConfigCache.set(cacheKey, ADS_DEFAULT_CONFIG);
    return ADS_DEFAULT_CONFIG;
  }

  let config = ADS_DEFAULT_CONFIG;
  try {
    const raw = await kv.get(kvKey);
    if (raw) {
      const parsed = JSON.parse(raw);
      if (parsed && typeof parsed === 'object') {
        config = {
          version: typeof parsed.version === 'number' ? parsed.version : 0,
          slots: parsed.slots && typeof parsed.slots === 'object' ? parsed.slots : {},
          affiliates:
            parsed.affiliates && typeof parsed.affiliates === 'object' ? parsed.affiliates : {},
        };
      }
    }
  } catch (err) {
    console.error('[ads] config parse failed:', err.message);
    config = ADS_DEFAULT_CONFIG;
  }

  adsConfigCache.set(cacheKey, config);
  return config;
}

// GET /api/ads — 広告配信設定。認証不要(秘匿情報を含まない)。
router.get('/api/ads', async (req, res) => {
  const platform = req.query && req.query.platform === 'android' ? 'android' : undefined;
  const config = await loadAdsConfig(platform);
  res.json(config);
});

const AD_EVENT_KINDS = ['impression', 'click'];
const AD_EVENT_STRING_MAX_LEN = 64;

/**
 * POST /api/ads/event の入力を検証する。
 * slot/adIdは非空文字列64文字まで、kindはimpression/clickの2値のみ。
 * 個人情報・端末IDは受け取らない契約のためそもそも項目自体が無い。
 */
function validateAdEventInput(body) {
  const slot = String((body && body.slot) || '').trim();
  const adId = String((body && body.adId) || '').trim();
  const kind = String((body && body.kind) || '').trim();

  if (!slot || slot.length > AD_EVENT_STRING_MAX_LEN) {
    return { ok: false, message: 'slotは1〜64文字の文字列で指定してください' };
  }
  if (!adId || adId.length > AD_EVENT_STRING_MAX_LEN) {
    return { ok: false, message: 'adIdは1〜64文字の文字列で指定してください' };
  }
  if (!AD_EVENT_KINDS.includes(kind)) {
    return { ok: false, message: `kindは ${AD_EVENT_KINDS.join(' / ')} のいずれかを指定してください` };
  }
  return { ok: true, value: { slot, adId, kind } };
}

/**
 * KVの日次カウンタ(stats:{YYYY-MM-DD}:{adId}:{kind}、UTC日付)をread-modify-writeで加算する。
 * 同時アクセスでの取りこぼし(競合)は許容する(厳密な計数は不要。おおよその傾向のみ必要なため)。
 */
async function incrementAdEventCounter(kv, adId, kind) {
  const today = new Date().toISOString().slice(0, 10); // UTC日付(YYYY-MM-DD)
  const key = `stats:${today}:${adId}:${kind}`;
  const current = await kv.get(key);
  const next = (parseInt(current, 10) || 0) + 1;
  await kv.put(key, String(next));
}

// POST /api/ads/event — 広告の表示/クリック計測。認証不要。個人情報・端末IDは記録しない。
// Response(204)はbody不可(Fetch標準のnull body status)のため、MiniRouterのjson()と
// 組み合わせられる200+空オブジェクトで代替する(設計書の許容範囲内)。
router.post('/api/ads/event', async (req, res) => {
  const validated = validateAdEventInput(req.body);
  if (!validated.ok) {
    return res.status(400).json({ error: 'invalid_request', message: validated.message });
  }

  const kv = getAdsKv();
  if (!kv) {
    // KV未設定でもアプリ側の計測呼び出しは失敗させない。
    return res.status(200).json({});
  }

  try {
    await incrementAdEventCounter(kv, validated.value.adId, validated.value.kind);
  } catch (err) {
    // 計測の失敗をアプリに波及させない(握りつぶして200)。
    console.error('[ads:event] counter update failed:', err.message);
  }

  res.status(200).json({});
});

// ============================================================
// 障害告知(notice) — アプリ起動時のお知らせポップアップ配信。
// KVは新規namespaceを作らず、既存の広告配信用ADS_CONFIG namespaceに
// 別キー(notice)で同居させる(広告用namespaceを設定配信全般に流用している)。
// ============================================================

const NOTICE_KV_KEY = 'notice';
const NOTICE_CACHE_KEY = 'notice';
const NOTICE_ID_MAX_LEN = 128;
const NOTICE_TITLE_MAX_LEN = 100;
const NOTICE_BODY_MAX_LEN = 1000;
// 告知は全ユーザーの画面に出るため、万一KVへの書き込み手段が漏れた場合に外部サイトへ
// 誘導される余地を無くす。自社サイト配下に限定しておけばフィッシングの踏み台になりにくい。
const NOTICE_URL_PREFIX = 'https://sellira.jp/';
// levelは告知の見た目(アイコン・色)を切り替えるための種別。取り得る値はこの2つのみ。
const NOTICE_LEVELS = ['info', 'warning'];

/**
 * KVに格納する告知JSONの形(例):
 * {
 *   "id": "2026-08-13-keepa-outage",
 *   "active": true,
 *   "title": "グラフの表示に不具合が発生しています",
 *   "body": "現在、価格グラフが表示されない場合があります。復旧までお待ちください。",
 *   "url": "https://sellira.jp/amalens/news/",
 *   "level": "warning"
 * }
 */

/**
 * KVから読んだ生の告知オブジェクトを検証し、配信可能な形に絞り込む。
 * フェイルセーフ設計: 少しでも不正なら null(=告知なし)を返す。誤った告知を出すよりは
 * 出さない方が安全なため、長さ上限超過等も切り詰めではなく無効化(null)で扱う。
 */
function validateNotice(parsed) {
  if (!parsed || typeof parsed !== 'object') return null;
  if (parsed.active !== true) return null;

  const id = parsed.id;
  if (typeof id !== 'string' || !id.trim() || id.length > NOTICE_ID_MAX_LEN) return null;

  const title = parsed.title;
  if (typeof title !== 'string' || !title.trim() || title.length > NOTICE_TITLE_MAX_LEN) return null;

  const body = parsed.body;
  if (typeof body !== 'string' || !body.trim() || body.length > NOTICE_BODY_MAX_LEN) return null;

  const notice = { id, title, body };

  // urlは任意。文字列かつ自社サイト配下(NOTICE_URL_PREFIX)始まりの場合のみ採用し、
  // それ以外はキー自体を省略する(url不正でも告知本体は出す)。
  if (typeof parsed.url === 'string' && parsed.url.startsWith(NOTICE_URL_PREFIX)) {
    notice.url = parsed.url;
  }

  // levelは任意。"warning"の場合のみwarningとして扱い、それ以外(info・未指定・null・
  // 型不正・未知の値すべて)は"info"に正規化する。逆(未知の値をwarningに倒す)にすると、
  // 単なるお知らせが警告表示になりユーザーを不必要に不安にさせるため、
  // 不明な場合は必ず穏やかな見た目(info)側に倒す。
  notice.level = NOTICE_LEVELS.includes(parsed.level) ? parsed.level : 'info';

  return notice;
}

/**
 * GET /api/notice の本体(障害告知)をKVから読み込む。
 * loadAdsConfig()と同じ流儀でWorkerメモリ60秒キャッシュを使う。
 * KV未設定・キー無し・JSON破損・バリデーション不正はすべてnull(=告知なし)にフォールバックする。
 */
async function loadNotice() {
  const cached = noticeCache.get(NOTICE_CACHE_KEY);
  if (cached !== undefined) return cached;

  const kv = getAdsKv();
  if (!kv) {
    noticeCache.set(NOTICE_CACHE_KEY, null);
    return null;
  }

  let notice = null;
  try {
    const raw = await kv.get(NOTICE_KV_KEY);
    if (raw) {
      const parsed = JSON.parse(raw);
      notice = validateNotice(parsed);
    }
  } catch (err) {
    console.error('[notice] config parse failed:', err.message);
    notice = null;
  }

  noticeCache.set(NOTICE_CACHE_KEY, notice);
  return notice;
}

// GET /api/notice — 障害告知(お知らせポップアップ)。認証不要(秘匿情報を含まない)。
router.get('/api/notice', async (req, res) => {
  const notice = await loadNotice();
  res.json({ notice });
});

/**
 * GET /api/admob/ssv — AdMobリワード広告のサーバーサイド検証(SSV)コールバック。
 * Googleのサーバーが「ユーザーが広告を最後まで視聴した」と確認したときだけ、署名付きの
 * GETリクエストをここへ送ってくる。この署名を検証できて初めて無料枠+5を付与する
 * (クライアントの自己申告は一切信用しない)。
 *
 * 常にHTTP 200を返す方針について(重要):
 * 「本当に広告を見たので枠を付与してよいか」という安全性の判断と、「HTTPで何を返すか」は
 * 別の話として扱う。付与の可否は署名検証・タイムスタンプの鮮度・重複(リプレイ)判定が
 * すべて通った場合のみ行い、ここは一切妥協しない。一方でHTTPステータスは、
 * Google公式FAQが「SSVコールバックには200 OKを期待する」と明言している通り、
 * 署名不正・パラメータ欠落・古いタイムスタンプなど「付与しない」結果も含めて常に200を返す。
 * 理由は2つ:
 *   1. Googleは2xx以外を「配送失敗」とみなし同じ内容で再送し続ける。不正な入力を
 *      400で拒否しても再送を止める効果はなく、無駄なリトライが延々と続くだけ。
 *   2. AdMobコンソールの「URLを確認」ボタンは、実際の広告視聴を伴わない疎通確認の
 *      リクエストを送ってくる(正規の署名を持たない)。これを400で拒否すると
 *      コンソール側の検証自体が失敗し、SSV設定を保存できなくなる。
 * 拒否した理由は常にJSONボディの `granted:false` と `reason` で表現し、HTTPステータスでは
 * 表現しない。
 */
router.get('/api/admob/ssv', async (req, res) => {
  const rawUrl = String(req.url || '');
  const qIndex = rawUrl.indexOf('?');
  if (qIndex === -1) {
    return res.status(200).json({ ok: true, granted: false, reason: 'missing_query' });
  }
  const rawQuery = rawUrl.slice(qIndex + 1);

  // 署名検証だけは生のクエリ文字列を要求する(パース済みreq.queryを使うと再エンコードで
  // signed contentのバイト列が変わってしまい検証に失敗し得るため)。
  const verification = await admobSsv.verifySsv(rawQuery);
  if (!verification.valid) {
    return res.status(200).json({ ok: true, granted: false, reason: `invalid_signature:${verification.reason}` });
  }

  // 署名検証済みなので、以降のパラメータ読み取りはパース済みのreq.queryを使ってよい。
  const query = req.query || {};

  const timestampMs = parseInt(query.timestamp, 10);
  if (!Number.isFinite(timestampMs)) {
    return res.status(200).json({ ok: true, granted: false, reason: 'invalid_timestamp' });
  }
  const now = Date.now();
  const ONE_HOUR_MS = 60 * 60 * 1000;
  const FIVE_MIN_MS = 5 * 60 * 1000;
  // 古すぎる(1時間以上前)、または未来すぎる(5分以上先。時計ずれの許容範囲を超える)通知は
  // 拒否する。リプレイの疑いがある/クロックの改ざんを疑うべき入力のため。
  if (now - timestampMs > ONE_HOUR_MS || timestampMs - now > FIVE_MIN_MS) {
    return res.status(200).json({ ok: true, granted: false, reason: 'stale_timestamp' });
  }

  const deviceId = String(query.custom_data || '').trim();
  if (!deviceId) {
    return res.status(200).json({ ok: true, granted: false, reason: 'missing_device' });
  }

  const transactionId = query.transaction_id ? String(query.transaction_id) : undefined;
  const grantResult = await deviceQuota.grantAd(deviceId, transactionId);

  res.status(200).json({
    ok: true,
    granted: !!grantResult.granted,
    duplicate: !!grantResult.duplicate,
  });
});

router.get('/oauth/login', oauth.handleOAuthLogin);
router.get('/oauth/callback', oauth.handleOAuthCallback);

router.searchCache = searchCache;
router.graphCache = graphCache;
router.graphDataCache = graphDataCache;
// テスト用途にキャッシュキー生成関数を公開する(/api/graph-dataのキャッシュヒットを仕込むため)。
router.graphDataCacheKey = graphDataCacheKey;
// テスト用途にプラン判定関数を公開する。
router.isProRequest = isProRequest;
// テスト用途にKeepa BYOキー解決関数を公開する。
router.resolveKeepaApiKey = resolveKeepaApiKey;
// テスト用途にBYOキー判定を公開する。
router.hasByoKeepaKey = hasByoKeepaKey;
// テスト用途にKeepaデモモードヘッダー判定を公開する。
router.hasKeepaDemoHeader = hasKeepaDemoHeader;
// テスト用途にスロットルインスタンス選択(BYO無しならX-Keepa-Demoを無視してglobal)を公開する。
router.keepaThrottleInstanceFor = keepaThrottleInstanceFor;
// テスト用途にデバイスID抽出関数、deviceQuotaモジュール本体を公開する。
router.deviceIdOf = deviceIdOf;
// テスト用途にデバイスID必須エラーの応答関数を公開する。
router.sendDeviceIdRequired = sendDeviceIdRequired;
// テスト用途にクライアントIP抽出関数を公開する。
router.clientIpOf = clientIpOf;
router.deviceQuota = deviceQuota;
router.attachQuota = attachQuota;
// テスト用途に定価抽出ヘルパーを公開する。
router.extractListPriceJpy = extractListPriceJpy;
// テスト用途にカタログ抽出ヘルパー(releaseDate等)を公開する。
router.extractCatalogFields = extractCatalogFields;
// テスト用途に出品系ヘルパーを公開する。
router.summarizeRestrictions = summarizeRestrictions;
router.LISTING_CONDITION_TYPES = LISTING_CONDITION_TYPES;
router.validateListingInput = validateListingInput;
router.buildListingItemBody = buildListingItemBody;
router.summarizeDangerousGoods = summarizeDangerousGoods;
router.FULFILLMENT_CHANNELS = FULFILLMENT_CHANNELS;
router.mapFeeDetailType = mapFeeDetailType;
router.buildFeesBreakdown = buildFeesBreakdown;
// テスト用途に広告配信ヘルパー・キャッシュを公開する。
router.adsConfigCache = adsConfigCache;
router.loadAdsConfig = loadAdsConfig;
router.validateAdEventInput = validateAdEventInput;
// テスト用途に障害告知配信ヘルパー・キャッシュを公開する。
router.noticeCache = noticeCache;
router.loadNotice = loadNotice;
router.validateNotice = validateNotice;
// テスト用途にAdMob SSV検証モジュールを公開する(_setKeysForTestでの鍵注入用)。
router.admobSsv = admobSsv;

router.computeKeepaBreakEven = computeKeepaBreakEven; // テスト用
module.exports = router;
