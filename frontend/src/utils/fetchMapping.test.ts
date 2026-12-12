import test from 'node:test'
import assert from 'node:assert/strict'
import {
  buildSameNameMappings,
  collectMappingIssues,
  removeInvalidMappings,
  repairSourceFieldsByName,
  resolveContractFields,
  sourceFieldIssue,
  unmappedContractFields,
  usedSourceFields
} from './fetchMapping.ts'

test('resolveContractFields parses object/JSON contracts and normalizes entries', () => {
  assert.deepEqual(
    resolveContractFields({ returnFields: ['itemCode', ' itemName ', '', null, 42, 'itemCode'] }),
    ['itemCode', 'itemName', '42']
  )
  assert.deepEqual(
    resolveContractFields('{"returnFields":["contractNo","revenueAmt"]}'),
    ['contractNo', 'revenueAmt']
  )
  // 非法 JSON、缺失 returnFields、非数组均返回空清单（调用方降级为手填）
  assert.deepEqual(resolveContractFields('{bad json'), [])
  assert.deepEqual(resolveContractFields({ params: ['year'] }), [])
  assert.deepEqual(resolveContractFields({ returnFields: 'itemCode' }), [])
  assert.deepEqual(resolveContractFields(null), [])
  assert.deepEqual(resolveContractFields(undefined), [])
})

test('sourceFieldIssue treats blank source as EMPTY only for rows with a target', () => {
  const contract = ['itemCode', 'val2025']
  assert.equal(sourceFieldIssue({ sourceField: '', targetField: 'val2025' }, contract), 'EMPTY')
  assert.equal(sourceFieldIssue({ sourceField: '  ', targetField: 'val2025' }, contract), 'EMPTY')
  // 连目标都没选的新空行不算问题
  assert.equal(sourceFieldIssue({ sourceField: '', targetField: '' }, contract), null)
  assert.equal(sourceFieldIssue({ sourceField: 'val2025', targetField: 'val2025' }, contract), null)
  // 大小写与后端 Map 取值一致，属于不同键
  assert.equal(sourceFieldIssue({ sourceField: 'VAL2025', targetField: 'val2025' }, contract), 'NOT_IN_CONTRACT')
  // 契约缺失时不做契约判定
  assert.equal(sourceFieldIssue({ sourceField: 'legacyKey', targetField: 'val2025' }, []), null)
  assert.equal(sourceFieldIssue(null, contract), null)
})

test('usedSourceFields and unmappedContractFields keep declaration order and ignore blanks', () => {
  const mappings = [
    { sourceField: 'itemCode', targetField: 'itemCode' },
    { sourceField: ' itemCode ', targetField: 'val2025' },
    { sourceField: '', targetField: 'remark' },
    { sourceField: 'val2024', targetField: 'val2024' }
  ]
  assert.deepEqual(usedSourceFields(mappings), ['itemCode', 'val2024'])
  assert.deepEqual(
    unmappedContractFields(mappings, ['itemCode', 'itemName', 'val2024', 'val2025', 'remark']),
    ['itemName', 'val2025', 'remark']
  )
})

test('buildSameNameMappings only fills missing same-name fields and is idempotent', () => {
  const contract = ['itemCode', 'itemName', 'val2025', 'remark']
  const fieldCodes = ['itemCode', 'itemName', 'val2025', 'valTotal']
  const first = buildSameNameMappings(contract, fieldCodes, [])
  assert.deepEqual(first, [
    { sourceField: 'itemCode', targetField: 'itemCode', unitMultiplier: '' },
    { sourceField: 'itemName', targetField: 'itemName', unitMultiplier: '' },
    { sourceField: 'val2025', targetField: 'val2025', unitMultiplier: '' }
  ])
  // 已配置的 itemName 不再补；不存在的同名字段（valTotal/remark）不凭空生成
  const second = buildSameNameMappings(contract, fieldCodes, ['itemCode', 'itemName'])
  assert.deepEqual(second, [{ sourceField: 'val2025', targetField: 'val2025', unitMultiplier: '' }])
  // 重复点击：把已补的行计入后不再新增
  const usedAfter = ['itemCode', 'itemName', 'val2025']
  assert.deepEqual(buildSameNameMappings(contract, fieldCodes, usedAfter), [])
  assert.deepEqual(buildSameNameMappings([], fieldCodes, []), [])
})

