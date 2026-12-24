import test from 'node:test'
import assert from 'node:assert/strict'
import {
  splitHeaderPath,
  buildHeaderTree,
  collectLeafFields,
  parseClipboardMatrix
} from './headerTree.ts'
import { resolveCellPolicy, formatCellDisplay } from './cellPolicy.ts'

// 覆盖规则：M20 / M21 / AT26
test('splitHeaderPath and buildHeaderTree handle escaped slashes and never merge non-adjacent duplicate groups', () => {
  assert.deepEqual(splitHeaderPath('资产\\/设备/2025年/金额'), ['资产/设备', '2025年', '金额'])
  assert.deepEqual(splitHeaderPath([' 管输业务 ', '', ' 2024年 ']), ['管输业务', '2024年'])
  assert.deepEqual(splitHeaderPath(''), [])
  assert.deepEqual(splitHeaderPath(null), [])
  // CR-006 4.11：只认 / 为分隔符，> 与 | 视为普通字符，保持单层
  assert.deepEqual(splitHeaderPath('A>B'), ['A>B'])
  assert.deepEqual(splitHeaderPath('A|B'), ['A|B'])

  const fields = [
    { fieldKey: 'F1', fieldCode: 'rev1', fieldName: '收入', headerPath: '2023年/管输' },
    { fieldKey: 'F2', fieldCode: 'cost1', fieldName: '成本', headerPath: '2023年/管输' },
    { fieldKey: 'F3', fieldCode: 'other', fieldName: '其他', headerPath: '2024年' },
    // 不连续的同名顶级分组 2023年（AT26）：绝不能与前面的 2023年 合并
    { fieldKey: 'F4', fieldCode: 'rev2', fieldName: '调整收入', headerPath: '2023年/管输' }
  ]

  const tree = buildHeaderTree(fields)
  assert.equal(tree.length, 3)
  assert.equal(tree[0].label, '2023年')
  assert.equal(tree[0].children?.length, 1)
  assert.equal(tree[0].children?.[0].label, '管输')
  assert.equal(tree[0].children?.[0].children?.length, 2)
  assert.equal(tree[1].label, '2024年')
  assert.equal(tree[2].label, '2023年')
  assert.equal(tree[2].children?.[0].children?.length, 1)

  const leaves = collectLeafFields(tree)
  assert.deepEqual(leaves.map((f) => f.fieldKey), ['F1', 'F2', 'F3', 'F4'])
})

test('parseClipboardMatrix ignores single-cell paste and parses Excel quoted multiline/escaped cells', () => {
  // 单格文本应返回 null，不拦截原生输入框粘贴
  assert.equal(parseClipboardMatrix('12345.67'), null)
  assert.equal(parseClipboardMatrix('单格带末尾换行\r\n'), null)

  // 标准多行多列矩阵
  assert.deepEqual(
    parseClipboardMatrix('100\t200\r\n300\t400\r\n'),
    [['100', '200'], ['300', '400']]
  )

  // Excel 双引号包裹内嵌换行、制表符与转义双引号 ""
  const excelPayload = '"第一行\n第二行"\t"含""引号""和\t制表符"\r\n普通值\t0\r\n'
  assert.deepEqual(
    parseClipboardMatrix(excelPayload),
    [
      ['第一行\n第二行', '含"引号"和\t制表符'],
      ['普通值', '0']
    ]
  )
})

// 覆盖规则：M24 / M32 / R57 / R58 / AT44
test('resolveCellPolicy and formatCellDisplay honor cell-level overrides and display-vs-storage separation', () => {
  const block = {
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
  const codeField = { fieldKey: 'FK_CODE', fieldCode: 'itemCode', role: 'ITEM_CODE', dataType: 'TEXT' }
  const valField = { fieldKey: 'FK_VAL', fieldCode: 'val', dataType: 'NUMBER', defaultPurpose: 'RESULT', displayFormat: 'THOUSANDS', displayScale: 2 }

  // 固定项目列默认只读
  const codePolicy = resolveCellPolicy(block, { itemKey: 'IK_RATIO' }, codeField)
  assert.equal(codePolicy.kind, 'FIXED_TEXT')
  assert.equal(codePolicy.readonly, true)

  // 公式结果列默认只读，但在 IK_RATIO 行被单元格配置允许覆盖并切换为百分比 1 位小数（AT44）
  const normalResultPolicy = resolveCellPolicy(block, { itemKey: 'IK_OTHER' }, valField)
  assert.equal(normalResultPolicy.readonly, true)
  assert.equal(normalResultPolicy.displayFormat, 'THOUSANDS')

  const ratioPolicy = resolveCellPolicy(block, { itemKey: 'IK_RATIO' }, valField)
  assert.equal(ratioPolicy.readonly, false)
  assert.equal(ratioPolicy.allowManualOverride, true)
  assert.equal(ratioPolicy.displayFormat, 'PERCENT')
  assert.equal(ratioPolicy.displayScale, 1)

  // 分节行单元格覆盖为只读固定文本默认值 "—"
  const secPolicy = resolveCellPolicy(block, { itemKey: 'IK_SEC' }, valField)
  assert.equal(secPolicy.kind, 'FIXED_TEXT')
  assert.equal(secPolicy.readonly, true)
  assert.equal(secPolicy.defaultValue, '—')

  // 显示格式化（空值、百分比、千分位、0、布尔、枚举）
  assert.equal(formatCellDisplay(null, ratioPolicy), '')
  assert.equal(formatCellDisplay('', ratioPolicy), '')
  assert.equal(formatCellDisplay(0.125, ratioPolicy), '12.5%')
  assert.equal(formatCellDisplay(12345.6, normalResultPolicy), '12,345.60')
  assert.equal(formatCellDisplay(0, { dataType: 'NUMBER', displayFormat: 'PLAIN', displayScale: 2 }), '0.00')
  assert.equal(formatCellDisplay(true, { dataType: 'BOOLEAN' }), '是')
  assert.equal(formatCellDisplay(false, { dataType: 'BOOLEAN' }), '否')

  const enumMap = new Map([
    ['DICT_ASSET_TYPE', { labelsByValue: new Map([['STATION', '压气站']]) }]
  ])
  assert.equal(formatCellDisplay('STATION', { dataType: 'ENUM', enumCode: 'DICT_ASSET_TYPE' }, [], enumMap), '压气站')
  assert.equal(formatCellDisplay('UNKNOWN', { dataType: 'ENUM', enumCode: 'DICT_ASSET_TYPE' }, [], enumMap), 'UNKNOWN')
})
