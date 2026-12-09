'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');

const oauth = require('../src/oauth');

const TEST_SECRET = 'test-oauth-state-secret';

// 注意: fnが非同期(Promiseを返す)場合、finally節がfnの内部処理(awaitを跨ぐ箇所)より
// 先に実行されてしまうと、fnの途中でprocess.envが元に戻ってしまう(_createState/
// _verifyAndConsumeStateはcrypto.subtle呼び出しでawaitを挟むため特に問題になる)。
// そのためwithEnv自体をasyncにし、fn()の結果を必ずawaitしてから env を復元する。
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
      if (saved[key] === undefined) {
        delete process.env[key];
      } else {
        process.env[key] = saved[key];
      }
    }
  }
}

function createMockRes() {
  const res = {
    statusCode: 200,
    body: null,
    headers: {},
    status(code) {
      this.statusCode = code;
      return this;
    },
    json(payload) {
      this.body = payload;
      return this;
    },
    html(str) {
      this.body = str;
      return this;
    },
    redirect(url) {
      this.statusCode = this.statusCode === 200 ? 302 : this.statusCode;
      this.headers.Location = url;
      return this;
    },
  };
  return res;
}

function createMockReq({ query = {}, headers = {} } = {}) {
  return { query, headers, method: 'GET' };
}

// ---------------------------------------------------------------------------
// state生成・検証・改ざん・期限切れ
//
// 新方式(自己完結トークン: `<issuedAtMs>.<nonce>.<hmacHex>`)では、stateの真正性は
// OAUTH_STATE_SECRETによるHMAC署名のみで担保する。サーバー側の状態(Map/DO)を
// 持たないため、「一度きりの消費」ではなく「署名が正しく、かつTTL以内であるか」だけを
// 検証する(oauth.js冒頭コメント参照)。
// ---------------------------------------------------------------------------

test('oauth._createState: OAUTH_STATE_SECRET設定時、署名付きstateを生成できる', async () => {
  await withEnv({ OAUTH_STATE_SECRET: TEST_SECRET }, async () => {
    const state = await oauth._createState();
    assert.equal(typeof state, 'string');
    const parts = state.split('.');
    assert.equal(parts.length, 3);
    const [issuedAtStr, nonce, sigHex] = parts;
    assert.ok(Number.isFinite(Number(issuedAtStr)));
    assert.match(nonce, /^[0-9a-f]{32}$/);
    assert.match(sigHex, /^[0-9a-f]+$/);
  });
});

test('oauth._createState: OAUTH_STATE_SECRET未設定ならnullを返す', async () => {
  await withEnv({ OAUTH_STATE_SECRET: undefined }, async () => {
    const state = await oauth._createState();
    assert.equal(state, null);
  });
});

test('oauth._verifyAndConsumeState: 正しく生成されたstateは有効(何度検証しても有効=自己完結トークンのため消費されない)', async () => {
  await withEnv({ OAUTH_STATE_SECRET: TEST_SECRET }, async () => {
    const state = await oauth._createState();
    assert.equal(await oauth._verifyAndConsumeState(state), true);
    assert.equal(await oauth._verifyAndConsumeState(state), true);
  });
});

test('oauth._verifyAndConsumeState: 存在しない(形式が不正な)stateは無効', async () => {
  await withEnv({ OAUTH_STATE_SECRET: TEST_SECRET }, async () => {
    assert.equal(await oauth._verifyAndConsumeState('nonexistent-state-xxxx'), false);
    assert.equal(await oauth._verifyAndConsumeState(''), false);
    assert.equal(await oauth._verifyAndConsumeState(null), false);
  });
});

test('oauth._verifyAndConsumeState: 改ざんしたstateは拒否される(署名部分を書き換え)', async () => {
  await withEnv({ OAUTH_STATE_SECRET: TEST_SECRET }, async () => {
    const state = await oauth._createState();
    const [issuedAtStr, nonce, sigHex] = state.split('.');
    // 署名の先頭1文字を別の16進文字へ変える(同じ長さを保ったまま改ざん)。
    const tamperedChar = sigHex[0] === 'a' ? 'b' : 'a';
    const tamperedSig = tamperedChar + sigHex.slice(1);
    const tampered = `${issuedAtStr}.${nonce}.${tamperedSig}`;
    assert.equal(await oauth._verifyAndConsumeState(tampered), false);
  });
});

