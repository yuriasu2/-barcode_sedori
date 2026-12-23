'use strict';
// 審査用コード(Secret `REVIEW_ACCESS_CODE`)の照合。コードそのものは返さず、ログにも出さない。
const { createHash, timingSafeEqual } = require('node:crypto');
// 半角の大文字にそろえ、英数字以外(空白・改行・横線など)を除く。
const normalize = value => typeof value === 'string' ? value.normalize('NFKC').toUpperCase().replace(/[^A-Z0-9]/g, '') : '';
const sha256 = value => createHash('sha256').update(value).digest();
function configured(env) {
  const code = normalize(env.REVIEW_ACCESS_CODE);
  return code.length < 16 ? null : sha256(code); // 短い設定で Pro が開くのを防ぐ。
}
function currentId(env = process.env) {
  return configured(env)?.toString('hex') ?? null;
}
function matches(input, env = process.env) {
  const expected = configured(env);
  if (!expected || typeof input !== 'string' || input.length < 1 || input.length > 64) return null;
  return timingSafeEqual(sha256(normalize(input)), expected) ? expected.toString('hex') : null;
}
module.exports = { currentId, matches };
