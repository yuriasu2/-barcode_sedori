'use strict';

/**
 * コード種別判定 (CHANGES-v2.md準拠)
 *
 * インストアコード(ブックオフ99形式・学習テーブル)は機能ごと削除。
 * 判定は以下の分類:
 *  - 978/979始まり13桁                   -> isbn
 *  - 192/191始まり13桁                   -> unresolved (reason: book_jan_second_line)
 *  - 上記以外でチェックデジット有効な13桁 -> jan (45/49の日本JANに限らず全EAN-13を受け入れる)
 *  - それ以外(桁数不正/CD不正など)        -> unresolved (reason: unsupported)
 */

const CODE_TYPES = {
  ISBN: 'isbn',
  JAN: 'jan',
  UNRESOLVED: 'unresolved',
};

/** 13桁の数字文字列かどうか */
function isEan13(code) {
  return typeof code === 'string' && /^\d{13}$/.test(code);
}

/**
 * EAN-13/JANのチェックデジットを計算する。
 * 入力は先頭12桁(チェックデジットを除く)。
 * @param {string} body12 12桁の数字文字列
 * @returns {number} チェックデジット(0-9)
 */
function calcEan13CheckDigit(body12) {
  if (!/^\d{12}$/.test(body12)) {
    throw new Error('calcEan13CheckDigit: body must be 12 digits');
  }
  // GS1/JAN(EAN-13)方式: 奇数位(1始まり, 左から)×1 + 偶数位×3 の合計を10の倍数に丸める差分
  let sum = 0;
  for (let i = 0; i < 12; i++) {
    const digit = Number(body12[i]);
    const weight = (i % 2 === 0) ? 1 : 3; // 1桁目(index0)は奇数位=weight1
    sum += digit * weight;
  }
  const mod = sum % 10;
  return mod === 0 ? 0 : 10 - mod;
}

/**
 * 13桁のEAN-13/ISBN-13/JANコードのチェックデジットを検証する。
 * @param {string} code13
 * @returns {boolean}
 */
function validateEan13CheckDigit(code13) {
  if (!isEan13(code13)) return false;
  const body = code13.slice(0, 12);
  const cd = Number(code13[12]);
  return calcEan13CheckDigit(body) === cd;
}

/**
 * strategy配列。上から順に match() を確認し、最初にmatchしたstrategyのresolve()を試す。
 */
const strategies = [
  {
    name: 'isbn13',
    match: (code) => isEan13(code) && (code.startsWith('978') || code.startsWith('979')),
    resolve: (code) => ({
      codeType: CODE_TYPES.ISBN,
      isbn13: code,
      checkDigitValid: validateEan13CheckDigit(code),
    }),
  },
  {
    name: 'book_jan_second_line',
    // 書籍JANコード2段目 (192/191始まり)。単独では価格/Cコードのみで商品を一意特定できない。
    // 全EAN-13をjanに受け入れる前に判定する必要がある(順序重要)。
    match: (code) => isEan13(code) && (code.startsWith('192') || code.startsWith('191')),
    resolve: () => ({
      codeType: CODE_TYPES.UNRESOLVED,
      reason: 'book_jan_second_line',
    }),
  },
  {
    name: 'jan',
    // 978/979(ISBN)・192/191(書籍2段目)を除く、チェックデジット有効な全EAN-13をJANとして扱う。
    // 日本(45/49)に限らず海外GS1プレフィックスの商品もAmazon検索の対象にする。
    match: (code) => isEan13(code) && validateEan13CheckDigit(code),
    resolve: (code) => ({
      codeType: CODE_TYPES.JAN,
      jan: code,
      checkDigitValid: true,
    }),
  },
];

/**
 * 8桁(EAN-8)・12桁(UPC-A)を13桁へ直す。GTINは先頭0埋めでもチェックデジットが保たれるため、
 * 8桁は00000、12桁は0を前置した13桁でEAN-13のチェックデジット検証が通れば採用する。
 * 不正(検証NG)や他の桁数はそのまま返し、後段で unsupported になる。
 */
function normalizeShortCode(code) {
  let padded = null;
  if (/^\d{8}$/.test(code)) padded = '00000' + code;
  else if (/^\d{12}$/.test(code)) padded = '0' + code;
  return padded && validateEan13CheckDigit(padded) ? padded : code;
}

/**
 * コードを判定するメインエントリポイント。
 * @param {string} code 13桁の数字文字列
 * @returns {{codeType: string, isbn13?: string, jan?: string, reason?: string}}
 */
function convertCode(code) {
  if (typeof code !== 'string' || code.trim() === '') {
    return { codeType: CODE_TYPES.UNRESOLVED, reason: 'invalid_format' };
  }
  code = code.trim();
  code = normalizeShortCode(code);

  for (const strategy of strategies) {
    if (strategy.match(code)) {
      const result = strategy.resolve(code);
      if (result) return result;
    }
  }
  return { codeType: CODE_TYPES.UNRESOLVED, reason: 'unsupported' };
}

module.exports = {
  CODE_TYPES,
  isEan13,
  calcEan13CheckDigit,
  validateEan13CheckDigit,
  convertCode,
  strategies,
};
