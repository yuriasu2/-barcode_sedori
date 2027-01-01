'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');

const bd = require('../src/batteryDeclaration');
const { ionCatalog, metalCatalog } = require('./fixtures/battery-catalog');

const MP = 'A1VC38T7YXB528';

test('compositionKind: 乾電池系・リチウム系・対応外を分類する', () => {
  for (const c of ['alkaline', 'manganese', 'zinc', 'zinc_carbon', 'zinc_chloride', 'NiMh', 'NiCAD',
    'nickel_oxyhydroxide', 'nickel_zinc', 'silver_oxide', 'zinc_air']) {
    assert.equal(bd.compositionKind(c), 'dry', c);
  }
  for (const c of ['lithium_ion', 'lithium_polymer', 'lithium_cobalt', 'lithium_nickel_cobalt_aluminum',
    'lithium_nickel_manganese_cobalt', 'lithium_phosphate', 'lithium_titanate', 'lithium_metal',
    'lithium_manganese_dioxide', 'lithium_thionyl_chloride', 'lithium_air', 'lithium']) {
    assert.equal(bd.compositionKind(c), 'lithium', c);
  }
  assert.equal(bd.compositionKind('lead_acid'), 'unsupported');
  assert.equal(bd.compositionKind('constructor'), 'unsupported');
  assert.equal(bd.compositionKind(null), null);
  assert.equal(bd.compositionKind(''), null);
});

test('publicBattery: そろったリチウムイオンは値を返し missing は空', () => {
  assert.deepEqual(bd.publicBattery(bd.parseCatalogBattery(ionCatalog())), {
    included: true,
    composition: 'lithium_ion',
    kind: 'lithium',
    weightGrams: 4.5,
    energyWh: 1.5,
    capacityMah: null,
    packaging: 'batteries_contained_in_equipment',
    missing: [],
    isBatteryProduct: false,
  });
});

test('publicBattery: 属性が無ければすべて null・missing は空', () => {
  assert.deepEqual(bd.publicBattery(bd.parseCatalogBattery({})), {
    included: null,
    composition: null,
    kind: null,
    weightGrams: null,
    energyWh: null,
    capacityMah: null,
    packaging: null,
    missing: [],
    isBatteryProduct: false,
  });
});

test('publicBattery: 単位が grams / watt_hours 以外は換算せず null(不足にはしない)', () => {
  const r = bd.publicBattery(bd.parseCatalogBattery(ionCatalog({
    battery: [{ cell_composition: [{ value: 'lithium_ion' }], weight: [{ value: 1, unit: 'kilograms' }] }],
    lithium_battery: [{ packaging: [{ value: 'batteries_only' }], energy_content: [{ value: 5, unit: 'kilowatt_hours' }] }],
  })));
  assert.equal(r.weightGrams, null);
  assert.equal(r.energyWh, null);
  assert.deepEqual(r.missing, []);
});

test('publicBattery: 乾電池と対応外の材質は missing が空', () => {
  for (const [value, kind] of [['alkaline', 'dry'], ['lead_acid', 'unsupported']]) {
    const r = bd.publicBattery(bd.parseCatalogBattery({ attributes: { battery: [{ cell_composition: [{ value }] }] } }));
    assert.equal(r.kind, kind);
    assert.deepEqual(r.missing, []);
  }
});

test('publicBattery: 電池そのものの商品(productType または packaging)', () => {
  for (const type of ['BATTERY', 'POWER_BANK', 'PORTABLE_POWER_BANK']) {
    assert.equal(bd.publicBattery(bd.parseCatalogBattery({ productTypes: [{ productType: type }] })).isBatteryProduct, true);
  }
  const r = bd.parseCatalogBattery(ionCatalog({ lithium_battery: [{ packaging: [{ value: 'batteries_only' }] }] }));
  assert.equal(bd.publicBattery(r).isBatteryProduct, true);
});

