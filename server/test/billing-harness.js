'use strict';
// 課金ルートのテストで共有する道具(テストではない)。
const { BillingStore } = require('../src/billing/durable');
const { proHeaders } = require('./billing-fixture');
const service = require('../src/billing/service');
const { MiniRouter } = require('../src/miniRouter');
function storage() {
  const data = new Map(), alarms = [];
  return { alarms, get: async k => structuredClone(data.get(k)), put: async (k, v) => { data.set(k, structuredClone(v)); }, setAlarm: async t => { alarms.push(t); } };
}
const ENV_KEYS = ['APPLE_IAP_PRIVATE_KEY', 'APPLE_IAP_KEY_ID', 'APPLE_IAP_ISSUER_ID', 'GOOGLE_PLAY_SERVICE_ACCOUNT_EMAIL', 'GOOGLE_PLAY_SERVICE_ACCOUNT_KEY', 'REVIEW_ACCESS_CODE'];
// Runs fn with the billing DO replaced by in-memory BillingStores; fakes count Apple/Google lookups.
async function harness(opts, fn) {
  proHeaders();
  const saved = ENV_KEYS.map(k => process.env[k]);
  ENV_KEYS.forEach(k => delete process.env[k]);
  for (const [k, v] of Object.entries(opts.env || {})) process.env[k] = v;
  const original = globalThis.__billingDO;
  const stores = new Map(), names = [], bodies = [], stored = new Map();
  const h = { limitCalls: [], refuse: new Set(), stored, googleCalls: [], appleCalls: 0, names, bodies, google: opts.google, doCalls: 0 };
  const fetchGoogle = async input => { h.googleCalls.push(input); return h.google(input); };
  const fetchApple = async () => { h.appleCalls++; throw new Error('apple must not be called'); };
  globalThis.__billingDO = {
    idFromName: name => name,
    get: name => ({ fetch: async (_, options) => {
      const body = JSON.parse(options.body);
      if (body.op === 'limit') {
        h.limitCalls.push({ name, daily: body.daily === true });
        if (h.refuse.has(name)) return Response.json({ allowed: false });
      }
      if (body.op !== 'limit') { h.doCalls++; names.push(name); bodies.push(body); }
      if (!stores.has(name)) { const db = storage(); if (body.op !== 'limit') stored.set(name, db); stores.set(name, new BillingStore(db, {}, opts.apple || fetchApple, Date.now, fetchGoogle)); }
      try { return Response.json(await stores.get(name).run(body)); }
      catch (e) { return Response.json({ error: e.message }, { status: 503 }); }
    } }),
  };
  try {
    const router = new MiniRouter(service.authorize); service.register(router); h.router = router;
    h.post = (path, body, session) => router.fetchHandler()(new Request('https://test' + path, {
      method: 'POST', headers: session ? { 'x-billing-session': session } : {}, body: JSON.stringify(body) }));
    h.session = async (platform) => (await h.post('/api/billing/session', platform ? { platform } : {})).json();
    await fn(h);
  } finally {
    globalThis.__billingDO = original;
    ENV_KEYS.forEach((k, i) => { if (saved[i] === undefined) delete process.env[k]; else process.env[k] = saved[i]; });
  }
}
const GOOGLE_ENV = { GOOGLE_PLAY_SERVICE_ACCOUNT_EMAIL: 'x@example.test', GOOGLE_PLAY_SERVICE_ACCOUNT_KEY: 'unit-test-placeholder' };
module.exports = { storage, harness, GOOGLE_ENV, ENV_KEYS };
