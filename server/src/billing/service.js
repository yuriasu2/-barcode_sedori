'use strict';
const { randomUUID, createHash } = require('node:crypto');
const tokens = require('./tokens');
const apple = require('./apple');
const { evaluate } = require('./state');
const google = require('./google');
const { report } = require('./diagnostics');
const reviewCode = require('./reviewCode');
const { rateLimitKeyFor } = require('../ipRateLimit');
// Google検証の1ネットワーク(IPv6は/64)あたりの上限(回/分)。Play APIの照会の水増しを防ぐ。運用で調整できる。
const GOOGLE_VERIFY_PER_NETWORK_PER_MINUTE = 10;
// Google検証の全体上限(回/分)。Play APIのクォータ枯渇を防ぐ。実トラフィックでは未調整で、調整できる。
const GOOGLE_VERIFY_GLOBAL_PER_MINUTE = 300;
// Google検証の全体上限(回/日)。Play APIの日次クォータ枯渇を防ぐ。実クォータは未確認で、調整できる。
const GOOGLE_VERIFY_GLOBAL_PER_DAY = 50000;
// 審査用コードで Pro を出す全体上限(回/日)。コードが漏れたときに広がる速さを抑える(更新は数えない)。
const REVIEW_CODE_GLOBAL_PER_DAY = 50;
const DAY = 86400000;
const verifiedRequests = new WeakMap();
async function call(name, body) {
  const ns = globalThis.__billingDO;
  if (!ns) throw new Error('billing_not_configured');
  const response = await ns.get(ns.idFromName(name)).fetch('https://billing/internal', { method: 'POST', body: JSON.stringify(body) });
  const result = await response.json();
  if (!response.ok) throw new Error(result.error || 'billing_unavailable');
  return result;
}
async function limit(key, limit, daily = false) {
  const hash = createHash('sha256').update(key).digest('hex');
  if (!(await call(`limit:${hash}`, { op: 'limit', limit, daily })).allowed) throw new Error('billing_rate_limited');
}
function session(headers) {
  try { return tokens.verify(headers['x-billing-session'], 'session'); }
  catch { throw new Error('billing_unauthorized'); }
}
function claims(headers) {
  if (!headers.authorization?.startsWith('Bearer ')) throw new Error('billing_unauthorized');
  const access = tokens.verify(headers.authorization.slice(7), 'access');
  const s = session(headers);
  if (access.sid !== s.sid || !['Production', 'Sandbox'].includes(access.environment)) throw new Error('billing_unauthorized');
  return access;
}
function isPro(headers) { return verifiedRequests.get(headers)?.pro === true; }
async function authorize(req, res) {
  verifiedRequests.delete(req.headers);
  const path = new URL(req.url, 'https://local').pathname;
  if (path.startsWith('/api/billing/') || path === '/api/apple/notifications') return true;
  if (!req.headers.authorization) return true;
  try {
    const c = claims(req.headers);
    verifiedRequests.set(req.headers, { pro: true, environment: c.environment });
    return true;
  } catch (e) { sendError(res, e, 401); return false; }
}
function sendError(res, error, fallback = 503) {
  report('billing_response', error);
  const code = error.message;
  const status = code === 'billing_rate_limited' ? 429 : ['invalid_purchase', 'purchase_not_found', 'invalid_environment', 'invalid_code'].includes(code) ? 400 : code === 'billing_unauthorized' ? 401 : fallback;
  return res.status(status).json({ error: status === 503 ? 'billing_unavailable' : code, message: status === 429 ? '購入状態の確認が集中しています。少し待って再度お試しください。' : '購入状態を確認できませんでした。再購入せず、しばらくしてから再度お試しください。' });
}
function register(router) {
  const route = (path, handler) => router.post(path, async (req, res) => {
    try {
      await limit(`ip:${req.headers['cf-connecting-ip'] || 'local'}`, 20);
      return res.json(await handler(req));
    } catch (e) { return sendError(res, e); }
  });
  route('/api/billing/session', async req => {
    const configured = req.body?.platform === 'android'
      ? process.env.GOOGLE_PLAY_SERVICE_ACCOUNT_EMAIL && process.env.GOOGLE_PLAY_SERVICE_ACCOUNT_KEY
      : process.env.APPLE_IAP_PRIVATE_KEY && process.env.APPLE_IAP_KEY_ID && process.env.APPLE_IAP_ISSUER_ID;
    if (!configured) throw new Error('billing_not_configured');
    const sid = randomUUID();
    return { session: tokens.issue('session', { sid }, Date.now() + 365 * DAY), appAccountToken: sid };
  });
  function grant(result, common) {
    const now = Date.now();
    const expiresAt = Math.floor(Math.min(now + 15 * 60000, result.state.validUntil) / 1000) * 1000;
    const pro = expiresAt > now;
    return { pro, pending: false, provisional: result.provisional, expiresAt: pro ? expiresAt : 0,
      accessToken: pro ? tokens.issue('access', common, expiresAt) : null,
      refreshToken: tokens.issue('refresh', common, now + 90 * DAY) };
  }
  async function entitlement(s, environment, originalTransactionId, force) {
    const result = await call(`subscription:${environment}:${originalTransactionId}`, { environment, originalTransactionId, force });
    return grant(result, { sid: s.sid, environment, originalTransactionId });
  }
  async function googleEntitlement(s, hash, input) {
    const result = await call(`subscription:google:${hash}`, { provider: 'google', ...input });
    return grant(result, { sid: s.sid, provider: 'google', environment: result.state.environment, originalTransactionId: hash });
  }
  function reviewEntitlement(s, codeId) {
    return grant({ state: { validUntil: Infinity }, provisional: false }, { sid: s.sid, provider: 'review', environment: 'Production', originalTransactionId: codeId });
  }
  route('/api/billing/code/redeem', async req => {
    const s = session(req.headers);
    await limit(`session:${s.sid}`, 10);
    const codeId = reviewCode.matches(req.body?.code);
    if (!codeId) throw new Error('invalid_code');
    // 鍵にコードの ID を含め、交換すれば当日の回数が新しくなるようにする。
    await limit(`review-code-global:day:${codeId}`, REVIEW_CODE_GLOBAL_PER_DAY, true);
    return reviewEntitlement(s, codeId);
  });
  route('/api/billing/google/verify', async req => {
    const s = session(req.headers);
    const purchaseToken = req.body?.purchaseToken;
    if (typeof purchaseToken !== 'string' || purchaseToken.length < 1 || purchaseToken.length > 2000) throw new Error('invalid_purchase');
    await limit(`session:${s.sid}`, 10);
    await limit(`google-ip:${rateLimitKeyFor(req.headers['cf-connecting-ip'] || 'local')}`, GOOGLE_VERIFY_PER_NETWORK_PER_MINUTE);
    await limit('google-verify-global:minute', GOOGLE_VERIFY_GLOBAL_PER_MINUTE);
    await limit('google-verify-global:day', GOOGLE_VERIFY_GLOBAL_PER_DAY, true);
    return googleEntitlement(s, google.tokenHash(purchaseToken), { purchaseToken, force: true });
  });
  route('/api/billing/verify', async req => {
    const s = session(req.headers);
    await limit(`session:${s.sid}`, 10);
    const tx = await apple.decode(req.body?.signedTransaction, 'verifyAndDecodeTransaction');
    evaluate(tx, {}, 1); // Checks product/type; expiry does not invalidate a legitimate restore proof.
    return entitlement(s, tx.environment, tx.originalTransactionId, true);
  });
  route('/api/billing/refresh', async req => {
    const s = session(req.headers);
    await limit(`session:${s.sid}`, 10);
    const r = tokens.verify(req.body?.refreshToken, 'refresh');
    if (r.sid !== s.sid) throw new Error('billing_unauthorized');
    if (r.provider === 'review') {
      // コードを交換・削除したら、前のコードで出した利用証は更新しない。
      const codeId = reviewCode.currentId();
      if (!codeId || r.originalTransactionId !== codeId) throw new Error('purchase_not_found');
      return reviewEntitlement(s, codeId);
    }
    if (r.provider === 'google') return googleEntitlement(s, r.originalTransactionId, { force: false });
    return entitlement(s, r.environment, r.originalTransactionId, false);
  });
  route('/api/apple/notifications', async req => {
    const n = await apple.decode(req.body?.signedPayload, 'verifyAndDecodeNotification');
    if (n.notificationType === 'TEST') return { stored: true };
    if (!n.data?.signedTransactionInfo || !n.notificationUUID) throw new Error('invalid_purchase');
    const tx = await apple.decode(n.data.signedTransactionInfo, 'verifyAndDecodeTransaction');
    if (tx.environment !== n.data.environment) throw new Error('invalid_purchase');
    // Apple is re-queried for every non-duplicate notification. No event-name-only grant.
    evaluate(tx, {}, 1);
    const state = tx.revocationDate ? evaluate(tx, {}, 5) : null;
    await call(`subscription:${tx.environment}:${tx.originalTransactionId}`, { environment: tx.environment, originalTransactionId: tx.originalTransactionId, force: true, notification: { id: n.notificationUUID, state } });
    return { stored: true };
  });
}
module.exports = { register, authorize, isPro, claims };
