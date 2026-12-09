'use strict';

/**
 * SP-API (Amazon Selling Partner API) OAuth認可フロー。
 *
 * GET /oauth/login    : Seller Centralの認可画面へリダイレクトする(state発行)。
 * GET /oauth/callback : Amazon側から spapi_oauth_code / state / selling_partner_id を受け取り、
 *                       LWAトークンエンドポイントでrefresh_tokenを取得し、
 *                       iOSアプリへディープリンク(barcodesedori://spapi-auth)で引き渡す。
 *
 * refresh_tokenは将来Supabase等のDBに永続化する設計とし、現時点ではメモリにも保持せず、
 * レスポンスHTML生成後は変数参照が失われて破棄される(ファイル・DB・ログいずれにも書き込まない)。
 *
 * stateの持ち方について(重要):
 * かつてはstate文字列をモジュールスコープのMap(インメモリ)へ保存していたが、
 * Cloudflare Workersは /oauth/login と /oauth/callback を別isolateへ振り分け得るため、
 * コールバック側のisolateにログイン側で保存したstateが存在せず「認証セッションが無効です」
 * で連携が失敗する不具合が本番で確認された。同じ問題は過去にdeviceQuota(旧実装)でも
 * 発生しており(quotaDurableObject.js冒頭コメント参照)、そのときはDurable Objectで
 * 状態を一箇所に集約して解決した。しかしstateはユーザーがAmazonの承認画面に滞在する間
 * (数十秒〜数分)保持できればよく、サーバー側の永続状態は本質的に不要なので、
 * ここではDOを増やすのではなく「サーバー側に状態を持たない自己完結トークン」にする方式を採る。
 *
 * 新方式: state = `<issuedAtMs>.<nonce>.<hmacHex>`
 * - issuedAtMs: 発行時刻(ミリ秒)
 * - nonce: ランダム値(推測不能性の担保。署名対象に含めることで改ざん検知にも使う)
 * - hmacHex: `${issuedAtMs}.${nonce}` に対するHMAC-SHA256署名(hex)
 * 検証は「署名が正しいこと」+「発行からSTATE_TTL_MS以内であること」の2点のみ。
 * どちらもサーバー側の状態(Map/DO/DB)を一切参照せずに判定できるため、
 * /oauth/login と /oauth/callback が別isolateであっても問題なく検証できる。
 * 一方でこの方式は原理上「一度きりの使い捨て」を保証できない(署名とTTLが有効な間は
 * 同じstateを何度でも検証に通せる)。これはAmazon側が同一state・同一認可コードを
 * 使った再送を許さない(認可コードは一度きりで無効化される)ため実害は無いと判断している。
 *
 * Android向け(2026-12-09追加): Androidでは任意のアプリが同じカスタムスキームを登録できるため、
 * refresh tokenを平文のディープリンクで返さない。/oauth/login?platform=android&pk=<公開鍵> で
 * アプリの使い捨てP-256公開鍵(非圧縮点65バイトのbase64url)を受け取り、stateへ署名付きで埋め込む
 * (4要素: `<issuedAtMs>.<nonce>.<payload>.<hmacHex>`、署名対象は`<issuedAtMs>.<nonce>.<payload>`)。
 * コールバックでは ECDH(P-256) -> HKDF-SHA256 -> AES-256-GCM で暗号化して
 * `barcodesedori://spapi-auth?v=2&epk=&iv=&ct=` を返す。iOS向け(3要素state・平文リンク)は不変。
 *
 * 署名鍵はOAUTH_STATE_SECRET(既存のWorker secretとは別の専用環境変数)を使う。
 * 未設定時は署名できないため、黙って署名なしで通す(=誰でも偽造stateを作れてしまう)ことは
 * 絶対に避け、/oauth/login 自体を503で拒否する(フェイルセーフ優先)。
 *
 * 実行環境について(Node版 src/index.js と Workers版 src/worker.js の両方で動く):
 * HMAC署名にはNode専用の crypto.createHmac ではなく、Node 18+・Cloudflare Workersの
 * 両方でグローバルに使える crypto.subtle (WebCrypto) を使う(admobSsv.jsの
 * getSubtle()と同じ流儀)。乱数生成(nonce)は元々のstate生成と同じくNodeの
 * crypto.randomBytes を使う(worker.js側でnodejs_compatが有効なため、Workers上でも
 * 既存コードとして動作実績がある)。
 */