test('oauth._verifyAndConsumeState: nonceを書き換えたstateも拒否される(署名対象の改ざん)', async () => {
  await withEnv({ OAUTH_STATE_SECRET: TEST_SECRET }, async () => {
    const state = await oauth._createState();
    const [issuedAtStr, nonce, sigHex] = state.split('.');
    const tamperedNonce = nonce.split('').reverse().join('');
    const tampered = `${issuedAtStr}.${tamperedNonce}.${sigHex}`;
    assert.equal(await oauth._verifyAndConsumeState(tampered), false);
  });
});

test('oauth._verifyAndConsumeState: TTL(STATE_TTL_MS)超過は拒否される', async () => {
  await withEnv({ OAUTH_STATE_SECRET: TEST_SECRET }, async () => {
    const expiredIssuedAt = Date.now() - oauth.STATE_TTL_MS - 1000;
    const state = await oauth._createState(expiredIssuedAt);
    assert.equal(await oauth._verifyAndConsumeState(state), false);
  });
});

test('oauth._verifyAndConsumeState: 別のOAUTH_STATE_SECRETで生成されたstateは拒否される', async () => {
  const state = await withEnv({ OAUTH_STATE_SECRET: 'secret-a' }, () => oauth._createState());
  await withEnv({ OAUTH_STATE_SECRET: 'secret-b' }, async () => {
    assert.equal(await oauth._verifyAndConsumeState(state), false);
  });
});

test('oauth._verifyAndConsumeState: OAUTH_STATE_SECRET未設定なら検証も常に無効', async () => {
  const state = await withEnv({ OAUTH_STATE_SECRET: TEST_SECRET }, () => oauth._createState());
  await withEnv({ OAUTH_STATE_SECRET: undefined }, async () => {
    assert.equal(await oauth._verifyAndConsumeState(state), false);
  });
});

// ---------------------------------------------------------------------------
// GET /oauth/login
// ---------------------------------------------------------------------------

test('handleOAuthLogin: SPAPI_APP_IDが未設定なら500', async () => {
  await withEnv({ SPAPI_APP_ID: undefined, OAUTH_STATE_SECRET: TEST_SECRET }, async () => {
    const req = createMockReq();
    const res = createMockRes();
    await oauth.handleOAuthLogin(req, res);
    assert.equal(res.statusCode, 500);
    assert.equal(typeof res.body, 'string');
    assert.match(res.body, /SPAPI_APP_ID/);
  });
});

test('handleOAuthLogin: OAUTH_STATE_SECRET未設定なら503(フェイルセーフ。署名なしでは通さない)', async () => {
  await withEnv(
    { SPAPI_APP_ID: 'test-app-id', OAUTH_STATE_SECRET: undefined },
    async () => {
      const req = createMockReq();
      const res = createMockRes();
      await oauth.handleOAuthLogin(req, res);
      assert.equal(res.statusCode, 503);
      assert.equal(typeof res.body, 'string');
    }
  );
});

test('handleOAuthLogin: 本番認可URLにはversionパラメータを付けない', async () => {
  await withEnv(
    {
      SPAPI_APP_ID: 'test-app-id',
      SELLER_CENTRAL_URL: 'https://sellercentral.amazon.co.jp',
      OAUTH_STATE_SECRET: TEST_SECRET,
      SPAPI_AUTH_VERSION: undefined,
    },
    async () => {
      const req = createMockReq();
      const res = createMockRes();
      await oauth.handleOAuthLogin(req, res);

      assert.equal(res.statusCode, 302);
      const location = res.headers.Location;
      assert.equal(typeof location, 'string');
      assert.match(location, /^https:\/\/sellercentral\.amazon\.co\.jp\/apps\/authorize\/consent\?/);
      assert.match(location, /application_id=test-app-id/);
      assert.match(location, /state=\d+\.[0-9a-f]{32}\.[0-9a-f]+/);
      assert.equal(new URL(location).searchParams.has('version'), false);
    }
  );
});

