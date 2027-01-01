'use strict';

// 電池入り商品の FBA 出品の申告(純粋関数)。
// 設計: docs/superpowers/specs/2026-12-31-fba-battery-listing-design.md
// カタログに無い値は推測で補わず「足りない」とする。

const DRY_COMPOSITIONS = new Set([
  'alkaline', 'manganese', 'zinc', 'zinc_carbon', 'zinc_chloride', 'NiMh', 'NiCAD',
  'nickel_oxyhydroxide', 'nickel_zinc', 'silver_oxide', 'zinc_air',
]);
const LITHIUM_ION_COMPOSITIONS = new Set([
  'lithium_ion', 'lithium_polymer', 'lithium_cobalt', 'lithium_nickel_cobalt_aluminum',
  'lithium_nickel_manganese_cobalt', 'lithium_phosphate', 'lithium_titanate',
]);
const LITHIUM_METAL_COMPOSITIONS = new Set([
  'lithium_metal', 'lithium_manganese_dioxide', 'lithium_thionyl_chloride', 'lithium_air',
]);
// 系統不明。イオン系と金属系の両方の項目を要求する。
const UNKNOWN_LITHIUM = 'lithium';

const BATTERY_PRODUCT_TYPES = new Set(['BATTERY', 'POWER_BANK', 'PORTABLE_POWER_BANK']);

const MESSAGES = {
  hazmat: '危険物に該当する商品はアプリからFBA出品できません。セラーセントラルから出品してください。',
  hazmatUnknown:
    'Amazonの商品情報では、危険物に該当するか不明です。仕入れ内容を開いて、該当するかを選んでください。',
  batteryProduct: '電池そのものの商品はアプリからFBA出品できません。セラーセントラルから出品してください。',
  usesBattery: 'Amazonの商品情報では電池を使う商品です。仕入れ内容で電池を選び直してください。',
  lithiumIncluded: 'Amazonの商品情報ではリチウム電池が付属する商品です。仕入れ内容で電池を選び直してください。',
  noComposition: '電池の材質が選ばれていません。仕入れ内容で電池の材質を選んでください。',
  compositionMismatch: '電池の材質がAmazonの商品情報と違います。仕入れ内容で確認してください。',
  unsupported: 'この種類の電池はアプリからFBA出品できません。セラーセントラルから出品してください。',
  fetchFailed: 'Amazonから電池の情報を取得できませんでした。時間をおいてもう一度お試しください。',
};

function missingMessage(names) {
  const list = names.map((n) => `「${n}」`).join('');
  return `Amazonに${list}が登録されていないため、アプリからFBA出品できません。セラーセントラルから出品してください。`;
}

/** 材質の分類。'dry' | 'lithium' | 'unsupported'、材質が無ければ null。 */
function compositionKind(composition) {
  if (typeof composition !== 'string' || !composition) return null;
  if (DRY_COMPOSITIONS.has(composition)) return 'dry';
  if (
    composition === UNKNOWN_LITHIUM ||
    LITHIUM_ION_COMPOSITIONS.has(composition) ||
    LITHIUM_METAL_COMPOSITIONS.has(composition)
  ) {
    return 'lithium';
  }
  return 'unsupported';
}

const first = (x) => (Array.isArray(x) ? x[0] : x);
const nonEmptyString = (x) => (typeof x === 'string' && x ? x : null);

/** {value, unit} の値が正の数で単位があるものだけ返す。それ以外は null(不足扱い)。 */
function positiveMeasure(x) {
  const m = first(x);
  if (!m || !Number.isFinite(m.value) || m.value <= 0 || !nonEmptyString(m.unit)) return null;
  return { value: m.value, unit: m.unit };
}

function cellCount(x) {
  const m = first(x);
  return m && Number.isInteger(m.value) && m.value >= 0 ? m.value : null;
}

/** getCatalogItem 応答から電池の情報を取り出す(内部用。そのまま応答に返さない)。 */
function parseCatalogBattery(response) {
  const attributes = (response && response.attributes) || {};
  const battery = first(attributes.battery) || {};
  const lithiumBattery = first(attributes.lithium_battery) || {};
  const included = first(attributes.batteries_included);
  const productType = first(response && response.productTypes);
  const cellComposition = first(battery.cell_composition);
  const packaging = first(lithiumBattery.packaging);
  const numBatteries = (Array.isArray(attributes.num_batteries) ? attributes.num_batteries : [])
    .filter((n) => n && Number.isInteger(n.quantity) && n.quantity >= 1)
    .map((n) => (n.type === undefined ? { quantity: n.quantity } : { quantity: n.quantity, type: n.type }));
  return {
    productType: (productType && productType.productType) || null,
    included: included && typeof included.value === 'boolean' ? included.value : null,
    composition: nonEmptyString(cellComposition && cellComposition.value),
    weight: positiveMeasure(battery.weight),
    energyContent: positiveMeasure(lithiumBattery.energy_content),
    lithiumWeight: positiveMeasure(lithiumBattery.weight),
    packaging: nonEmptyString(packaging && packaging.value),
    numBatteries,
    ionCells: cellCount(attributes.number_of_lithium_ion_cells),
    metalCells: cellCount(attributes.number_of_lithium_metal_cells),
  };
}

