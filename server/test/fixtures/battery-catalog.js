'use strict';

const MP = 'A1VC38T7YXB528';

// リチウムイオンの必須項目がそろったカタログ応答(余分な属性も混ぜる)。
function ionCatalog(overrides = {}, productType = 'HEADPHONES') {
  return {
    attributes: {
      batteries_required: [{ value: true, marketplace_id: MP }],
      batteries_included: [{ value: true, marketplace_id: MP }],
      battery: [
        {
          cell_composition: [{ value: 'lithium_ion' }],
          weight: [{ value: 4.5, unit: 'grams' }],
          average_life: [{ value: 6, unit: 'hours' }],
          charge_time: [{ value: 2, unit: 'hours' }],
          marketplace_id: MP,
        },
      ],
      num_batteries: [
        { quantity: 1, type: 'lithium_ion', marketplace_id: MP, extra: 'x' },
        { quantity: 0, type: 'aa', marketplace_id: MP },
        { quantity: 2, type: 'nonstandard_battery', marketplace_id: MP },
      ],
      number_of_lithium_ion_cells: [{ value: 1, marketplace_id: MP }],
      lithium_battery: [
        {
          packaging: [{ value: 'batteries_contained_in_equipment' }],
          energy_content: [{ value: 1.5, unit: 'watt_hours' }],
          voltage: [{ value: 3.7, unit: 'volts' }],
          marketplace_id: MP,
        },
      ],
      ...overrides,
    },
    productTypes: [{ productType }],
  };
}

function metalCatalog(overrides = {}) {
  return ionCatalog({
    battery: [{ cell_composition: [{ value: 'lithium_metal' }], weight: [{ value: 3, unit: 'grams' }] }],
    number_of_lithium_ion_cells: undefined,
    number_of_lithium_metal_cells: [{ value: 2 }],
    lithium_battery: [{ packaging: [{ value: 'batteries_packed_with_equipment' }], weight: [{ value: 0.1, unit: 'grams' }] }],
    ...overrides,
  });
}

module.exports = { ionCatalog, metalCatalog };
