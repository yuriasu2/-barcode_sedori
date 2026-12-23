'use strict';
// 審査用コード(POST /api/billing/code/redeem)。コードはテスト専用の値だけを使う。
const { test } = require('node:test');
const assert = require('node:assert/strict');
const { createHash } = require('node:crypto');
const { verify } = require('../src/billing/tokens');
const service = require('../src/billing/service');
const { currentId, matches } = require('../src/billing/reviewCode');
const { harness, GOOGLE_ENV } = require('./billing-harness');

const CODE = 'TEST-CODE-2345-6789';
const OTHER = 'OTHER-CODE-2345-6789';
const env = { ...GOOGLE_ENV, REVIEW_ACCESS_CODE: CODE };
const redeem = (h, session, code, ip) => h.router.fetchHandler()(new Request('https://test/api/billing/code/redeem', {
  method: 'POST', headers: { ...(session ? { 'x-billing-session': session } : {}), ...(ip ? { 'cf-connecting-ip': ip } : {}) }, body: JSON.stringify({ code }) }));
const limitName = key => `limit:${createHash('sha256').update(key).digest('hex')}`;
const globalKey = code => `review-code-global:day:${createHash('sha256').update(code.replaceAll('-', '')).digest('hex')}`;
const GLOBAL = limitName(globalKey(CODE));
const usedGlobal = h => h.limitCalls.filter(c => c.name === GLOBAL).length;
const expectError = async (response, status, error, label = error) => {
  assert.equal(response.status, status, label);
  assert.equal((await response.json()).error, error, label);
};

test('審査用コード: 正しいコードで Pro の資格が出て、isPro が true になる', async () => {
  await harness({ env, google: async () => { throw new Error('google must not be called'); } }, async h => {
    const s = await h.session('android');
    const response = await redeem(h, s.session, CODE);
    assert.equal(response.status, 200);
    const v = await response.json();
    assert.deepEqual(Object.keys(v).sort(), ['accessToken', 'expiresAt', 'pending', 'pro', 'provisional', 'refreshToken']);
    assert.equal(v.pro, true); assert.equal(v.pending, false); assert.equal(v.provisional, false);
    assert.ok(v.expiresAt > Date.now() && v.expiresAt <= Date.now() + 15 * 60000);
    const access = verify(v.accessToken, 'access');
    assert.equal(access.sid, s.appAccountToken); assert.equal(access.provider, 'review');
    assert.equal(access.environment, 'Production'); assert.equal(access.originalTransactionId, currentId());
    assert.equal(access.originalTransactionId, createHash('sha256').update('TESTCODE23456789').digest('hex'));
    assert.equal(verify(v.refreshToken, 'refresh').provider, 'review');
    const headers = { authorization: `Bearer ${v.accessToken}`, 'x-billing-session': s.session };
    assert.equal(await service.authorize({ url: 'https://test/api/search', headers }, { status() { return this; }, json() {} }), true);
    assert.equal(service.isPro(headers), true);
    assert.equal(h.doCalls, 0); assert.equal(h.googleCalls.length, 0); assert.equal(h.appleCalls, 0);
    assert.equal(h.limitCalls.find(c => c.name === GLOBAL).daily, true);
  });
});

test('審査用コード: 書き方の揺れを許す', async () => {
  await harness({ env }, async h => {
    const s = await h.session('android');
    for (const code of ['test-code-2345-6789', 'TESTCODE23456789', ' TEST CODE 2345 6789\n', 'TEST–CODE—2345-6789', 'ＴＥＳＴ－ＣＯＤＥ－２３４５－６７８９', CODE, CODE.padEnd(64, ' ')]) {
      assert.equal((await redeem(h, s.session, code)).status, 200, JSON.stringify(code));
    }
  });
});

test('審査用コード: 違うコード・不正な入力は 400 invalid_code で、全体の上限を消費しない', async () => {
  await harness({ env }, async h => {
    const s = await h.session('android');
    // 1つのセッションの上限(10回/分)に収まる数にする。
    for (const code of ['TEST-CODE-2345-6780', '', '   ', '-', 'A'.repeat(65), CODE.padEnd(65, ' '), 12345, null, undefined, [CODE]]) {
      await expectError(await redeem(h, s.session, code), 400, 'invalid_code', JSON.stringify(code));
    }
    assert.equal(usedGlobal(h), 0);
    assert.equal(h.doCalls, 0);
  });
});

test('審査用コード: 未設定・空・短い設定では、どの入力も 400 invalid_code', async () => {
  for (const setting of [undefined, '', '----', 'SHORT-CODE-1234', 'ABCD-EFGH-2345-678']) {
    await harness({ env: { ...GOOGLE_ENV, ...(setting === undefined ? {} : { REVIEW_ACCESS_CODE: setting }) } }, async h => {
      assert.equal(currentId(), null, JSON.stringify(setting));
      const s = await h.session('android');
      for (const code of ['', '-', setting ?? CODE]) {
        await expectError(await redeem(h, s.session, code), 400, 'invalid_code', JSON.stringify([setting, code]));
      }
      assert.equal(usedGlobal(h), 0);
    });
  }
  // 整えたあとで16文字ちょうどなら有効。
  assert.equal(typeof matches('abcdefgh23456789', { REVIEW_ACCESS_CODE: 'ABCD-EFGH-2345-6789' }), 'string');
});

