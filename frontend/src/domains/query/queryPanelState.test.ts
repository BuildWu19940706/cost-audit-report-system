import test from 'node:test'
import assert from 'node:assert/strict'
import {
  computeQueryTableMaxHeight,
  countQueryActiveFilters,
  isQueryFiltersDirty,
  normalizeQueryFilters,
  resolveQueryCompIds,
  resolveQueryResetAction
} from './queryPanelState.ts'

test('resolveQueryCompIds 在单选块仅发主单位，多选块透传已选单位', () => {
  assert.deepEqual(resolveQueryCompIds(false, ['C1', 'C2'], 'C1'), ['C1'])
  assert.deepEqual(resolveQueryCompIds(true, ['C1', 'C2'], 'C1'), ['C1', 'C2'])
  assert.deepEqual(resolveQueryCompIds(true, [], 'C1'), ['C1'])
})

test('筛选草稿与生效态及重置策略与填报工作台一致', () => {
  const draft = { name: '天然气', empty: '   ' }
  const normalized = normalizeQueryFilters(draft)
  assert.deepEqual(normalized, { name: '天然气' })
  assert.equal(countQueryActiveFilters({}), 0)
  assert.equal(countQueryActiveFilters(normalized), 1)
  assert.equal(isQueryFiltersDirty(draft, {}), true)
  assert.equal(isQueryFiltersDirty(draft, normalized), false)
  assert.equal(resolveQueryResetAction({}), 'clearDraft')
  assert.equal(resolveQueryResetAction(normalized), 'reload')
})

test('computeQueryTableMaxHeight 按可视区块动态计算并保留 320px 兜底', () => {
  assert.equal(
    computeQueryTableMaxHeight({
      hasTabs: true,
      hasFixedParams: false,
      hasMultiOrgAlert: false,
      hasVisibleFilters: false
    }),
    'max(320px, calc(100vh - 380px))'
  )
  assert.equal(
    computeQueryTableMaxHeight({
      hasTabs: true,
      hasFixedParams: true,
      hasMultiOrgAlert: true,
      hasVisibleFilters: true
    }),
    'max(320px, calc(100vh - 532px))'
  )
})