const crypto = require('crypto');

const LWA_TOKEN_URL = 'https://api.amazon.com/auth/o2/token';

const STATE_TTL_MS = 10 * 60 * 1000; // 10分

// Android向け暗号化(サーバーとAndroidアプリで一致させる。変えない)
const AUTH_V2_LABEL = 'sellerlens-spapi-auth-v2';

/** globalThis.crypto.subtle優先、無ければNodeのwebcryptoへフォールバックする(admobSsv.jsと同じ)。 */
function getSubtle() {
  if (globalThis.crypto && globalThis.crypto.subtle) return globalThis.crypto.subtle;
  // eslint-disable-next-line global-require
  return require('crypto').webcrypto.subtle;
}

/** HMAC-SHA256用の鍵をインポートする。secretはOAUTH_STATE_SECRETの生文字列。 */
async function importHmacKey(secret) {
  const subtle = getSubtle();
  return subtle.importKey(
    'raw',
    new TextEncoder().encode(secret),
    { name: 'HMAC', hash: 'SHA-256' },
    false,
    ['sign', 'verify']
  );
}

function bytesToHex(buf) {
  return Array.from(new Uint8Array(buf))
    .map((b) => b.toString(16).padStart(2, '0'))
    .join('');
}

/** hex文字列をUint8Arrayへ変換する。長さが奇数・非hex文字を含む場合はnullを返す。 */
function hexToBytes(hex) {
  if (typeof hex !== 'string' || hex.length === 0 || hex.length % 2 !== 0) return null;
  if (!/^[0-9a-fA-F]+$/.test(hex)) return null;
  const bytes = new Uint8Array(hex.length / 2);
  for (let i = 0; i < bytes.length; i += 1) {
    bytes[i] = parseInt(hex.substr(i * 2, 2), 16);
  }
  return bytes;
}

function bytesToBase64Url(buf) {
  return Buffer.from(buf).toString('base64url');
}

/** base64url(パディング無し)文字列をUint8Arrayへ。形式が不正ならnull。 */
function base64UrlToBytes(str) {
  if (typeof str !== 'string' || str.length === 0 || !/^[A-Za-z0-9_-]+$/.test(str)) return null;
  return new Uint8Array(Buffer.from(str, 'base64url'));
}

/** 公開鍵(65バイト・先頭0x04)の形をチェックする。曲線上の点かどうかは別途importKeyで確認する。 */
function isUncompressedPointShape(bytes) {
  return bytes instanceof Uint8Array && bytes.length === 65 && bytes[0] === 0x04;
}

/** アプリの公開鍵をP-256のECDH鍵としてインポートする(曲線上に無い点はここで例外になる)。 */
async function importAppPublicKey(bytes) {
  return getSubtle().importKey('raw', bytes, { name: 'ECDH', namedCurve: 'P-256' }, false, []);
}

/**
 * 新しいstateを生成する。OAUTH_STATE_SECRET未設定時はnullを返す
 * (呼び出し側=handleOAuthLoginがフェイルセーフに倒して503にする)。
 * @param {number} [nowOverride] テスト用: 発行時刻を固定したいときに渡す。
 * @param {{platform: 'android', publicKey: string}} [extra] Android用。publicKeyは65バイトの点のbase64url。
 *   省略時は従来どおりの3要素state。
 */
async function _createState(nowOverride, extra) {
  const secret = process.env.OAUTH_STATE_SECRET;
  if (!secret) return null;

  const issuedAtMs = nowOverride !== undefined ? nowOverride : Date.now();
  const nonce = crypto.randomBytes(16).toString('hex');
  let signedPart = `${issuedAtMs}.${nonce}`;
  if (extra) {
    const payload = Buffer.from(
      JSON.stringify({ p: extra.platform, pk: extra.publicKey }),
      'utf8'
    ).toString('base64url');
    signedPart = `${signedPart}.${payload}`;
  }
  const key = await importHmacKey(secret);
  const signature = await getSubtle().sign('HMAC', key, new TextEncoder().encode(signedPart));
  return `${signedPart}.${bytesToHex(signature)}`;
}

