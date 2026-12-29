'use strict';

const test = require('node:test');
const assert = require('node:assert');

const keepaCoalesce = require('../src/keepaCoalesce');

test.beforeEach(() => keepaCoalesce._resetForTest());

test('coalesce: 同じkeyへの同時呼び出しはfnを1回しか実行しない', async () => {
  let callCount = 0;
  const fn = async () => {
    callCount += 1;
    await new Promise((r) => setTimeout(r, 20));
    return 'result';
  };

  const [a, b, c] = await Promise.all([
    keepaCoalesce.coalesce('key-1', fn),
    keepaCoalesce.coalesce('key-1', fn),
    keepaCoalesce.coalesce('key-1', fn),
  ]);

  assert.equal(callCount, 1, 'fnは1回だけ呼ばれるべき');
  assert.equal(a, 'result');
  assert.equal(b, 'result');
  assert.equal(c, 'result');
});

test('coalesce: 異なるkeyは束ねられず、それぞれfnが呼ばれる', async () => {
  let callCount = 0;
  const fn = async () => {
    callCount += 1;
    return callCount;
  };

  const [a, b] = await Promise.all([
    keepaCoalesce.coalesce('key-a', fn),
    keepaCoalesce.coalesce('key-b', fn),
  ]);

  assert.equal(callCount, 2);
  assert.notEqual(a, b);
});

test('coalesce: fnが失敗したら、束ねられた全員に同じエラーが伝播する', async () => {
  let callCount = 0;
  const fn = async () => {
    callCount += 1;
    await new Promise((r) => setTimeout(r, 10));
    throw new Error('boom');
  };

  const results = await Promise.allSettled([
    keepaCoalesce.coalesce('key-err', fn),
    keepaCoalesce.coalesce('key-err', fn),
  ]);

  assert.equal(results[0].status, 'rejected');
  assert.equal(results[1].status, 'rejected');
  assert.equal(results[0].reason.message, 'boom');
  assert.equal(results[1].reason.message, 'boom');
  assert.equal(callCount, 1, 'fnは1回だけ呼ばれ、エラーが2者へ束ねて伝播するべき');
});

test('coalesce: fnが同期的にthrowしてもcoalesce()はPromiseを返し、keyは居座らない', async () => {
  const fn = () => {
    throw new Error('sync boom');
  };

  // coalesce()の呼び出し自体が同期的にthrowしないこと(修正前は
  // `const promise = fn();` が無防備だったため、この呼び出し自体が
  // 例外を投げ、`.catch()`をチェーンする間もなく呼び出し元を壊していた)。
  let thrown = null;
  let result;
  try {
    result = keepaCoalesce.coalesce('key-sync-throw', fn);
  } catch (err) {
    thrown = err;
  }
  assert.equal(thrown, null, 'coalesce()自体は同期的にthrowしてはいけない');
  assert.ok(result instanceof Promise, 'coalesce()は常にPromiseを返すべき');
  await assert.rejects(result, /sync boom/);

  // 失敗した呼び出しがin-flightに居座って以降の呼び出しを塞がないこと。
  assert.equal(keepaCoalesce._inFlightCountForTest(), 0);

  let secondCalled = false;
  const ok = async () => {
    secondCalled = true;
    return 'ok';
  };
  const secondResult = await keepaCoalesce.coalesce('key-sync-throw', ok);
  assert.equal(secondCalled, true, '直前の同期throwの後も同じkeyで新規にfnが呼ばれるべき');
  assert.equal(secondResult, 'ok');
});

test('coalesce: 完了後は同じkeyでも新規にfnが呼ばれる(in-flight解除)', async () => {
  let callCount = 0;
  const fn = async () => {
    callCount += 1;
    return callCount;
  };

  const first = await keepaCoalesce.coalesce('key-seq', fn);
  const second = await keepaCoalesce.coalesce('key-seq', fn);

  assert.equal(first, 1);
  assert.equal(second, 2);
  assert.equal(callCount, 2);
});

test('coalesce: 実行中は_inFlightCountForTestが増え、完了後は0に戻る', async () => {
  let resolveFn;
  const fn = () => new Promise((r) => { resolveFn = r; });

  const promise = keepaCoalesce.coalesce('key-inflight', fn);
  assert.equal(keepaCoalesce._inFlightCountForTest(), 1);

  resolveFn('done');
  await promise;
  assert.equal(keepaCoalesce._inFlightCountForTest(), 0);
});

// ---------------------------------------------------------------------------
// 残骸entry(作ったリクエストが通信切断で打ち切られ、完了しなくなったもの)の取り直し
// ---------------------------------------------------------------------------

/** 呼ばれた回数を数えつつ、少し待ってからvalueを返すfn。 */
function countingFn(value = 'fresh') {
  const fn = async () => {
    fn.calls += 1;
    await null;
    return value;
  };
  fn.calls = 0;
  return fn;
}