test('handleOAuthLogin: SPAPI_AUTH_VERSION=betaの場合だけversion=betaを付ける', async () => {
  await withEnv(
    {
      SPAPI_APP_ID: 'test-app-id',
      SELLER_CENTRAL_URL: 'https://sellercentral.amazon.co.jp',
      OAUTH_STATE_SECRET: TEST_SECRET,
      SPAPI_AUTH_VERSION: 'beta',
    },
    async () => {
      const res = createMockRes();
      await oauth.handleOAuthLogin(createMockReq(), res);

      assert.equal(res.statusCode, 302);
      assert.equal(new URL(res.headers.Location).searchParams.get('version'), 'beta');
    }
  );
});

// ---------------------------------------------------------------------------
// GET /oauth/callback
// ---------------------------------------------------------------------------

test('handleOAuthCallback: 存在しないstateは403', async () => {
  await withEnv({ OAUTH_STATE_SECRET: TEST_SECRET }, async () => {
    const req = createMockReq({
      query: { state: 'invalid-state', spapi_oauth_code: 'x', selling_partner_id: 'y' },
    });
    const res = createMockRes();
    await oauth.handleOAuthCallback(req, res);
    assert.equal(res.statusCode, 403);
    assert.equal(typeof res.body, 'string');
  });
});

test('handleOAuthCallback: LWA_REDIRECT_URI未設定ならトークン交換前に500', async (t) => {
  const originalFetch = global.fetch;
  let fetchCalled = false;
  global.fetch = async () => {
    fetchCalled = true;
    throw new Error('fetch must not be called');
  };
  t.after(() => {
    global.fetch = originalFetch;
  });

  await withEnv(
    {
      LWA_CLIENT_ID: 'env-client-id',
      LWA_CLIENT_SECRET: 'env-client-secret',
      LWA_REDIRECT_URI: undefined,
      OAUTH_STATE_SECRET: TEST_SECRET,
    },
    async () => {
      const state = await oauth._createState();
      const res = createMockRes();
      await oauth.handleOAuthCallback(
        createMockReq({ query: { state, spapi_oauth_code: 'auth-code-xyz', selling_partner_id: 'SP123' } }),
        res
      );

      assert.equal(res.statusCode, 500);
      assert.equal(fetchCalled, false);
      assert.match(res.body, /LWA_REDIRECT_URI/);
    }
  );
});

test('handleOAuthCallback: LWA交換へ登録済みredirect_uriを完全一致で送信する', async (t) => {
  const originalFetch = global.fetch;
  let requestBody;
  global.fetch = async (_url, options) => {
    requestBody = new URLSearchParams(options.body);
    return {
      ok: true,
      status: 200,
      json: async () => ({ access_token: 'test-access-token', refresh_token: 'test-refresh-token' }),
    };
  };

  t.after(() => {
    global.fetch = originalFetch;
  });

  await withEnv(
    {
      LWA_CLIENT_ID: 'env-client-id',
      LWA_CLIENT_SECRET: 'env-client-secret',
      LWA_REDIRECT_URI: 'https://api.sellira.jp/oauth/callback',
      OAUTH_STATE_SECRET: TEST_SECRET,
    },
    async () => {
      const state = await oauth._createState();
      const req = createMockReq({
        query: { state, spapi_oauth_code: 'auth-code-xyz', selling_partner_id: 'SP123' },
      });
      const res = createMockRes();
      await oauth.handleOAuthCallback(req, res);

      assert.equal(res.statusCode, 200);
      assert.equal(requestBody.get('redirect_uri'), 'https://api.sellira.jp/oauth/callback');
      assert.equal(typeof res.body, 'string');
      assert.match(res.body, /barcodesedori:\/\/spapi-auth/);
      assert.match(res.body, new RegExp(`refresh_token=${encodeURIComponent('test-refresh-token')}`));
      // 機密情報(client_secret)がHTMLに含まれないこと
      assert.doesNotMatch(res.body, /env-client-secret/);
    }
  );
});