const ION_MISSING_CASES = [
  ['電池の重量', { battery: [{ cell_composition: [{ value: 'lithium_ion' }] }] }],
  ['電池の重量', { battery: [{ cell_composition: [{ value: 'lithium_ion' }], weight: [{ value: 0, unit: 'grams' }] }] }],
  ['電池の重量', { battery: [{ cell_composition: [{ value: 'lithium_ion' }], weight: [{ value: 3 }] }] }],
  ['電池の種類と数', { num_batteries: undefined }],
  ['電池の種類と数', { num_batteries: [{ quantity: 0, type: 'aa' }] }],
  ['電池の種類と数', { num_batteries: [{ quantity: 1.5, type: 'aa' }] }],
  ['電池の包装方法', { lithium_battery: [{ energy_content: [{ value: 1, unit: 'watt_hours' }] }] }],
  ['リチウムイオン電池の数', { number_of_lithium_ion_cells: undefined }],
  ['リチウムイオン電池の数', { number_of_lithium_ion_cells: [{ value: 0 }] }],
  ['リチウムイオン電池の数', { number_of_lithium_ion_cells: [{ value: 1.5 }] }],
  ['電力量', { lithium_battery: [{ packaging: [{ value: 'batteries_contained_in_equipment' }] }] }],
  ['電力量', { lithium_battery: [{ packaging: [{ value: 'batteries_contained_in_equipment' }], energy_content: [{ value: -1, unit: 'watt_hours' }] }] }],
];

test('missing: リチウムイオンの各不足項目', () => {
  for (const [name, override] of ION_MISSING_CASES) {
    const r = bd.publicBattery(bd.parseCatalogBattery(ionCatalog(override)));
    assert.deepEqual(r.missing, [name], JSON.stringify(override));
  }
});

test('missing: リチウム金属の各不足項目', () => {
  assert.deepEqual(bd.publicBattery(bd.parseCatalogBattery(metalCatalog())).missing, []);
  assert.deepEqual(
    bd.publicBattery(bd.parseCatalogBattery(metalCatalog({ number_of_lithium_metal_cells: undefined }))).missing,
    ['リチウム金属電池の数']
  );
  assert.deepEqual(
    bd.publicBattery(bd.parseCatalogBattery(metalCatalog({
      lithium_battery: [{ packaging: [{ value: 'batteries_packed_with_equipment' }] }],
    }))).missing,
    ['リチウムの重量']
  );
});

test('missing: 系統不明の lithium はイオン系と金属系の両方が必要で、個数は0も可', () => {
  const battery = [{ cell_composition: [{ value: 'lithium' }], weight: [{ value: 3, unit: 'grams' }] }];
  assert.deepEqual(
    bd.publicBattery(bd.parseCatalogBattery(ionCatalog({ battery }))).missing,
    ['リチウム金属電池の数', 'リチウムの重量']
  );
  const full = ionCatalog({
    battery,
    number_of_lithium_ion_cells: [{ value: 1 }],
    number_of_lithium_metal_cells: [{ value: 0 }],
    lithium_battery: [{
      packaging: [{ value: 'batteries_contained_in_equipment' }],
      energy_content: [{ value: 1, unit: 'watt_hours' }],
      weight: [{ value: 0.3, unit: 'grams' }],
    }],
  });
  assert.deepEqual(bd.publicBattery(bd.parseCatalogBattery(full)).missing, []);
});

test('buildBatteryAttributes: 3択と乾電池系', () => {
  assert.deepEqual(bd.buildBatteryAttributes({ type: 'none' }, MP), {
    batteries_required: [{ value: false, marketplace_id: MP }],
  });
  assert.deepEqual(bd.buildBatteryAttributes({ type: 'separate' }, MP), {
    batteries_required: [{ value: true, marketplace_id: MP }],
    batteries_included: [{ value: false, marketplace_id: MP }],
  });
  assert.deepEqual(bd.buildBatteryAttributes({ type: 'dry', composition: 'alkaline' }, MP), {
    batteries_required: [{ value: true, marketplace_id: MP }],
    batteries_included: [{ value: true, marketplace_id: MP }],
    battery: [{ cell_composition: [{ value: 'alkaline' }], marketplace_id: MP }],
  });
});

test('buildBatteryAttributes: リチウムイオンは必須の子だけを送る', () => {
  const details = bd.parseCatalogBattery(ionCatalog());
  assert.deepEqual(bd.buildBatteryAttributes({ type: 'lithium', details }, MP), {
    batteries_required: [{ value: true, marketplace_id: MP }],
    batteries_included: [{ value: true, marketplace_id: MP }],
    battery: [{
      cell_composition: [{ value: 'lithium_ion' }],
      weight: [{ value: 4.5, unit: 'grams' }],
      marketplace_id: MP,
    }],
    num_batteries: [
      { quantity: 1, type: 'lithium_ion', marketplace_id: MP },
      { quantity: 2, type: 'nonstandard_battery', marketplace_id: MP },
    ],
    number_of_lithium_ion_cells: [{ value: 1, marketplace_id: MP }],
    lithium_battery: [{
      packaging: [{ value: 'batteries_contained_in_equipment' }],
      energy_content: [{ value: 1.5, unit: 'watt_hours' }],
      marketplace_id: MP,
    }],
  });
});