/** 終了済みリクエストのpromiseを待ったときと同じく、settledが立たないままrejectする残骸。 */
function deadEntry() {
  const promise = Promise.reject(new Error('can never settle'));
  promise.catch(() => {});
  return { promise, startedAt: Date.now(), settled: false };
}

test('coalesce: settledでないままrejectされたentryは残骸とみなして取り直す', async () => {
  keepaCoalesce._setEntryForTest('key-dead', deadEntry());
  const fn = countingFn();

  assert.equal(await keepaCoalesce.coalesce('key-dead', fn), 'fresh');
  assert.equal(fn.calls, 1);
  assert.equal(keepaCoalesce._inFlightCountForTest(), 0);
});

test('coalesce: 残骸に複数のjoinerがいても取り直しは1回にまとまる', async () => {
  keepaCoalesce._setEntryForTest('key-dead', deadEntry());
  const fn = countingFn();

  const results = await Promise.all([1, 2, 3].map(() => keepaCoalesce.coalesce('key-dead', fn)));

  assert.deepEqual(results, ['fresh', 'fresh', 'fresh']);
  assert.equal(fn.calls, 1);
});

test('coalesce: 終わらないentryは10秒を過ぎたら残り時間で見切って取り直す', async (t) => {
  t.mock.timers.enable({ apis: ['setTimeout', 'Date'] });
  const never = () => new Promise(() => {});
  keepaCoalesce.coalesce('key-hang', never);

  t.mock.timers.tick(4_000);
  const fn = countingFn();
  let results;
  const joiners = Promise.all([
    keepaCoalesce.coalesce('key-hang', fn),
    keepaCoalesce.coalesce('key-hang', fn),
  ]).then((r) => { results = r; });

  t.mock.timers.tick(5_999);
  await new Promise((r) => setImmediate(r));
  assert.equal(fn.calls, 0, '10秒までは取り直さない');

  t.mock.timers.tick(1);
  await new Promise((r) => setImmediate(r));
  assert.equal(fn.calls, 1, '取り直しは1回だけ');
  await joiners;
  assert.deepEqual(results, ['fresh', 'fresh']);
});

test('coalesce: 既に10秒を過ぎたentryは待たずに取り直す', async () => {
  keepaCoalesce._setEntryForTest('key-old', {
    promise: new Promise(() => {}),
    startedAt: Date.now() - 10_000,
    settled: false,
  });
  const fn = countingFn();

  const result = keepaCoalesce.coalesce('key-old', fn);
  assert.equal(fn.calls, 1, 'タイマーを待たず同期的に取り直す');
  assert.equal(await result, 'fresh');
});

test('coalesce: 時間内に終われば共有し、joinerのタイマーは残さない', async (t) => {
  const clear = t.mock.method(global, 'clearTimeout');
  let resolveFn;
  const fn = countingFn();
  const owner = keepaCoalesce.coalesce('key-ok', () => new Promise((r) => { resolveFn = r; }));
  const joiner = keepaCoalesce.coalesce('key-ok', fn);

  resolveFn('shared');

  assert.deepEqual(await Promise.all([owner, joiner]), ['shared', 'shared']);
  assert.equal(fn.calls, 0);
  assert.equal(clear.mock.callCount(), 1);
});

test('coalesce: 本当の失敗は取り直さず、全員に同じエラーが伝わる', async () => {
  const error = new Error('real failure');
  let rejectFn;
  const owner = keepaCoalesce.coalesce('key-fail', () => new Promise((_, r) => { rejectFn = r; }));
  const fn = countingFn();
  const joiners = [keepaCoalesce.coalesce('key-fail', fn), keepaCoalesce.coalesce('key-fail', fn)];

  rejectFn(error);
  const results = await Promise.allSettled([owner, ...joiners]);

  assert.deepEqual(results.map((r) => r.reason), [error, error, error]);
  assert.equal(fn.calls, 0);
  assert.equal(keepaCoalesce._inFlightCountForTest(), 0);
});

test('coalesce: 古いownerが後から完了しても新しいentryを消さない', async (t) => {
  t.mock.timers.enable({ apis: ['setTimeout', 'Date'] });
  let resolveOld;
  const oldOwner = keepaCoalesce.coalesce('key-late', () => new Promise((r) => { resolveOld = r; }));
  t.mock.timers.tick(10_000);
  let resolveNew;
  const newOwner = keepaCoalesce.coalesce('key-late', () => new Promise((r) => { resolveNew = r; }));

  resolveOld('old');
  assert.equal(await oldOwner, 'old');
  assert.equal(keepaCoalesce._inFlightCountForTest(), 1, '新しいentryは残る');

  resolveNew('new');
  assert.equal(await newOwner, 'new');
  assert.equal(keepaCoalesce._inFlightCountForTest(), 0);
});