test('handleOAuthCallback: LWA交換失敗時(res.ok=false)は502でエラーHTML、機密情報を含まない', async (t) => {
  const originalFetch = global.fetch;
  global.fetch = async () => ({
    ok: false,
    status: 400,
    json: async () => ({ error: 'invalid_grant' }),
  });

  t.after(() => {
    global.fetch = originalFetch;
  });

  await withEnv(
    {
      LWA_CLIENT_ID: 'env-client-id',
      LWA_CLIENT_SECRET: 'env-client-secret',
      LWA_REDIRECT_URI: 'https://api.sellira.jp/oauth/callback',
      OAUTH_STATE_SECRET: TEST_SECRET,
    },
    async () => {
      const state = await oauth._createState();
      const req = createMockReq({
        query: { state, spapi_oauth_code: 'auth-code-xyz', selling_partner_id: 'SP123' },
      });
      const res = createMockRes();
      await oauth.handleOAuthCallback(req, res);

      assert.equal(res.statusCode, 502);
      assert.equal(typeof res.body, 'string');
      assert.doesNotMatch(res.body, /env-client-secret/);
    }
  );
});

// ---------------------------------------------------------------------------
// Android向け: 公開鍵つきstate / 戻りの暗号化(ECDH P-256 + HKDF-SHA256 + AES-256-GCM)
// ---------------------------------------------------------------------------

const nodeCrypto = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');

const subtle = nodeCrypto.webcrypto.subtle;
const AUTH_V2_INFO = 'sellerlens-spapi-auth-v2';

function b64uEncode(bytes) {
  return Buffer.from(bytes).toString('base64url');
}
function b64uDecode(str) {
  return new Uint8Array(Buffer.from(str, 'base64url'));
}

async function generateAppKeyPair() {
  const pair = await subtle.generateKey({ name: 'ECDH', namedCurve: 'P-256' }, true, ['deriveBits']);
  const publicKey = new Uint8Array(await subtle.exportKey('raw', pair.publicKey));
  return { privateKey: pair.privateKey, publicKey };
}

// 実装の関数を使わず、ECDH -> HKDF -> AES-GCM をテスト側で組んで復号する。
async function decryptV2({ privateKey, appPublicKey, epk, iv, ct }) {
  const epkBytes = b64uDecode(epk);
  const serverPub = await subtle.importKey('raw', epkBytes, { name: 'ECDH', namedCurve: 'P-256' }, false, []);
  const shared = await subtle.deriveBits({ name: 'ECDH', public: serverPub }, privateKey, 256);
  const hkdfKey = await subtle.importKey('raw', shared, 'HKDF', false, ['deriveKey']);
  const info = Buffer.concat([Buffer.from(AUTH_V2_INFO, 'utf8'), Buffer.from(epkBytes), Buffer.from(appPublicKey)]);
  const aesKey = await subtle.deriveKey(
    { name: 'HKDF', hash: 'SHA-256', salt: new Uint8Array(32), info },
    hkdfKey,
    { name: 'AES-GCM', length: 256 },
    false,
    ['decrypt']
  );
  const plain = await subtle.decrypt(
    { name: 'AES-GCM', iv: b64uDecode(iv), additionalData: Buffer.from(AUTH_V2_INFO, 'utf8') },
    aesKey,
    b64uDecode(ct)
  );
  return Buffer.from(plain).toString('utf8');
}

test('_createState: extra無しは今までどおり3要素', async () => {
  await withEnv({ OAUTH_STATE_SECRET: TEST_SECRET }, async () => {
    const state = await oauth._createState();
    assert.equal(state.split('.').length, 3);
    const state2 = await oauth._createState(Date.now(), undefined);
    assert.equal(state2.split('.').length, 3);
  });
});