test('審査用コード: セッションが無い・壊れていると 401', async () => {
  await harness({ env }, async h => {
    for (const session of [undefined, 'broken']) {
      for (const code of [CODE, 'WRONG']) await expectError(await redeem(h, session, code), 401, 'billing_unauthorized');
    }
    assert.equal(usedGlobal(h), 0);
  });
});

test('審査用コード: セッションごと・IP ごと・全体の上限で 429', async () => {
  for (const [key, code] of [['session', 'WRONG'], ['ip:203.0.113.5', CODE], [globalKey(CODE), CODE]]) {
    await harness({ env }, async h => {
      const s = await h.session('android');
      h.refuse.add(limitName(key === 'session' ? `session:${s.appAccountToken}` : key));
      await expectError(await redeem(h, s.session, code, '203.0.113.5'), 429, 'billing_rate_limited', key);
    });
  }
});

// セッションと IP の上限に当たらないように、毎回変えて入力する。
const redeemAsNewDevice = async (h, i, code) => {
  const s = await (await h.router.fetchHandler()(new Request('https://test/api/billing/session', {
    method: 'POST', headers: { 'cf-connecting-ip': `198.51.100.${i}` }, body: JSON.stringify({ platform: 'android' }) }))).json();
  return redeem(h, s.session, code, `198.51.100.${i}`);
};

test('審査用コード: 正しいコードは全体で1日50回まで', async () => {
  await harness({ env }, async h => {
    const attempt = i => redeemAsNewDevice(h, i, CODE);
    for (let i = 0; i < 50; i++) assert.equal((await attempt(i)).status, 200, `${i + 1}回目`);
    await expectError(await attempt(50), 429, 'billing_rate_limited');
  });
});

test('審査用コード: 全体の上限に達しても、コードを交換すれば当日も使える', async () => {
  await harness({ env }, async h => {
    for (let i = 0; i < 50; i++) assert.equal((await redeemAsNewDevice(h, i, CODE)).status, 200, `${i + 1}回目`);
    await expectError(await redeemAsNewDevice(h, 50, CODE), 429, 'billing_rate_limited');
    process.env.REVIEW_ACCESS_CODE = OTHER;
    assert.equal((await redeemAsNewDevice(h, 51, OTHER)).status, 200);
  });
});

test('審査用コード: 更新で Pro が続き、コードの交換後と削除後は 400 purchase_not_found', async () => {
  await harness({ env }, async h => {
    const s = await h.session('android');
    const v = await (await redeem(h, s.session, CODE)).json();
    const refresh = () => h.post('/api/billing/refresh', { refreshToken: v.refreshToken }, s.session);
    h.refuse.add(GLOBAL); // 更新は全体の上限に数えない。
    const r = await (await refresh()).json();
    assert.equal(r.pro, true);
    assert.equal(verify(r.accessToken, 'access').provider, 'review');
    assert.equal(verify(r.accessToken, 'access').originalTransactionId, currentId());
    process.env.REVIEW_ACCESS_CODE = OTHER;
    await expectError(await refresh(), 400, 'purchase_not_found');
    delete process.env.REVIEW_ACCESS_CODE;
    await expectError(await refresh(), 400, 'purchase_not_found');
    assert.equal(h.doCalls, 0); assert.equal(h.googleCalls.length, 0); assert.equal(h.appleCalls, 0);
  });
});

test('審査用コード: 別のセッションの refresh token は 401', async () => {
  await harness({ env }, async h => {
    const a = await h.session('android'), b = await h.session('android');
    const v = await (await redeem(h, a.session, CODE)).json();
    assert.equal(v.pro, true);
    assert.equal((await h.post('/api/billing/refresh', { refreshToken: v.refreshToken }, a.session)).status, 200);
    await expectError(await h.post('/api/billing/refresh', { refreshToken: v.refreshToken }, b.session), 401, 'billing_unauthorized');
  });
});

test('審査用コード: 失敗の応答とログに入力したコードが出ない', async () => {
  const logs = [], originals = {};
  for (const name of ['log', 'warn', 'error', 'info']) { originals[name] = console[name]; console[name] = (...args) => logs.push(args.join(' ')); }
  try {
    await harness({ env }, async h => {
      const s = await h.session('android');
      const wrong = await redeem(h, s.session, 'WRONG-CODE-9876-5432');
      assert.equal(wrong.status, 400);
      const bodies = [await wrong.text()];
      h.refuse.add(GLOBAL);
      const limited = await redeem(h, s.session, CODE);
      assert.equal(limited.status, 429);
      bodies.push(await limited.text());
      const seen = [...bodies, ...logs].join('\n');
      assert.doesNotMatch(seen, /WRONG|9876|TEST-?CODE|2345/);
      assert.match(logs.join('\n'), /"failure":"invalid_code"/);
    });
  } finally { Object.assign(console, originals); }
});