/**
 * stateを検証して中身を返す。署名が正しく、かつ発行からSTATE_TTL_MS以内なら valid: true。
 * - 3要素(iOS): platform 'ios'、publicKey null。
 * - 4要素(Android): payloadが {p:'android', pk:<65バイト・先頭0x04>} であること。署名はpayloadまで含む。
 * - それ以外の要素数は無効。
 * サーバー側の状態は参照しない(自己完結トークンのため「消費」の概念は無い)。
 */
async function _readState(state) {
  const invalid = { valid: false, platform: 'ios', publicKey: null };
  if (!state || typeof state !== 'string') return invalid;
  const secret = process.env.OAUTH_STATE_SECRET;
  if (!secret) return invalid;

  const parts = state.split('.');
  if (parts.length !== 3 && parts.length !== 4) return invalid;
  if (parts.some((p) => !p)) return invalid;
  const isAndroid = parts.length === 4;
  const [issuedAtStr, nonce] = parts;
  const signatureHex = parts[parts.length - 1];
  const signedPart = parts.slice(0, parts.length - 1).join('.');

  const issuedAtMs = Number(issuedAtStr);
  if (!Number.isFinite(issuedAtMs)) return invalid;

  const signatureBytes = hexToBytes(signatureHex);
  if (!signatureBytes) return invalid;

  const key = await importHmacKey(secret);
  const valid = await getSubtle().verify(
    'HMAC',
    key,
    signatureBytes,
    new TextEncoder().encode(signedPart)
  );
  if (!valid) return invalid;

  if (Date.now() - issuedAtMs > STATE_TTL_MS) return invalid;

  if (!isAndroid) return { valid: true, platform: 'ios', publicKey: null };

  // 署名は正しいが、payloadの中身も厳密に確認する。
  let parsed;
  try {
    const payloadBytes = base64UrlToBytes(parts[2]);
    if (!payloadBytes) return invalid;
    parsed = JSON.parse(Buffer.from(payloadBytes).toString('utf8'));
  } catch (_) {
    return invalid;
  }
  if (!parsed || typeof parsed !== 'object' || parsed.p !== 'android') return invalid;
  const publicKey = base64UrlToBytes(parsed.pk);
  if (!isUncompressedPointShape(publicKey)) return invalid;
  return { valid: true, platform: 'android', publicKey };
}

/**
 * stateを検証する(true/false)。_readStateのvalidを返す。
 * 関数名は呼び出し側との互換のため_verifyAndConsumeStateのまま残す。
 */
async function _verifyAndConsumeState(state) {
  return (await _readState(state)).valid;
}

/**
 * アプリの公開鍵宛てにpayloadを暗号化する(ECDH P-256 -> HKDF-SHA256 -> AES-256-GCM)。
 * 方式は固定(Android側と一致):
 * - key = HKDF-SHA256(ikm=ECDH共有秘密のX座標32バイト, salt=ゼロ32バイト,
 *         info=UTF8("sellerlens-spapi-auth-v2") || epk(65) || アプリ公開鍵(65), 32バイト)
 * - ct = AES-256-GCM(key, iv(12バイト乱数), UTF8(JSON.stringify(payload)), AAD=UTF8(ラベル)) の暗号文||タグ16バイト
 * @returns {Promise<{epk: string, iv: string, ct: string}>} 3つともbase64url(パディング無し)
 */
async function _encryptForApp(appPublicKey, payload) {
  const subtle = getSubtle();
  if (!isUncompressedPointShape(appPublicKey)) {
    throw new Error('invalid app public key');
  }
  const appKey = await importAppPublicKey(appPublicKey);
  const ephemeral = await subtle.generateKey({ name: 'ECDH', namedCurve: 'P-256' }, true, ['deriveBits']);
  const epk = new Uint8Array(await subtle.exportKey('raw', ephemeral.publicKey));
  const shared = await subtle.deriveBits({ name: 'ECDH', public: appKey }, ephemeral.privateKey, 256);

  const hkdfKey = await subtle.importKey('raw', shared, 'HKDF', false, ['deriveKey']);
  const label = new TextEncoder().encode(AUTH_V2_LABEL);
  const info = new Uint8Array(label.length + epk.length + appPublicKey.length);
  info.set(label, 0);
  info.set(epk, label.length);
  info.set(appPublicKey, label.length + epk.length);
  const aesKey = await subtle.deriveKey(
    { name: 'HKDF', hash: 'SHA-256', salt: new Uint8Array(32), info },
    hkdfKey,
    { name: 'AES-GCM', length: 256 },
    false,
    ['encrypt']
  );

  const iv = crypto.randomBytes(12);
  const ct = await subtle.encrypt(
    { name: 'AES-GCM', iv, additionalData: label },
    aesKey,
    new TextEncoder().encode(JSON.stringify(payload))
  );
  return { epk: bytesToBase64Url(epk), iv: bytesToBase64Url(iv), ct: bytesToBase64Url(new Uint8Array(ct)) };
}

