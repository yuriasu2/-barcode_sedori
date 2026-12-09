'use strict';
const { report } = require('./diagnostics');
const TOKEN_URL = 'https://oauth2.googleapis.com/token';
const SCOPE = 'https://www.googleapis.com/auth/androidpublisher';
let cache = null; // { email, token, until }
function _resetCache() { cache = null; }
function getSubtle() {
  if (globalThis.crypto && globalThis.crypto.subtle) return globalThis.crypto.subtle;
  return require('crypto').webcrypto.subtle;
}
const b64url = (bytes) => Buffer.from(bytes).toString('base64url');
async function importKey(pem) {
  const body = String(pem).replace(/\\n/g, '\n').replace(/-----(BEGIN|END) PRIVATE KEY-----/g, '').replace(/\s+/g, '');
  try {
    return await getSubtle().importKey('pkcs8', Buffer.from(body, 'base64'), { name: 'RSASSA-PKCS1-v1_5', hash: 'SHA-256' }, false, ['sign']);
  } catch { throw new Error('billing_not_configured'); }
}
async function accessToken(env, deps = {}) {
  const { fetchImpl = fetch, now = Date.now } = deps;
  const email = env.GOOGLE_PLAY_SERVICE_ACCOUNT_EMAIL;
  const pem = env.GOOGLE_PLAY_SERVICE_ACCOUNT_KEY;
  if (!email || !pem) throw new Error('billing_not_configured');
  if (cache && cache.email === email && now() < cache.until) return cache.token;
  const key = await importKey(pem);
  const iat = Math.floor(now() / 1000);
  const enc = (o) => b64url(Buffer.from(JSON.stringify(o)));
  const unsigned = `${enc({ alg: 'RS256', typ: 'JWT' })}.${enc({ iss: email, scope: SCOPE, aud: TOKEN_URL, iat, exp: iat + 3600 })}`;
  const sig = await getSubtle().sign('RSASSA-PKCS1-v1_5', key, Buffer.from(unsigned));
  const assertion = `${unsigned}.${b64url(sig)}`;
  // 診断にはHTTPステータスだけを渡す(応答本文・assertion・メール・鍵は渡さない)。
  const fail = (message, httpStatusCode) => {
    const error = new Error(message);
    if (httpStatusCode !== undefined) error.httpStatusCode = httpStatusCode;
    report('google_token', error);
    const thrown = new Error(message);
    thrown.reported = true;
    return thrown;
  };
  let data;
  try {
    const res = await fetchImpl(TOKEN_URL, {
      method: 'POST',
      headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
      body: `grant_type=${encodeURIComponent('urn:ietf:params:oauth:grant-type:jwt-bearer')}&assertion=${assertion}`,
      signal: AbortSignal.timeout(15000),
    });
    if (!res.ok) throw fail(res.status === 400 || res.status === 401 ? 'billing_not_configured' : 'google_unavailable', res.status);
    data = await res.json();
  } catch (e) {
    if (e.reported) throw e;
    throw fail('google_unavailable');
  }
  if (!data || typeof data.access_token !== 'string' || !data.access_token) throw fail('google_unavailable');
  const ttl = Number(data.expires_in) > 0 ? Number(data.expires_in) : 3600;
  cache = { email, token: data.access_token, until: now() + (ttl - 60) * 1000 };
  return data.access_token;
}
module.exports = { accessToken, _resetCache };
