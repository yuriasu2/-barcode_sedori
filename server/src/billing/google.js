'use strict';
const crypto = require('node:crypto');
const { PRODUCT } = require('./state');
const { report } = require('./diagnostics');
const googleAuth = require('./googleAuth');
const PACKAGE = 'jp.sellira.sellerlens';
const API = `https://androidpublisher.googleapis.com/androidpublisher/v3/applications/${PACKAGE}/purchases`;
const VALID_STATES = ['SUBSCRIPTION_STATE_ACTIVE', 'SUBSCRIPTION_STATE_IN_GRACE_PERIOD', 'SUBSCRIPTION_STATE_CANCELED'];
function tokenHash(purchaseToken) {
  return crypto.createHash('sha256').update(String(purchaseToken)).digest('hex');
}
function evaluateGoogle(purchase, hash, now = Date.now()) {
  if (!purchase || typeof purchase !== 'object' || Array.isArray(purchase)) throw new Error('invalid_purchase');
  const item = Array.isArray(purchase.lineItems) ? purchase.lineItems.find((i) => i && i.productId === PRODUCT) : null;
  if (!item) throw new Error('invalid_purchase');
  const expiresDate = typeof item.expiryTime === 'string' ? Date.parse(item.expiryTime) : NaN;
  if (!Number.isFinite(expiresDate)) throw new Error('invalid_purchase');
  const validUntil = VALID_STATES.includes(purchase.subscriptionState) && expiresDate > now ? expiresDate : 0;
  return {
    provider: 'google',
    environment: purchase.testPurchase ? 'Sandbox' : 'Production',
    originalTransactionId: hash,
    transactionId: purchase.latestOrderId || '',
    productId: item.productId,
    status: purchase.subscriptionState,
    expiresDate,
    gracePeriodExpiresDate: null,
    revocationDate: null,
    appAccountToken: purchase.externalAccountIdentifiers?.obfuscatedExternalAccountId || null,
    signedDate: now,
    validUntil,
    observedAt: now,
  };
}
async function latest(input, env, deps = {}) {
  const { fetchImpl = fetch, now = Date.now, getAccessToken = googleAuth.accessToken } = deps;
  const purchaseToken = input?.purchaseToken;
  if (typeof purchaseToken !== 'string' || !purchaseToken) throw new Error('invalid_purchase');
  const token = await getAccessToken(env, { fetchImpl, now });
  const headers = { Authorization: `Bearer ${token}` };
  const enc = encodeURIComponent(purchaseToken);
  let res, purchase;
  try {
    res = await fetchImpl(`${API}/subscriptionsv2/tokens/${enc}`, { method: 'GET', headers, signal: AbortSignal.timeout(15000) });
    if (res.ok) purchase = await res.json();
  } catch (e) {
    report('google_subscription_api', e, null);
    throw new Error('google_unavailable');
  }
  if (!res.ok) {
    report('google_subscription_api', { httpStatusCode: res.status }, null);
    if (res.status === 400) throw new Error('invalid_purchase');
    if (res.status === 404 || res.status === 410) throw new Error('purchase_not_found');
    if (res.status === 401 || res.status === 403) throw new Error('billing_not_configured');
    throw new Error('google_unavailable');
  }
  const state = evaluateGoogle(purchase, tokenHash(purchaseToken), now());
  if (state.validUntil > 0 && purchase.acknowledgementState === 'ACKNOWLEDGEMENT_STATE_PENDING') {
    try {
      const ack = await fetchImpl(`${API}/subscriptions/${encodeURIComponent(state.productId)}/tokens/${enc}:acknowledge`, {
        method: 'POST', headers: { ...headers, 'Content-Type': 'application/json' }, body: '{}', signal: AbortSignal.timeout(15000),
      });
      if (!ack.ok) report('google_acknowledge', { httpStatusCode: ack.status }, state.environment);
    } catch (e) { report('google_acknowledge', e, state.environment); }
  }
  return state;
}
module.exports = { PACKAGE, tokenHash, evaluateGoogle, latest };