// テストで暗号化失敗を再現するための差し込み口(呼び出しはここ経由)。
const _internals = { encryptForApp: _encryptForApp };

function escapeHtml(str) {
  return String(str)
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&#39;');
}

function renderErrorHtml(title, message) {
  return `<!DOCTYPE html>
<html lang="ja">
<head><meta charset="utf-8"><title>${escapeHtml(title)}</title></head>
<body>
  <h1>${escapeHtml(title)}</h1>
  <p>${escapeHtml(message)}</p>
</body>
</html>`;
}

/**
 * GET /oauth/login
 * Seller Centralの認可画面(consent)へリダイレクトする。
 */
async function handleOAuthLogin(req, res) {
  const spapiAppId = process.env.SPAPI_APP_ID;
  if (!spapiAppId) {
    return res
      .status(500)
      .html(
        renderErrorHtml(
          '設定エラー',
          'SPAPI_APP_IDが設定されていません。サーバーの.envにSPAPI_APP_ID(Seller Centralのアプリ管理に表示されるapplication_id)を設定してください。'
        )
      );
  }

  const sellerCentralUrl = process.env.SELLER_CENTRAL_URL || 'https://sellercentral.amazon.co.jp';

  const query = req.query || {};
  let stateExtra;
  if (query.platform === 'android') {
    // Android: アプリの使い捨て公開鍵を検証し、stateへ埋め込む。不正ならAmazonへ行かせない。
    const pkBytes = base64UrlToBytes(query.pk);
    let pkOk = isUncompressedPointShape(pkBytes);
    if (pkOk) {
      try {
        await importAppPublicKey(pkBytes);
      } catch (_) {
        pkOk = false;
      }
    }
    if (!pkOk) {
      return res
        .status(400)
        .html(renderErrorHtml('リクエストエラー', 'アプリの公開鍵(pk)が不正です。アプリを更新してもう一度お試しください。'));
    }
    stateExtra = { platform: 'android', publicKey: query.pk };
  }

  const state = await _createState(undefined, stateExtra);
  if (state === null) {
    // OAUTH_STATE_SECRET未設定。署名鍵が無いとstateの真正性を検証できないため、
    // 黙って署名なしのstateで通す(=第三者が偽造したstateでコールバックを騙せてしまう)
    // よりも、フェイルセーフに倒してログイン自体を503で拒否する。
    return res
      .status(503)
      .html(
        renderErrorHtml(
          '設定エラー',
          'サーバー設定が未完了です。しばらくしてから再度お試しください。'
        )
      );
  }

  const authorizationParams = new URLSearchParams({
    application_id: spapiAppId,
    state,
  });
  // Draft版を明示的に試験するときだけ付ける。未設定の本番フローではPublished版を認可する。
  if (process.env.SPAPI_AUTH_VERSION === 'beta') {
    authorizationParams.set('version', 'beta');
  }
  const redirectUrl = `${sellerCentralUrl}/apps/authorize/consent?${authorizationParams.toString()}`;

  return res.redirect(redirectUrl);
}

/**
 * GET /oauth/callback
 * Amazonからのリダイレクトを受け取り、LWAトークン交換を行う。
 */
