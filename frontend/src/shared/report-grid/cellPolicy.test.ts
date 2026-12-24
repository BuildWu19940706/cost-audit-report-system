import test from 'node:test'
import assert from 'node:assert/strict'
import {
  buildBlockItemMap,
  buildEnumLookupMap,
  canEditCellByPolicy,
  formatCellDisplay,
  resolveCellPolicy
} from './cellPolicy.ts'
import type { GridBlockSchema, GridColumn } from './types.ts'

test('resolveCellPolicy 正确合成列级默认与单元格级覆盖、公式格与人工覆盖权限判定', () => {
  const block: GridBlockSchema = {
    tableType: 'DIMENSION',
    items: [
      {
        itemKey: 'IK_RATIO',
        itemCode: 'R01',
        cellConfig: {
          FK_VAL: {
            displayFormat: 'PERCENT',
            displayScale: 1,
            allowManualOverride: true
          }
        }
      },
      {
        itemKey: 'IK_SEC',
        itemCode: 'SEC_1',
        cellConfig: {
          FK_VAL: {
            kind: 'FIXED_TEXT',
            dataType: 'TEXT',
            readonly: true,
            defaultValue: '—'
          }
        }
      }
    ]
  }
  const codeField: GridColumn = {
    fieldKey: 'FK_CODE',
    fieldCode: 'itemCode',
    role: 'ITEM_CODE',
    dataType: 'TEXT'
  }
  const valField: GridColumn = {
    fieldKey: 'FK_VAL',
    fieldCode: 'val',
    dataType: 'NUMBER',
    defaultPurpose: 'RESULT',
    displayFormat: 'THOUSANDS',
    displayScale: 2
  }
  const itemMap = buildBlockItemMap(block)

  const codePolicy = resolveCellPolicy(block, { itemKey: 'IK_RATIO' }, codeField, itemMap)
  assert.equal(codePolicy.kind, 'FIXED_TEXT')
  assert.equal(codePolicy.readonly, true)

  // 公式结果列默认只读
  const normalResultPolicy = resolveCellPolicy(block, { itemKey: 'IK_OTHER' }, valField, itemMap)
  assert.equal(normalResultPolicy.kind, 'RESULT')
  assert.equal(normalResultPolicy.readonly, true)
  assert.equal(normalResultPolicy.allowManualOverride, false)
  assert.equal(normalResultPolicy.displayFormat, 'THOUSANDS')
  assert.equal(normalResultPolicy.displayScale, 2)

  // 单元格覆盖开启 allowManualOverride 后允许人工覆盖，并切换为百分比 1 位小数
  const ratioPolicy = resolveCellPolicy(block, { itemKey: 'IK_RATIO' }, valField, itemMap)
  assert.equal(ratioPolicy.readonly, false)
  assert.equal(ratioPolicy.allowManualOverride, true)
  assert.equal(ratioPolicy.displayFormat, 'PERCENT')
  assert.equal(ratioPolicy.displayScale, 1)

  // 分节行覆盖为只读固定文本默认值 "—"
  const secPolicy = resolveCellPolicy(block, { itemKey: 'IK_SEC' }, valField, itemMap)
  assert.equal(secPolicy.kind, 'FIXED_TEXT')
  assert.equal(secPolicy.readonly, true)
  assert.equal(secPolicy.defaultValue, '—')

  // 行级可编辑判定结合策略与 rowEditable 回调
  assert.equal(
    canEditCellByPolicy({
      editable: true,
      row: { itemKey: 'IK_RATIO' },
      field: valField,
      policy: ratioPolicy
    }),
    true
  )
  assert.equal(
    canEditCellByPolicy({
      editable: true,
      rowEditable: () => false,
      row: { itemKey: 'IK_RATIO' },
      field: valField,
      policy: ratioPolicy
    }),
    false
  )
  assert.equal(
    canEditCellByPolicy({
      editable: true,
      row: { itemKey: 'IK_OTHER' },
      field: valField,
      policy: normalResultPolicy
    }),
    false
  )
})

test('formatCellDisplay 经 formatDecimalString 无损展示 18 位大金额，并精确处理空值、0、百分比、布尔与枚举', () => {
  const thousandsPolicy = { dataType: 'NUMBER', displayFormat: 'THOUSANDS', displayScale: 2 } as const
  const percentPolicy = { dataType: 'NUMBER', displayFormat: 'PERCENT', displayScale: 2 } as const
  const plainZeroScalePolicy = { dataType: 'NUMBER', displayFormat: 'PLAIN', displayScale: 0 } as const

  // 18 位大金额零浮点精度损失（IEEE-754 double 会把末尾截成 .75/.80 等错误值）
  assert.equal(
    formatCellDisplay('1234567890123456.78', thousandsPolicy),
    '1,234,567,890,123,456.78'
  )
  assert.equal(
    formatCellDisplay('999999999999999999.99', thousandsPolicy),
    '999,999,999,999,999,999.99'
  )
  assert.equal(formatCellDisplay('0.123456789012345678', {
    dataType: 'NUMBER',
    displayFormat: 'PERCENT',
    displayScale: 16
  }), '12.3456789012345678%')

  // 空值与 0 严格区分
  assert.equal(formatCellDisplay(null, thousandsPolicy), '')
  assert.equal(formatCellDisplay(undefined, thousandsPolicy), '')
  assert.equal(formatCellDisplay('', thousandsPolicy), '')
  assert.equal(formatCellDisplay('0', thousandsPolicy), '0.00')
  assert.equal(formatCellDisplay(0, plainZeroScalePolicy), '0')
  assert.equal(formatCellDisplay('0.125', percentPolicy), '12.50%')

  // 布尔与枚举
  assert.equal(formatCellDisplay(true, { dataType: 'BOOLEAN' }), '是')
  assert.equal(formatCellDisplay('false', { dataType: 'BOOLEAN' }), '否')

  const enumMap = buildEnumLookupMap([
    {
      code: 'DICT_ASSET_TYPE',
      options: [
        { value: 'STATION', label: '压气站' },
        { value: 'PIPE', label: '输气管道' }
      ]
    }
  ])
  assert.equal(
    formatCellDisplay('STATION', { dataType: 'ENUM', enumCode: 'DICT_ASSET_TYPE' }, [], enumMap),
    '压气站'
  )
  assert.equal(
    formatCellDisplay('UNKNOWN', { dataType: 'ENUM', enumCode: 'DICT_ASSET_TYPE' }, [], enumMap),
    'UNKNOWN'
  )
})
