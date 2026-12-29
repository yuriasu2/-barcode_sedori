'use strict';

/**
 * Cloudflare Workers 用エントリポイント。
 * Render用の src/index.js とは独立して並行稼働する(Render動作は無改修)。
 *
 * 静的アセット(/, /assets/*)は wrangler.jsonc の assets 設定(run_worker_first)により
 * Worker手前で Cloudflare が直接配信するため、ここでの分岐は不要。
 */

// Durable Object本体を再エクスポートする(Workersランタイムがクラスを見つけるために必須。
// wrangler.jsonc の durable_objects.bindings[].class_name と一致させている)。
export { DeviceQuotaDO } from './quotaDurableObject.js';
// Keepaスロットル(共有キーのトークン推定+適応ブレーキ)のDO。グローバルに1つ。
export { KeepaThrottleDO } from './keepaThrottleDurableObject.js';
// クライアントIP単位のレート制限のDO。IPごとに1インスタンス。
export { IpRateLimitDO } from './ipRateLimitDurableObject.js';
export { BillingDO } from './billingDurableObject.js';

let routesPromise = null;

function loadRoutes() {
  if (!routesPromise) {
    // routes.js(が読み込むdeviceQuota.js)はモジュール読込時にprocess.env.BASE_DAILY_UNITS等を
    // 読むため、env→process.env コピーの後まで読込を遅延させる(初回リクエスト時のみimport)。
    routesPromise = import('./routes.js');
  }
  return routesPromise;
}

export default {
  async fetch(request, env, ctx) {
    // 初回リクエスト時に一度だけ、envバインディングの文字列値を process.env にコピーする。
    // nodejs_compat フラグにより process が存在するため、routes.js 等の process.env 参照がそのまま動く。
    for (const [k, v] of Object.entries(env)) {
      if (typeof v === 'string') process.env[k] = v;
    }

    // KVバインディング(オブジェクト)はprocess.envへコピーできない(文字列専用)ため、
    // globalThisへ橋渡しする。routes.js側は globalThis.__adsKv を直接参照する
    // (envをroutes.jsまで引き回す既存の仕組みが無いための簡易な受け渡し)。
    globalThis.__adsKv = env.ADS_CONFIG || null;

    // 無料枠ユニットのDurable Objectバインディング。deviceQuota.js側は
    // globalThis.__quotaDO を直接参照する(__adsKvと同じ簡易な受け渡し方式)。
    globalThis.__quotaDO = env.DEVICE_QUOTA || null;

    // Keepaスロットルのバインディング。keepaThrottle.js側がglobalThis経由で参照する
    // (__quotaDOと同じ簡易な受け渡し方式)。
    globalThis.__keepaThrottleDO = env.KEEPA_THROTTLE || null;

    // IPレート制限のバインディング。ipRateLimit.js側がglobalThis経由で参照する
    // (__quotaDO/__keepaThrottleDOと同じ簡易な受け渡し方式)。
    globalThis.__ipRateLimitDO = env.IP_RATE_LIMIT || null;
    globalThis.__billingDO = env.BILLING || null;

    // 検索を待たせずに送るバックグラウンド処理(Keepaトークン残量のSlack通知)を
    // ctx.waitUntilへ渡すための橋渡し(routes.jsにctxを引き回す仕組みが無いため)。
    globalThis.__execCtx = ctx;

    const url = new URL(request.url);

    // 共有キャッシュ(sharedCache.js)がCache APIのキャッシュキーURLを組み立てるためのオリジン。
    // 自ゾーンのURLでなければ put が保存されない実装差があるため、実際のリクエストの
    // オリジンをそのまま使う(__adsKv等と同じ簡易な受け渡し方式)。
    globalThis.__cacheOrigin = url.origin;

    // /health は routes.js に依存させず即応させる(index.jsと同じ挙動)
    if (request.method === 'GET' && url.pathname === '/health') {
      return new Response(JSON.stringify({ status: 'ok' }), {
        status: 200,
        headers: { 'Content-Type': 'application/json; charset=utf-8' },
      });
    }

    // routes.js は CommonJS(module.exports = router)。バンドラのESM相互運用により
    // 名前空間の default に本体が入る場合と、プロパティが直接コピーされる場合の両方に対応する。
    const routesModule = await loadRoutes();
    const router = routesModule.default || routesModule;
    const response = router.fetchHandler()(request);
    // Keepaを呼ぶ経路は、クライアントが通信を切っても取得とキャッシュ保存を最後まで続ける
    // (打ち切られるとコアレッシングの登録が残り、同じ商品が取り直せなくなる)。
    // globalThis.__execCtxは並行リクエストで上書きされるため、引数のctxを直接使う。
    if (request.method === 'GET' && (url.pathname === '/api/search' || url.pathname === '/api/graph-data')) {
      ctx.waitUntil(response.catch(() => {}));
    }
    return response;
  },
};