/** リチウムの材質が、イオン系・金属系のどちらの項目を必要とするか。 */
function lithiumRequirements(composition) {
  const unknown = composition === UNKNOWN_LITHIUM;
  return {
    ion: unknown || LITHIUM_ION_COMPOSITIONS.has(composition),
    metal: unknown || LITHIUM_METAL_COMPOSITIONS.has(composition),
    // 系統不明のときだけ、個数は 0 も可。
    minCells: unknown ? 0 : 1,
  };
}

const MISSING_NAMES = {
  numBatteries: '電池の種類と数',
  ionCells: 'リチウムイオン電池の数',
  energy: '電力量',
};
// アプリで入力して補える項目(batteryInput)。
const FILLABLE_NAMES = new Set(Object.values(MISSING_NAMES));

/** 不足が入力で解決できるときの文言。 */
function fillableMessage(names) {
  const list = names.map((n) => `「${n}」`).join('');
  return `Amazonに${list}が登録されていません。仕入れ内容を開いて入力してください。`;
}

/** カタログに無い項目だけを batteryInput で補う。元の details は書き換えない。 */
function fillBatteryDetails(details, input) {
  const filled = { ...details };
  if (!details.numBatteries.length && input.batteryCount != null) {
    const type = details.composition === 'lithium_polymer' ? 'lithium_polymer' : 'lithium_ion';
    filled.numBatteries = [{ quantity: input.batteryCount, type }];
  }
  if (!(details.ionCells >= 1) && input.ionCells != null) filled.ionCells = input.ionCells;
  if (!details.energyContent && input.energy != null) filled.energyContent = input.energy;
  return filled;
}

/** リチウムの必須項目のうち足りないものを日本語名で返す(材質そのものは含めない)。 */
function missingLithiumFields(details, composition) {
  const { ion, metal, minCells } = lithiumRequirements(composition);
  const enough = (count) => count !== null && count >= minCells;
  const missing = [];
  if (!details.weight) missing.push('電池の重量');
  if (!details.numBatteries.length) missing.push(MISSING_NAMES.numBatteries);
  if (!details.packaging) missing.push('電池の包装方法');
  if (ion && !enough(details.ionCells)) missing.push(MISSING_NAMES.ionCells);
  if (ion && !details.energyContent) missing.push(MISSING_NAMES.energy);
  if (metal && !enough(details.metalCells)) missing.push('リチウム金属電池の数');
  if (metal && !details.lithiumWeight) missing.push('リチウムの重量');
  return missing;
}

function isBatteryProduct(details) {
  return BATTERY_PRODUCT_TYPES.has(details.productType) || details.packaging === 'batteries_only';
}

const valueIn = (measure, unit) => (measure && measure.unit === unit ? measure.value : null);

/** GET /api/listings/dangerous-goods の battery(公開用)。 */
function publicBattery(details) {
  const kind = compositionKind(details.composition);
  return {
    included: details.included,
    composition: details.composition,
    kind,
    weightGrams: valueIn(details.weight, 'grams'),
    energyWh: valueIn(details.energyContent, 'watt_hours'),
    capacityMah:
      valueIn(details.energyContent, 'milliampere_hour') ?? valueIn(details.energyContent, 'milliamp_hours'),
    packaging: details.packaging,
    missing: kind === 'lithium' ? missingLithiumFields(details, details.composition) : [],
    isBatteryProduct: isBatteryProduct(details),
  };
}

const blocked = (message) => ({ ok: false, message });
const allowed = (declaration) => ({ ok: true, declaration });