test('buildBatteryAttributes: リチウム金属は金属の数とリチウム重量', () => {
  const attrs = bd.buildBatteryAttributes({ type: 'lithium', details: bd.parseCatalogBattery(metalCatalog()) }, MP);
  assert.equal(attrs.number_of_lithium_ion_cells, undefined);
  assert.deepEqual(attrs.number_of_lithium_metal_cells, [{ value: 2, marketplace_id: MP }]);
  assert.deepEqual(attrs.lithium_battery, [{
    packaging: [{ value: 'batteries_packed_with_equipment' }],
    weight: [{ value: 0.1, unit: 'grams' }],
    marketplace_id: MP,
  }]);
});

test('publicBattery: 容量(mAh)は capacityMah に入れる', () => {
  for (const unit of ['milliampere_hour', 'milliamp_hours']) {
    const r = bd.publicBattery(bd.parseCatalogBattery(ionCatalog({
      lithium_battery: [{ packaging: [{ value: 'batteries_contained_in_equipment' }], energy_content: [{ value: 350, unit }] }],
    })));
    assert.equal(r.capacityMah, 350, unit);
    assert.equal(r.energyWh, null, unit);
    assert.deepEqual(r.missing, [], unit);
  }
});

// --- batteryInput(アプリで入力した値で、カタログに無い項目を補う) ---

const FILLABLE = (names) => `Amazonに${names}が登録されていません。仕入れ内容を開いて入力してください。`;
const NOT_FILLABLE = (names) =>
  `Amazonに${names}が登録されていないため、アプリからFBA出品できません。セラーセントラルから出品してください。`;
const FULL_INPUT = { batteryCount: 3, ionCells: 2, energy: { value: 500, unit: 'milliampere_hour' } };
const NOTHING = { num_batteries: undefined, number_of_lithium_ion_cells: undefined,
  lithium_battery: [{ packaging: [{ value: 'batteries_contained_in_equipment' }] }] };

function decide(composition, override, batteryInput) {
  const details = bd.parseCatalogBattery(ionCatalog(override));
  const declared = { hazmat: 'none', batteries: 'required', batteriesIncluded: true, cellComposition: composition };
  if (batteryInput !== undefined) declared.batteryInput = batteryInput;
  return { details, result: bd.decideDeclaration(declared, { batteriesRequired: true, hazmat: null, details }) };
}

test('batteryInput: 項目ごとに、カタログに無いものだけ補う', () => {
  const cases = [
    [{ num_batteries: undefined }, { batteryCount: 3 }, 'numBatteries', [{ quantity: 3, type: 'lithium_ion' }]],
    [{ number_of_lithium_ion_cells: undefined }, { ionCells: 2 }, 'ionCells', 2],
    [{ number_of_lithium_ion_cells: [{ value: 0 }] }, { ionCells: 2 }, 'ionCells', 2],
    [{ lithium_battery: NOTHING.lithium_battery }, { energy: { value: 500, unit: 'milliampere_hour' } },
      'energyContent', { value: 500, unit: 'milliampere_hour' }],
  ];
  for (const [override, input, key, expected] of cases) {
    const { result } = decide('lithium_ion', override, input);
    assert.equal(result.ok, true, result.message);
    assert.deepEqual(result.declaration.details[key], expected, key);
  }
});

test('batteryInput: 電池の種類は材質から決める', () => {
  for (const [composition, type] of [['lithium_polymer', 'lithium_polymer'], ['lithium_phosphate', 'lithium_ion']]) {
    const { result } = decide(composition, {
      battery: [{ cell_composition: [{ value: composition }], weight: [{ value: 3, unit: 'grams' }] }],
      num_batteries: undefined,
    }, { batteryCount: 1 });
    assert.deepEqual(result.declaration.details.numBatteries, [{ quantity: 1, type }], composition);
  }
});

test('batteryInput: カタログにある項目は入力を無視し、元の details は書き換えない', () => {
  const full = decide('lithium_ion', {}, FULL_INPUT);
  assert.deepEqual(full.result.declaration.details, full.details);
  const empty = decide('lithium_ion', NOTHING, FULL_INPUT);
  assert.equal(empty.result.ok, true);
  assert.deepEqual(empty.details, bd.parseCatalogBattery(ionCatalog(NOTHING)));
});