test('_readState: Android用stateはvalidでplatformと公開鍵を返す', async () => {
  await withEnv({ OAUTH_STATE_SECRET: TEST_SECRET }, async () => {
    const { publicKey } = await generateAppKeyPair();
    const state = await oauth._createState(undefined, { platform: 'android', publicKey: b64uEncode(publicKey) });
    assert.equal(state.split('.').length, 4);
    const result = await oauth._readState(state);
    assert.equal(result.valid, true);
    assert.equal(result.platform, 'android');
    assert.deepEqual(Array.from(result.publicKey), Array.from(publicKey));
    assert.equal(await oauth._verifyAndConsumeState(state), true);
  });
});

test('_readState: payloadを書き換えたstateは無効', async () => {
  await withEnv({ OAUTH_STATE_SECRET: TEST_SECRET }, async () => {
    const a = await generateAppKeyPair();
    const b = await generateAppKeyPair();
    const state = await oauth._createState(undefined, { platform: 'android', publicKey: b64uEncode(a.publicKey) });
    const other = await oauth._createState(undefined, { platform: 'android', publicKey: b64uEncode(b.publicKey) });
    const parts = state.split('.');
    // 別の公開鍵のpayloadへ差し替え(署名はそのまま)
    const tampered = [parts[0], parts[1], other.split('.')[2], parts[3]].join('.');
    assert.equal((await oauth._readState(tampered)).valid, false);
    // payloadを'ios'へ書き換えて3要素に落とそうとしても無効
    assert.equal((await oauth._readState([parts[0], parts[1], parts[3]].join('.'))).valid, false);
  });
});

test('_readState: 署名済みでも payload の p や pk が不正なら無効', async () => {
  await withEnv({ OAUTH_STATE_SECRET: TEST_SECRET }, async () => {
    const { publicKey } = await generateAppKeyPair();
    const sign = async (signed) => {
      const key = await nodeCrypto.webcrypto.subtle.importKey(
        'raw',
        new TextEncoder().encode(TEST_SECRET),
        { name: 'HMAC', hash: 'SHA-256' },
        false,
        ['sign']
      );
      const sig = await subtle.sign('HMAC', key, new TextEncoder().encode(signed));
      return Buffer.from(sig).toString('hex');
    };
    const build = async (obj) => {
      const payload = Buffer.from(JSON.stringify(obj)).toString('base64url');
      const head = `${Date.now()}.abcd.${payload}`;
      return `${head}.${await sign(head)}`;
    };
    assert.equal((await oauth._readState(await build({ p: 'android', pk: b64uEncode(publicKey) }))).valid, true);
    assert.equal((await oauth._readState(await build({ p: 'ios', pk: b64uEncode(publicKey) }))).valid, false);
    assert.equal((await oauth._readState(await build({ p: 'android', pk: b64uEncode(publicKey.slice(0, 64)) }))).valid, false);
    const noPrefix = new Uint8Array(publicKey);
    noPrefix[0] = 0x02;
    assert.equal((await oauth._readState(await build({ p: 'android', pk: b64uEncode(noPrefix) }))).valid, false);
    assert.equal((await oauth._readState(await build({ p: 'android' }))).valid, false);
  });
});

test('_readState: 既存の3要素stateはvalidでplatformはios', async () => {
  await withEnv({ OAUTH_STATE_SECRET: TEST_SECRET }, async () => {
    const state = await oauth._createState();
    const result = await oauth._readState(state);
    assert.equal(result.valid, true);
    assert.equal(result.platform, 'ios');
    assert.equal(result.publicKey, null);
  });
});

