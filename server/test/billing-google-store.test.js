'use strict';
const { test } = require('node:test');
const assert = require('node:assert/strict');
const { BillingStore } = require('../src/billing/durable');
const now = 1800000000000, MIN = 60000, DAY = 86400000;
function storage() {
  const data = new Map(), alarms = [];
  return { alarms, get: async k => structuredClone(data.get(k)), put: async (k, v) => { data.set(k, structuredClone(v)); }, setAlarm: async t => { alarms.push(t); } };
}
const snap = (at, extra = {}) => ({ environment: 'Production', originalTransactionId: 'h', productId: 'p', expiresDate: now + 30 * DAY, validUntil: now + 30 * DAY, revocationDate: 0, signedDate: at, observedAt: at, provider: 'google', ...extra });
const unreachable = async () => { throw new Error('apple must not be called'); };

test('Google: 検証で purchaseToken を保存し、更新はトークン無しで同じ購読を再照会する', async () => {
  let clock = now; const calls = [];
  const store = new BillingStore(storage(), {}, unreachable, () => clock, async (input) => { calls.push(input); return snap(clock); });
  const first = await store.run({ provider: 'google', purchaseToken: 'tok', force: true });
  assert.equal(first.state.provider, 'google'); assert.equal(first.provisional, false);
  clock += 16 * MIN;
  await store.run({ provider: 'google', force: false });
  assert.deepEqual(calls, [{ purchaseToken: 'tok' }, { purchaseToken: 'tok' }]);
});
test('Google: 一度も検証していないDOへの更新は purchase_not_found', async () => {
  const store = new BillingStore(storage(), {}, unreachable, () => now, async () => { throw new Error('should not be called'); });
  await assert.rejects(store.run({ provider: 'google', force: false }), /purchase_not_found/);
});
test('Google: 障害中は24時間以内の検証済み状態を暫定で返し、未検証の購入には何も返さない', async () => {
  let clock = now, down = false;
  const store = new BillingStore(storage(), {}, unreachable, () => clock, async () => { if (down) throw new Error('google_unavailable'); return snap(now); });
  await store.run({ provider: 'google', purchaseToken: 'tok', force: true });
  down = true; clock += 10 * MIN;
  const r = await store.run({ provider: 'google', force: true });
  assert.equal(r.provisional, true);
  assert.ok(r.state.validUntil <= now + DAY);
  clock = now + 2 * DAY;
  await assert.rejects(store.run({ provider: 'google', force: true }), /google_unavailable/);
  const fresh = new BillingStore(storage(), {}, unreachable, () => now, async () => { throw new Error('google_unavailable'); });
  await assert.rejects(fresh.run({ provider: 'google', purchaseToken: 'x', force: true }), /google_unavailable/);
});
test('Google: 初回の照会が失敗したら何も保存せず、アラームも付けない', async () => {
  for (const code of ['invalid_purchase', 'google_unavailable', 'purchase_not_found']) {
    const db = storage();
    const store = new BillingStore(db, {}, unreachable, () => now, async () => { throw new Error(code); });
    await assert.rejects(store.run({ provider: 'google', purchaseToken: 'bad', force: true }), new RegExp(code));
    assert.equal(await db.get('subscription'), undefined);
    assert.deepEqual(db.alarms, []);
  }
});
test('Apple: provider 無しの入力は fetchLatest だけを呼び、fetchGoogle を呼ばない', async () => {
  let apple = 0;
  const store = new BillingStore(storage(), {}, async (env, id) => { apple++; assert.equal(id, '1'); return snap(now, { provider: undefined }); }, () => now, async () => { throw new Error('google must not be called'); });
  await store.run({ environment: 'Production', originalTransactionId: '1', force: true });
  assert.equal(apple, 1);
});
test('Google: 検証成功後のアラームは max(expiresDate, validUntil) + 90日', async () => {
  const db = storage();
  const store = new BillingStore(db, {}, unreachable, () => now, async () => snap(now));
  await store.run({ provider: 'google', purchaseToken: 'tok', force: true });
  assert.equal((await db.get('subscription')).purchaseToken, 'tok');
  assert.deepEqual(db.alarms, [now + 30 * DAY + 90 * DAY]);
});