/**
 * batteriesIncluded を送ってきた FBA 出品の可否を決める。
 * @param {{hazmat:string, batteries:string, batteriesIncluded:boolean, cellComposition?:string,
 *   batteryInput?:{batteryCount?:number, ionCells?:number, energy?:{value:number, unit:string}},
 *   hazmatConfirmed?:boolean}} declared
 * @param {{batteriesRequired:boolean|null, hazmat:string|null, hazmatUnknown?:boolean, details:object}|null} catalog
 *   カタログの取得に失敗したときは null。
 * @returns {{ok:true, declaration:object}|{ok:false, message:string}}
 */
function decideDeclaration(declared, catalog) {
  if (declared.hazmat === 'applicable') return blocked(MESSAGES.hazmat);
  if (catalog && catalog.hazmat === 'applicable') {
    // 登録が「不明」だけなら、利用者が「該当しない」を選んだときに限り先へ進む。
    // hazmatConfirmed を送らない古いアプリには選ぶ画面が無いので、今の文言で止める。
    if (!catalog.hazmatUnknown || declared.hazmatConfirmed === undefined) return blocked(MESSAGES.hazmat);
    if (declared.hazmatConfirmed !== true) return blocked(MESSAGES.hazmatUnknown);
  }
  const details = catalog && catalog.details;
  if (details && isBatteryProduct(details)) return blocked(MESSAGES.batteryProduct);

  const catalogKind = details ? compositionKind(details.composition) : null;

  if (!declared.batteriesIncluded) {
    if (declared.batteries === 'none') {
      if (catalog && (catalog.batteriesRequired === true || details.included === true)) {
        return blocked(MESSAGES.usesBattery);
      }
      return allowed({ type: 'none' });
    }
    if (details && details.included === true && catalogKind === 'lithium') {
      return blocked(MESSAGES.lithiumIncluded);
    }
    return allowed({ type: 'separate' });
  }

  const composition = declared.cellComposition;
  const kind = compositionKind(composition);
  if (kind === null) return blocked(MESSAGES.noComposition);
  if (kind === 'unsupported') return blocked(MESSAGES.unsupported);
  if (kind === 'dry') {
    if (catalogKind === 'lithium') return blocked(MESSAGES.compositionMismatch);
    return allowed({ type: 'dry', composition });
  }
  if (!details) return blocked(MESSAGES.fetchFailed);
  if (details.composition && details.composition !== composition) {
    return blocked(MESSAGES.compositionMismatch);
  }
  // 入力で補うのは、イオン系で申告とカタログの材質が同じときだけ。
  const fillable = LITHIUM_ION_COMPOSITIONS.has(composition) && details.composition === composition;
  const input = declared.batteryInput;
  const filled = fillable && input ? fillBatteryDetails(details, input) : details;
  const missing = missingLithiumFields(filled, composition);
  if (!details.composition) missing.unshift('電池の材質');
  if (missing.length) {
    // batteryInput を送らないアプリには入力欄が無いので、今の文言のまま。
    const canInput = input && fillable && missing.every((n) => FILLABLE_NAMES.has(n));
    return blocked(canInput ? fillableMessage(missing) : missingMessage(missing));
  }
  return allowed({ type: 'lithium', details: filled });
}

/** Amazon へ送る電池の attributes。各要素はスキーマで許される子だけに絞る。 */
function buildBatteryAttributes(declaration, marketplaceId) {
  const item = (fields) => [{ ...fields, marketplace_id: marketplaceId }];
  if (declaration.type === 'none') return { batteries_required: item({ value: false }) };

  const attributes = {
    batteries_required: item({ value: true }),
    batteries_included: item({ value: declaration.type !== 'separate' }),
  };
  if (declaration.type === 'dry') {
    attributes.battery = item({ cell_composition: [{ value: declaration.composition }] });
  }
  if (declaration.type === 'lithium') {
    const { details } = declaration;
    const { ion, metal } = lithiumRequirements(details.composition);
    attributes.battery = item({
      cell_composition: [{ value: details.composition }],
      weight: [details.weight],
    });
    attributes.num_batteries = details.numBatteries.map((n) => ({ ...n, marketplace_id: marketplaceId }));
    const lithiumBattery = { packaging: [{ value: details.packaging }] };
    if (ion) {
      attributes.number_of_lithium_ion_cells = item({ value: details.ionCells });
      lithiumBattery.energy_content = [details.energyContent];
    }
    if (metal) {
      attributes.number_of_lithium_metal_cells = item({ value: details.metalCells });
      lithiumBattery.weight = [details.lithiumWeight];
    }
    attributes.lithium_battery = item(lithiumBattery);
  }
  return attributes;
}

module.exports = {
  compositionKind,
  parseCatalogBattery,
  publicBattery,
  decideDeclaration,
  buildBatteryAttributes,
};
