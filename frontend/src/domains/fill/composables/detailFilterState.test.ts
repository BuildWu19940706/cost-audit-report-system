import test from 'node:test'
import assert from 'node:assert/strict'
import { filtersDirty, hasAppliedFilters, normalizeFilters, resolveFilterAction } from './detailFilterState.ts'

// @feature fill-workspace @rule AT91
test('输入仅暂存，规范化忽略空值、空白和键顺序，保留零及精确值空格', () => {
  const draft = { name: ' A ', min: '0', max: '  ', type: undefined, code: null }
  const applied = { min: '0', name: ' A ' }
  assert.deepEqual(normalizeFilters(draft), applied)
  assert.equal(hasAppliedFilters({ max: ' ', type: null }), false)
  assert.equal(hasAppliedFilters({ min: '0' }), true)
  assert.equal(filtersDirty(draft, applied), false)
  draft.name = 'A'
  assert.equal(filtersDirty(draft, applied), true)
  assert.equal(applied.name, ' A ')
  assert.equal(filtersDirty({}, applied), true)
})

test('查询先确认，取消保留原状，放弃修改后应用独立快照，空条件也刷新', async () => {
  const draft = { name: '新值', min: '' }
  const applied = { name: '原值' }
  let prompts = 0
  const guard = async () => ++prompts > 1
  assert.deepEqual(await resolveFilterAction('query', draft, applied, guard), { kind: 'cancel' })
  assert.deepEqual(applied, { name: '原值' })
  assert.deepEqual(draft, { name: '新值', min: '' })
  const result = await resolveFilterAction('query', draft, applied, guard)
  assert.equal(result.kind, 'reload')
  assert.equal(filtersDirty(draft, result.filters), false)
  draft.name = '继续编辑'
  assert.deepEqual(result.filters, { name: '新值' })
  assert.equal(filtersDirty(draft, result.filters), true)
  assert.deepEqual(await resolveFilterAction('query', {}, {}, guard), { kind: 'reload', filters: {} })
  assert.equal(prompts, 3)
})

test('重置仅有草稿时跳过未保存守卫与重载，有生效条件时先确认再清空', async () => {
  const draft = { name: '编辑中' }
  const applied = { name: '原值' }
  let prompts = 0
  const guard = async () => ++prompts > 1
  assert.deepEqual(await resolveFilterAction('reset', draft, {}, guard), { kind: 'clearDraft' })
  assert.equal(prompts, 0)
  assert.deepEqual(await resolveFilterAction('reset', draft, applied, guard), { kind: 'cancel' })
  assert.equal(draft.name, '编辑中')
  assert.equal(applied.name, '原值')
  assert.deepEqual(await resolveFilterAction('reset', draft, applied, guard), { kind: 'reload', filters: {} })
  assert.equal(prompts, 2)
})
