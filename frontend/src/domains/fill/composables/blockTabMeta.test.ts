import test from 'node:test'
import assert from 'node:assert/strict'
import { ref } from 'vue'
import { buildBlockTabs, createBlockTabGuard } from './blockTabMeta.ts'
import { useWorkspaceContext } from './useWorkspaceContext.ts'

const blocks = [
  { blockKey: 'B', blockName: '费用明细', tableType: 'DETAIL' },
  { blockKey: 'A', blockName: '资产', tableType: 'DIMENSION' },
  { blockKey: 'Q', blockName: '实时查询', tableType: 'QUERY' }
]

// @feature fill-workspace @rule AT71
test('AT71 保留绑定顺序，单块也展示，合看仍取主单位行数，查询块隐藏行数', () => {
  const detail = {
    template: { blocks },
    activeBlockKey: 'A',
    blockRowCounts: { B: 12, Q: 0 },
    data: { total: 60 }
  }
  const tabs = buildBlockTabs(detail, true)
  assert.deepEqual(tabs.map(t => [t.blockKey, t.rowCount, t.dirty]), [
    ['B', 12, false], ['A', 0, true], ['Q', null, false]
  ])
  const single = buildBlockTabs({ ...detail, template: { blocks: [blocks[1]] } }, false)
  assert.equal(single.length, 1)
  assert.equal(single[0].dirty, false)
  assert.deepEqual(buildBlockTabs({ ...detail, template: { blocks: [] } }, true), [])
})

test('AT71 不完整与待更新可并存，阻断和警告按块计数，整表问题不分摊', () => {
  const [b, a, q] = buildBlockTabs({
    template: { blocks },
    activeBlockKey: 'A',
    blockStates: {
      B: { completeness: 'INCOMPLETE', dependencyStale: true },
      A: { completeness: 'COMPLETE', dependencyStale: false }
    }
  }, false, [
    { blockKey: 'B', severity: 'BLOCKING', message: '必填' },
    { blockKey: 'B', severity: ' error ', message: '错误' },
    { blockKey: 'B', severity: 'WARNING', message: '警告' },
    { blockKey: 'A', severity: 'WARN', message: '警告' },
    { severity: 'ERROR', message: '整表问题' },
    { blockKey: '', severity: 'WARNING', message: '整表提醒' }
  ])
  assert.deepEqual([b.incomplete, b.stale, a.incomplete, a.stale], [true, true, false, false])
  assert.deepEqual(b.issues, { blocking: 2, warnings: 1 })
  assert.deepEqual(a.issues, { blocking: 0, warnings: 1 })
  assert.equal(q.issues, undefined)
})

function setupGuard() {
  const activeBlockKey = ref('A')
  const dirty = ref(true)
  const busy = ref(false)
  const context = useWorkspaceContext({ blockKey: 'A' })
  const calls: string[] = []
  let confirm!: (accepted: boolean) => void
  const guard = createBlockTabGuard({
    activeBlockKey, busy, dirty, context,
    confirmLeave: () => {
      calls.push('确认')
      return new Promise<boolean>(resolve => { confirm = resolve })
    },
    select: async key => {
      calls.push(key)
      busy.value = true
      context.updateContext({ blockKey: key })
      activeBlockKey.value = key
      // 模拟 el-tabs 监听外部 modelValue，在请求尚未结束时再次触发 beforeLeave。
      assert.equal(await guard(key), true)
      busy.value = false
      return true
    }
  })
  return { guard, activeBlockKey, dirty, busy, context, calls, answer: (ok: boolean) => confirm(ok) }
}

test('AT71 同块不重载，忙时拦截点击，校验定位回写时直接同步高亮', async () => {
  const s = setupGuard()
  assert.equal(await s.guard('A'), true)
  s.busy.value = true
  assert.equal(await s.guard('B'), false)
  s.activeBlockKey.value = 'B'
  assert.equal(await s.guard('B'), true)
  assert.deepEqual(s.calls, [])
})

test('AT71 取消切块保留草稿与高亮，确认期间连点只弹一次', async () => {
  const s = setupGuard()
  const first = s.guard('B')
  assert.equal(await s.guard('Q'), false)
  s.answer(false)
  assert.equal(await first, false)
  assert.equal(s.activeBlockKey.value, 'A')
  assert.equal(s.dirty.value, true)
  assert.deepEqual(s.calls, ['确认'])
})

test('AT71 确认后仅加载一次，由外部模型同步高亮，干净草稿直接切块', async () => {
  const s = setupGuard()
  const first = s.guard('B')
  s.answer(true)
  assert.equal(await first, false)
  assert.equal(s.activeBlockKey.value, 'B')
  s.dirty.value = false
  await s.guard('A')
  assert.equal(s.activeBlockKey.value, 'A')
  assert.deepEqual(s.calls, ['确认', 'B', 'A'])
})

test('AT71 确认期间切换工作台或进入忙碌状态，晚到的确认不再触发请求', async () => {
  for (const changeContext of [true, false]) {
    const s = setupGuard()
    const first = s.guard('B')
    if (changeContext) s.context.updateContext({ periodKey: '2025' })
    else s.busy.value = true
    s.answer(true)
    assert.equal(await first, false)
    assert.deepEqual(s.calls, ['确认'])
  }
})