test('_readState: 期限切れ・別の秘密鍵・要素数違いは無効', async () => {
  const { publicKey } = await generateAppKeyPair();
  const extra = { platform: 'android', publicKey: b64uEncode(publicKey) };
  let state;
  await withEnv({ OAUTH_STATE_SECRET: TEST_SECRET }, async () => {
    const expired = await oauth._createState(Date.now() - oauth.STATE_TTL_MS - 1000, extra);
    assert.equal((await oauth._readState(expired)).valid, false);
    state = await oauth._createState(undefined, extra);
    assert.equal((await oauth._readState(`${state}.extra`)).valid, false);
    assert.equal((await oauth._readState('a.b')).valid, false);
    assert.equal((await oauth._readState('')).valid, false);
    assert.equal((await oauth._readState(undefined)).valid, false);
  });
  await withEnv({ OAUTH_STATE_SECRET: 'another-secret' }, async () => {
    assert.equal((await oauth._readState(state)).valid, false);
  });
  await withEnv({ OAUTH_STATE_SECRET: undefined }, async () => {
    assert.equal((await oauth._readState(state)).valid, false);
  });
});

test('_encryptForApp: アプリの秘密鍵で復号すると元のJSONに戻る', async () => {
  const { privateKey, publicKey } = await generateAppKeyPair();
  const payload = { refresh_token: 'Atzr|round-trip', selling_partner_id: 'A1ROUNDTRIP' };
  const { epk, iv, ct } = await oauth._encryptForApp(publicKey, payload);
  for (const v of [epk, iv, ct]) assert.match(v, /^[A-Za-z0-9_-]+$/);
  assert.equal(b64uDecode(epk).length, 65);
  assert.equal(b64uDecode(epk)[0], 0x04);
  assert.equal(b64uDecode(iv).length, 12);
  const plain = await decryptV2({ privateKey, appPublicKey: publicKey, epk, iv, ct });
  assert.equal(plain, JSON.stringify(payload));
  assert.doesNotMatch(ct, /round-trip/);
});

test('_encryptForApp: 別の鍵では復号できない', async () => {
  const a = await generateAppKeyPair();
  const b = await generateAppKeyPair();
  const { epk, iv, ct } = await oauth._encryptForApp(a.publicKey, { refresh_token: 'x', selling_partner_id: 'y' });
  await assert.rejects(decryptV2({ privateKey: b.privateKey, appPublicKey: b.publicKey, epk, iv, ct }));
});

test('_encryptForApp: 呼ぶたびにepkとivが変わる', async () => {
  const { publicKey } = await generateAppKeyPair();
  const p = { refresh_token: 'x', selling_partner_id: 'y' };
  const r1 = await oauth._encryptForApp(publicKey, p);
  const r2 = await oauth._encryptForApp(publicKey, p);
  assert.notEqual(r1.epk, r2.epk);
  assert.notEqual(r1.iv, r2.iv);
  assert.notEqual(r1.ct, r2.ct);
});

test('既知の入出力: fixtures/spapi-auth-v2-vector.json の暗号文を、記載の秘密鍵で復号すると記載の平文になる', async () => {
  const vector = JSON.parse(
    fs.readFileSync(path.join(__dirname, 'fixtures', 'spapi-auth-v2-vector.json'), 'utf8')
  );
  const privateKey = await subtle.importKey(
    'pkcs8',
    Buffer.from(vector.appPrivateKeyPkcs8, 'base64'),
    { name: 'ECDH', namedCurve: 'P-256' },
    false,
    ['deriveBits']
  );
  const plain = await decryptV2({
    privateKey,
    appPublicKey: b64uDecode(vector.appPublicKey),
    epk: vector.epk,
    iv: vector.iv,
    ct: vector.ct,
  });
  assert.equal(plain, JSON.stringify(vector.plaintext));
  assert.deepEqual(Object.keys(vector.plaintext), ['refresh_token', 'selling_partner_id']);
});

