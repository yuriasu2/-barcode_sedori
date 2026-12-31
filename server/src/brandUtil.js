'use strict';

/**
 * ブランド名の正規化。前後の空白を除き、空や文字列以外はnull。
 * SP-API経路とKeepa経路で同じ規則にする。他の項目(出版社など)へは推測でフォールバックしない。
 */
function normalizeBrand(value) {
  if (typeof value !== 'string') return null;
  return value.trim() || null;
}

module.exports = { normalizeBrand };
