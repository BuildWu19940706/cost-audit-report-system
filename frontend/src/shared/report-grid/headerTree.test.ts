import test from 'node:test'
import assert from 'node:assert/strict'
import {
  splitHeaderPath,
  buildHeaderTree,
  collectLeafFields,
  parseClipboardMatrix
} from './headerTree.ts'
import type { GridColumn } from './types.ts'

test('splitHeaderPath 正确处理转义斜杠、数组入参、空值与非分隔符字符', () => {
  assert.deepEqual(splitHeaderPath('资产\\/设备/2025年/金额'), ['资产/设备', '2025年', '金额'])
  assert.deepEqual(splitHeaderPath([' 管输业务 ', '', ' 2024年 ']), ['管输业务', '2024年'])
  assert.deepEqual(splitHeaderPath(''), [])
  assert.deepEqual(splitHeaderPath(null), [])
  assert.deepEqual(splitHeaderPath(undefined), [])
  assert.deepEqual(splitHeaderPath('A>B'), ['A>B'])
  assert.deepEqual(splitHeaderPath('A|B'), ['A|B'])
})

test('buildHeaderTree 仅合并相邻同名分组，绝不误合并非相邻同名分组，collectLeafFields 保持列序', () => {
  const fields: GridColumn[] = [
    { fieldKey: 'F1', fieldCode: 'rev1', fieldName: '收入', headerPath: '2023年/管输' },
    { fieldKey: 'F2', fieldCode: 'cost1', fieldName: '成本', headerPath: '2023年/管输' },
    { fieldKey: 'F3', fieldCode: 'other', fieldName: '其他', headerPath: '2024年' },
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
  assert.deepEqual(
    leaves.map((f) => f.fieldKey),
    ['F1', 'F2', 'F3', 'F4']
  )
})

test('parseClipboardMatrix 放行单格粘贴，并准确解析 Excel 带引号多行与转义双引号 TSV 矩阵', () => {
  assert.equal(parseClipboardMatrix(''), null)
  assert.equal(parseClipboardMatrix('12345.67'), null)
  assert.equal(parseClipboardMatrix('单格带末尾换行\r\n'), null)

  assert.deepEqual(parseClipboardMatrix('100\t200\r\n300\t400\r\n'), [
    ['100', '200'],
    ['300', '400']
  ])

  const excelPayload = '"第一行\n第二行"\t"含""引号""和\t制表符"\r\n普通值\t0\r\n'
  assert.deepEqual(parseClipboardMatrix(excelPayload), [
    ['第一行\n第二行', '含"引号"和\t制表符'],
    ['普通值', '0']
  ])

  // 单行多列与多行单列均应识别为矩阵
  assert.deepEqual(parseClipboardMatrix('A\tB\tC'), [['A', 'B', 'C']])
  assert.deepEqual(parseClipboardMatrix('10\n20\n30'), [['10'], ['20'], ['30']])
})
