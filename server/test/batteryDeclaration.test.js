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