test('Review Focus 5: platform=androidでpk無し・長さ違い・先頭が0x04でない・曲線上に無い点は400で、リダイレクトしない', async () => {
  const { publicKey } = await generateAppKeyPair();
  const wrongPrefix = new Uint8Array(publicKey);
  wrongPrefix[0] = 0x02;
  const offCurve = new Uint8Array(publicKey);
  offCurve[64] ^= 0x01; // y座標を1ビット変えると曲線上から外れる
  const cases = {
    'pk無し': undefined,
    '空': '',
    '長さ違い(64バイト)': b64uEncode(publicKey.slice(0, 64)),
    '長さ違い(66バイト)': b64uEncode(new Uint8Array([...publicKey, 0])),
    '先頭が0x04でない': b64uEncode(wrongPrefix),
    '曲線上に無い点': b64uEncode(offCurve),
    'base64urlでない': '!!!not-base64!!!',
  };
  await withEnv({ SPAPI_APP_ID: 'amzn1.sp.solution.test', OAUTH_STATE_SECRET: TEST_SECRET }, async () => {
    for (const [label, pk] of Object.entries(cases)) {
      const res = createMockRes();
      await oauth.handleOAuthLogin(createMockReq({ query: { platform: 'android', pk } }), res);
      assert.equal(res.statusCode, 400, label);
      assert.equal(res.headers.Location, undefined, label);
      assert.equal(typeof res.body, 'string', label);
    }
  });
});

test('handleOAuthLogin: platform=androidで正しいpkなら4要素のstateでリダイレクトする', async () => {
  const { publicKey } = await generateAppKeyPair();
  await withEnv({ SPAPI_APP_ID: 'amzn1.sp.solution.test', OAUTH_STATE_SECRET: TEST_SECRET }, async () => {
    const res = createMockRes();
    await oauth.handleOAuthLogin(
      createMockReq({ query: { platform: 'android', pk: b64uEncode(publicKey) } }),
      res
    );
    assert.equal(res.statusCode, 302);
    const url = new URL(res.headers.Location);
    assert.equal(url.pathname, '/apps/authorize/consent');
    assert.equal(url.searchParams.get('application_id'), 'amzn1.sp.solution.test');
    const state = url.searchParams.get('state');
    assert.equal(state.split('.').length, 4);
    const r = await oauth._readState(state);
    assert.equal(r.valid, true);
    assert.equal(r.platform, 'android');
  });
});

test('handleOAuthLogin: platform無しは3要素のstate(今までどおり)', async () => {
  await withEnv({ SPAPI_APP_ID: 'amzn1.sp.solution.test', OAUTH_STATE_SECRET: TEST_SECRET }, async () => {
    const res = createMockRes();
    await oauth.handleOAuthLogin(createMockReq({ query: {} }), res);
    assert.equal(res.statusCode, 302);
    const state = new URL(res.headers.Location).searchParams.get('state');
    assert.equal(state.split('.').length, 3);
    // platform=ios など android 以外も今までどおり
    const res2 = createMockRes();
    await oauth.handleOAuthLogin(createMockReq({ query: { platform: 'ios' } }), res2);
    assert.equal(new URL(res2.headers.Location).searchParams.get('state').split('.').length, 3);
  });
});

test('Review Focus 5: Androidのstateで戻るとv=2のリンクを返し、応答本文にrefresh tokenと出品者IDの平文が無い', async (t) => {
  const originalFetch = global.fetch;
  global.fetch = async () => ({
    ok: true,
    status: 200,
    json: async () => ({ access_token: 'secret-access-token', refresh_token: 'Atzr|SECRET-REFRESH-TOKEN' }),
  });
  const logged = [];
  const origLog = console.log;
  const origErr = console.error;
  console.log = (...a) => logged.push(a.join(' '));
  console.error = (...a) => logged.push(a.join(' '));
  t.after(() => {
    global.fetch = originalFetch;
    console.log = origLog;
    console.error = origErr;
  });

  const { privateKey, publicKey } = await generateAppKeyPair();
  await withEnv(
    {
      LWA_CLIENT_ID: 'cid',
      LWA_CLIENT_SECRET: 'csecret',
      LWA_REDIRECT_URI: 'https://api.sellira.jp/oauth/callback',
      OAUTH_STATE_SECRET: TEST_SECRET,
    },
    async () => {
      const state = await oauth._createState(undefined, { platform: 'android', publicKey: b64uEncode(publicKey) });
      const res = createMockRes();
      await oauth.handleOAuthCallback(
        createMockReq({ query: { state, spapi_oauth_code: 'code', selling_partner_id: 'A1SECRETSELLER' } }),
        res
      );
      assert.equal(res.statusCode, 200);
      const m = res.body.match(/barcodesedori:\/\/spapi-auth\?v=2&amp;epk=([\w-]+)&amp;iv=([\w-]+)&amp;ct=([\w-]+)/);
      assert.ok(m, 'v=2 link present');
      assert.doesNotMatch(res.body, /refresh_token=/);
      for (const secret of ['SECRET-REFRESH-TOKEN', 'Atzr', 'A1SECRETSELLER', 'secret-access-token', 'csecret']) {
        assert.ok(!res.body.includes(secret), `body must not contain ${secret}`);
        assert.ok(!logged.join('\n').includes(secret), `logs must not contain ${secret}`);
      }
      const plain = await decryptV2({ privateKey, appPublicKey: publicKey, epk: m[1], iv: m[2], ct: m[3] });
      assert.deepEqual(JSON.parse(plain), {
        refresh_token: 'Atzr|SECRET-REFRESH-TOKEN',
        selling_partner_id: 'A1SECRETSELLER',
      });
    }
  );
});