test('batteryInput: 入力で解決できる不足は入力を促す文言', () => {
  assert.equal(
    decide('lithium_ion', NOTHING, {}).result.message,
    FILLABLE('「電池の種類と数」「リチウムイオン電池の数」「電力量」')
  );
  assert.equal(decide('lithium_ion', NOTHING, { batteryCount: 1, ionCells: 1 }).result.message, FILLABLE('「電力量」'));
});

test('batteryInput: 無い(null)ときは補わず今の文言', () => {
  for (const input of [undefined, null]) {
    assert.equal(
      decide('lithium_ion', NOTHING, input).result.message,
      NOT_FILLABLE('「電池の種類と数」「リチウムイオン電池の数」「電力量」')
    );
  }
});

test('batteryInput: 重量・包装方法・材質の不足は補わず今の文言', () => {
  const noWeight = decide('lithium_ion', {
    battery: [{ cell_composition: [{ value: 'lithium_ion' }] }], num_batteries: undefined,
  }, FULL_INPUT);
  assert.equal(noWeight.result.message, NOT_FILLABLE('「電池の重量」'));
  const noPackaging = decide('lithium_ion', { lithium_battery: [{}] }, {});
  assert.equal(noPackaging.result.message, NOT_FILLABLE('「電池の包装方法」「電力量」'));
  const noComposition = decide('lithium_ion', {
    ...NOTHING, battery: [{ weight: [{ value: 1, unit: 'grams' }] }],
  }, FULL_INPUT);
  assert.equal(
    noComposition.result.message,
    NOT_FILLABLE('「電池の材質」「電池の種類と数」「リチウムイオン電池の数」「電力量」')
  );
});

test('batteryInput: 金属系と系統不明の lithium は補わず今の文言', () => {
  for (const composition of ['lithium_metal', 'lithium']) {
    const { result } = decide(composition, {
      battery: [{ cell_composition: [{ value: composition }], weight: [{ value: 3, unit: 'grams' }] }],
      num_batteries: undefined,
      number_of_lithium_metal_cells: [{ value: 1 }],
      lithium_battery: [{
        packaging: [{ value: 'batteries_contained_in_equipment' }],
        energy_content: [{ value: 1, unit: 'watt_hours' }],
        weight: [{ value: 0.3, unit: 'grams' }],
      }],
    }, FULL_INPUT);
    assert.equal(result.message, NOT_FILLABLE('「電池の種類と数」'), composition);
  }
});

const HAZMAT_MESSAGE = '危険物に該当する商品はアプリからFBA出品できません。セラーセントラルから出品してください。';
const HAZMAT_UNKNOWN_MESSAGE =
  'Amazonの商品情報では、危険物に該当するか不明です。仕入れ内容を開いて、該当するかを選んでください。';

function decideHazmat(extra, hazmatUnknown, details = bd.parseCatalogBattery({})) {
  const declared = { hazmat: 'none', batteries: 'none', batteriesIncluded: false, ...extra };
  return bd.decideDeclaration(declared, { batteriesRequired: null, hazmat: 'applicable', hazmatUnknown, details });
}

test('hazmatUnknown: 不明は hazmatConfirmed が true のときだけ先へ進む', () => {
  assert.deepEqual(decideHazmat({ hazmatConfirmed: true }, true), { ok: true, declaration: { type: 'none' } });
  assert.deepEqual(decideHazmat({ hazmatConfirmed: false }, true), { ok: false, message: HAZMAT_UNKNOWN_MESSAGE });
  assert.deepEqual(decideHazmat({}, true), { ok: false, message: HAZMAT_MESSAGE });
});

test('hazmatUnknown: 不明でない該当と、申告が該当は、確認済みでも止まる', () => {
  assert.deepEqual(decideHazmat({ hazmatConfirmed: true }, false), { ok: false, message: HAZMAT_MESSAGE });
  assert.deepEqual(decideHazmat({ hazmat: 'applicable', hazmatConfirmed: true }, true), {
    ok: false,
    message: HAZMAT_MESSAGE,
  });
});

test('hazmatUnknown: 確認済みでも電池の判定は続く', () => {
  const details = bd.parseCatalogBattery({ productTypes: [{ productType: 'BATTERY' }] });
  assert.equal(decideHazmat({ hazmatConfirmed: true }, true, details).ok, false);
});
