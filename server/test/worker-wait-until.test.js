'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');

const routes = require('../src/routes');

/** ハンドラを差し替えてworker.jsのfetchを1回呼び、waitUntilに渡ったpromiseを集める。 */
async function callWorker(t, handle, path, method = 'GET') {
  const { default: worker } = await import('../src/worker.js');
  t.mock.method(routes, 'fetchHandler', () => handle);
  const waited = [];
  const ctx = { waitUntil: (p) => waited.push(p) };
  const response = worker.fetch(new Request(`http://localhost${path}`, { method }), {}, ctx);
  return { response, waited };
}

for (const path of ['/api/search?code=1', '/api/graph-data?asin=A']) {
  test(`worker: GET ${path} はハンドラの完了までwaitUntilで延長する`, async (t) => {
    let finish;
    const { response, waited } = await callWorker(t, () => new Promise((r) => { finish = r; }), path);
    await new Promise((r) => setImmediate(r));

    assert.equal(waited.length, 1);
    let done = false;
    waited[0].then(() => { done = true; });
    await new Promise((r) => setImmediate(r));
    assert.equal(done, false, '取得が終わるまで完了しない');

    const expected = new Response('ok');
    finish(expected);
    assert.equal(await response, expected);
    await waited[0];
  });
}

test('worker: ハンドラの失敗は呼び出し元へ伝わり、waitUntil側はrejectしない', async (t) => {
  const error = new Error('boom');
  const { response, waited } = await callWorker(t, async () => { throw error; }, '/api/search');

  await assert.rejects(response, (err) => err === error);
  assert.equal(waited.length, 1);
  await assert.doesNotReject(waited[0]);
});

for (const [method, path] of [
  ['GET', '/api/graph?asin=A'],
  ['GET', '/api/quota'],
  ['POST', '/api/search'],
  ['POST', '/api/graph-data'],
  ['GET', '/health'],
]) {
  test(`worker: ${method} ${path} はwaitUntilへ渡さない`, async (t) => {
    const { response, waited } = await callWorker(t, async () => new Response('ok'), path, method);

    await response;
    assert.equal(waited.length, 0);
  });
}