async function handleOAuthCallback(req, res) {
  const query = req.query || {};
  const state = query.state;
  const spapiOauthCode = query.spapi_oauth_code;
  const sellingPartnerId = query.selling_partner_id;

  const stateInfo = await _readState(state);
  if (!stateInfo.valid) {
    return res
      .status(403)
      .html(renderErrorHtml('認証エラー', '認証セッションが無効です。もう一度お試しください。'));
  }

  if (!spapiOauthCode) {
    return res
      .status(400)
      .html(renderErrorHtml('認証エラー', '認可コードが取得できませんでした。もう一度お試しください。'));
  }

  const clientId = process.env.LWA_CLIENT_ID;
  const clientSecret = process.env.LWA_CLIENT_SECRET;
  const redirectUri = process.env.LWA_REDIRECT_URI;

  if (!clientId || !clientSecret || !redirectUri) {
    return res
      .status(500)
      .html(
        renderErrorHtml(
          '設定エラー',
          'サーバーにLWA_CLIENT_ID / LWA_CLIENT_SECRET / LWA_REDIRECT_URIが設定されていません。'
        )
      );
  }

  const body = new URLSearchParams({
    grant_type: 'authorization_code',
    code: spapiOauthCode,
    redirect_uri: redirectUri,
    client_id: clientId,
    client_secret: clientSecret,
  });

  let tokenJson;
  try {
    const tokenRes = await fetch(LWA_TOKEN_URL, {
      method: 'POST',
      headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
      body: body.toString(),
    });

    if (!tokenRes.ok) {
      // 機密情報を含まない範囲(ステータスコードのみ)でログ・レスポンスに含める
      console.error(`[oauth] LWA token exchange failed: status=${tokenRes.status}`);
      return res
        .status(502)
        .html(
          renderErrorHtml(
            '認証エラー',
            `Amazonとのトークン交換に失敗しました(status: ${tokenRes.status})。もう一度お試しください。`
          )
        );
    }

    tokenJson = await tokenRes.json();
  } catch (err) {
    console.error('[oauth] LWA token exchange request error:', err.message);
    return res
      .status(502)
      .html(renderErrorHtml('認証エラー', 'Amazonとの通信中にエラーが発生しました。もう一度お試しください。'));
  }

  if (!tokenJson || !tokenJson.access_token || !tokenJson.refresh_token) {
    console.error('[oauth] LWA token response missing access_token/refresh_token');
    return res
      .status(502)
      .html(
        renderErrorHtml(
          '認証エラー',
          'Amazonからのトークン応答が不正です。もう一度お試しください。'
        )
      );
  }

  // refreshTokenはローカル変数にのみ保持し、レスポンスHTML生成後は参照を持たない
  // (ファイル・DB・ログいずれにも書き込まない)。
  //
  // かつてはこのページに手動コピー用のtextareaでトークンを平文表示していたが、
  // 貼り付け先だったアプリの手動入力欄が既に廃止されており、案内先が存在しないまま
  // ブラウザの履歴・キャッシュにトークンを残すだけになっていたため削除した(2026-08-21)。
  // トークンはディープリンクでのみアプリへ渡す。
  const refreshToken = tokenJson.refresh_token;

  let deepLinkUrl;
  if (stateInfo.platform === 'android') {
    // Android: 平文では返さず、アプリの公開鍵宛てに暗号化する。失敗しても平文へは落とさない。
    // (ここで例外を握る際、トークンや出品者IDをログへ出さない)
    try {
      const { epk, iv, ct } = await _internals.encryptForApp(stateInfo.publicKey, {
        refresh_token: refreshToken,
        selling_partner_id: sellingPartnerId || '',
      });
      deepLinkUrl = `barcodesedori://spapi-auth?v=2&epk=${epk}&iv=${iv}&ct=${ct}`;
    } catch (_) {
      console.error('[oauth] android payload encryption failed');
      return res
        .status(500)
        .html(renderErrorHtml('認証エラー', '認証結果の暗号化に失敗しました。もう一度お試しください。'));
    }
  } else {
    deepLinkUrl = `barcodesedori://spapi-auth?refresh_token=${encodeURIComponent(
      refreshToken
    )}&selling_partner_id=${encodeURIComponent(sellingPartnerId || '')}`;
  }

  const html = `<!DOCTYPE html>
<html lang="ja">
<head>
  <meta charset="utf-8">
  <meta http-equiv="refresh" content="0;url=${escapeHtml(deepLinkUrl)}">
  <title>SP-API認証完了</title>
</head>
<body>
  <h1>SP-API認証が完了しました</h1>
  <p>アプリに自動で戻ります。戻らない場合は下のリンクをタップしてください。</p>
  <p><a href="${escapeHtml(deepLinkUrl)}">アプリに戻る</a></p>
  <script>
    location.href = ${JSON.stringify(deepLinkUrl)};
  </script>
</body>
</html>`;

  return res.status(200).html(html);
}

module.exports = {
  handleOAuthLogin,
  handleOAuthCallback,
  _createState,
  _verifyAndConsumeState,
  _readState,
  _encryptForApp,
  _internals,
  STATE_TTL_MS,
};