test('repairSourceFieldsByName rewrites invalid rows to same-name targets without mutating input', () => {
  const contract = ['itemCode', 'val2025', 'remark']
  const mappings = [
    { sourceField: 'val25', targetField: 'val2025' },
    { sourceField: 'legacy', targetField: 'itemName' },
    { sourceField: 'remark', targetField: 'remark', unitMultiplier: '1' }
  ]
  const result = repairSourceFieldsByName(mappings, contract)
  assert.equal(result.repaired, 1)
  assert.equal(result.mappings[0].sourceField, 'val2025')
  // 目标字段本身不在契约内时保持原样，交由“移除失效行”处理
  assert.equal(result.mappings[1].sourceField, 'legacy')
  assert.equal(result.mappings[2].unitMultiplier, '1')
  // 原数组不被修改
  assert.equal(mappings[0].sourceField, 'val25')
})

test('removeInvalidMappings drops empty and non-contract rows but keeps valid ones', () => {
  const contract = ['itemCode', 'val2025']
  const mappings = [
    { sourceField: '', targetField: 'remark' },
    { sourceField: 'val2025', targetField: 'val2025' },
    { sourceField: 'vat', targetField: 'taxRate' },
    { sourceField: '', targetField: '' }
  ]
  assert.deepEqual(removeInvalidMappings(mappings, contract), [{ sourceField: 'val2025', targetField: 'val2025' }])
  // 契约缺失时只移除空来源
  assert.deepEqual(removeInvalidMappings(mappings, []), [
    { sourceField: 'val2025', targetField: 'val2025' },
    { sourceField: 'vat', targetField: 'taxRate' }
  ])
})

test('collectMappingIssues scans all blocks and plans with resource contract lookup', () => {
  const resources = [
    { resourceGid: 8201, contract: { returnFields: ['itemCode', 'val2025'] } },
    { resourceGid: 8204, contract: '{"returnFields":["itemCode","totalAmount"]}' },
    // 未登记契约的接口不应产生 NOT_IN_CONTRACT
    { resourceGid: 8209, contract: null }
  ]
  const blocks = [
    {
      blockKey: 'BLK_SUMMARY',
      blockName: '成本汇总维度块',
      fetchPlans: [
        {
          planKey: 'FP_A',
          planName: '正式口径',
          resourceGid: 8201,
          mappings: [
            { sourceField: 'val2025', targetField: 'val2025' },
            { sourceField: 'val25', targetField: 'val2025' },
            { sourceField: '', targetField: 'remark' },
            { sourceField: '', targetField: '' }
          ]
        },
        { planKey: 'FP_EMPTY', planName: '无映射规则', resourceGid: 8201, mappings: [] }
      ]
    },
    {
      blockKey: 'BLK_DETAIL',
      blockName: '合同明细块',
      fetchPlans: [
        {
          planKey: 'FP_B',
          planName: '内部统计',
          resourceGid: '8204',
          mappings: [{ sourceField: 'amount', targetField: 'totalAmount' }]
        }
      ]
    },
    {
      blockKey: 'BLK_FREE',
      fetchPlans: [{ planKey: 'FP_C', planName: '无契约', resourceGid: 8209, mappings: [{ sourceField: 'anything', targetField: 'x' }] }]
    }
  ]

  const issues = collectMappingIssues(blocks, resources)
  assert.equal(issues.length, 3)
  assert.deepEqual(
    issues.map((i) => [i.blockKey, i.planKey, i.sourceField, i.targetField, i.type]),
    [
      ['BLK_SUMMARY', 'FP_A', 'val25', 'val2025', 'NOT_IN_CONTRACT'],
      ['BLK_SUMMARY', 'FP_A', '', 'remark', 'EMPTY'],
      ['BLK_DETAIL', 'FP_B', 'amount', 'totalAmount', 'NOT_IN_CONTRACT']
    ]
  )
  // 未登记契约的块不误报
  assert.equal(issues.some((i) => i.blockKey === 'BLK_FREE'), false)
  // 空入参安全
  assert.deepEqual(collectMappingIssues([], []), [])
  assert.deepEqual(collectMappingIssues([{ fetchPlans: [{ planKey: 'X' }] }], []), [])
})