test('handleOAuthCallback: Androidで暗号化に失敗したら平文リンクへ落とさずエラーHTMLを返す', async (t) => {
  const originalFetch = global.fetch;
  global.fetch = async () => ({
    ok: true,
    status: 200,
    json: async () => ({ access_token: 'a', refresh_token: 'Atzr|PLAIN-MUST-NOT-LEAK' }),
  });
  t.after(() => {
    global.fetch = originalFetch;
  });
  const { publicKey } = await generateAppKeyPair();
  await withEnv(
    {
      LWA_CLIENT_ID: 'cid',
      LWA_CLIENT_SECRET: 'csecret',
      LWA_REDIRECT_URI: 'https://api.sellira.jp/oauth/callback',
      OAUTH_STATE_SECRET: TEST_SECRET,
    },
    async () => {
      const state = await oauth._createState(undefined, { platform: 'android', publicKey: b64uEncode(publicKey) });
      const origEncrypt = oauth._internals.encryptForApp;
      oauth._internals.encryptForApp = async () => {
        throw new Error('boom');
      };
      const origErr = console.error;
      console.error = () => {};
      try {
        const res = createMockRes();
        await oauth.handleOAuthCallback(
          createMockReq({ query: { state, spapi_oauth_code: 'code', selling_partner_id: 'A1X' } }),
          res
        );
        assert.equal(res.statusCode, 500);
        assert.doesNotMatch(res.body, /barcodesedori:/);
        assert.ok(!res.body.includes('PLAIN-MUST-NOT-LEAK'));
      } finally {
        oauth._internals.encryptForApp = origEncrypt;
        console.error = origErr;
      }
    }
  );
});

test('handleOAuthCallback: iOSのstateでは今までどおりrefresh_token=を含むリンクを返す', async (t) => {
  const originalFetch = global.fetch;
  global.fetch = async () => ({
    ok: true,
    status: 200,
    json: async () => ({ access_token: 'a', refresh_token: 'ios-refresh-token' }),
  });
  t.after(() => {
    global.fetch = originalFetch;
  });
  await withEnv(
    {
      LWA_CLIENT_ID: 'cid',
      LWA_CLIENT_SECRET: 'csecret',
      LWA_REDIRECT_URI: 'https://api.sellira.jp/oauth/callback',
      OAUTH_STATE_SECRET: TEST_SECRET,
    },
    async () => {
      const state = await oauth._createState();
      const res = createMockRes();
      await oauth.handleOAuthCallback(
        createMockReq({ query: { state, spapi_oauth_code: 'code', selling_partner_id: 'SP9' } }),
        res
      );
      assert.equal(res.statusCode, 200);
      assert.match(res.body, /barcodesedori:\/\/spapi-auth\?refresh_token=ios-refresh-token&amp;selling_partner_id=SP9/);
      assert.doesNotMatch(res.body, /v=2/);
    }
  );
});
