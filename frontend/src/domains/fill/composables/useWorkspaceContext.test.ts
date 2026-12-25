import test from 'node:test'
import assert from 'node:assert/strict'
import { buildWorkspaceKey, useWorkspaceContext } from './useWorkspaceContext.ts'
import { isAsyncJobForContext } from './useFetchExecution.ts'

function deferred<T>() {
  let resolve!: (value: T) => void
  let reject!: (reason?: unknown) => void
  const promise = new Promise<T>((res, rej) => {
    resolve = res
    reject = rej
  })
  return { promise, resolve, reject }
}

test('G7 buildWorkspaceKey: 聚合实例+版本+块+期间+排序去重单位集', () => {
  const k1 = buildWorkspaceKey({
    relUnitGid: '1000000000000000001',
    tmplVersionGid: '2001',
    blockKey: 'BLK_A',
    periodKey: 'YEAR:2024',
    compIds: ['C003', 'C001', 'C002', 'C001']
  })
  const k2 = buildWorkspaceKey({
    relUnitGid: '1000000000000000001',
    tmplVersionGid: '2001',
    blockKey: 'BLK_A',
    periodKey: 'YEAR:2024',
    compIds: ['C001', 'C002', 'C003']
  })
  const k3 = buildWorkspaceKey({
    relUnitGid: '1000000000000000001',
    tmplVersionGid: '2001',
    blockKey: 'BLK_A',
    periodKey: 'YEAR:2025',
    compIds: ['C001', 'C002', 'C003']
  })

  assert.equal(k1, k2)
  assert.notEqual(k1, k3)
  assert.ok(k1.includes('1000000000000000001'))
  assert.ok(k1.includes('2001'))
  assert.ok(k1.includes('BLK_A'))
  assert.ok(k1.includes('YEAR:2024'))
  assert.ok(k1.endsWith('C001,C002,C003'))
})

test('G7 慢请求防串页: 切换到新期间后旧期间慢响应晚到必须被 WorkspaceKey 代次丢弃', async () => {
  const ctx = useWorkspaceContext({
    relUnitGid: '101',
    tmplVersionGid: '501',
    blockKey: 'BLK_1',
    periodKey: 'YEAR:2023',
    compIds: ['C001']
  })

  const slow2023 = deferred<{ periodKey: string; rows: string[] }>()
  const fast2024 = deferred<{ periodKey: string; rows: string[] }>()
  let activeData: { periodKey: string; rows: string[] } = { periodKey: 'INIT', rows: [] }

  // 1. 发起 2023 年慢请求
  const req2023 = ctx.runGuarded(
    () => slow2023.promise,
    (data) => {
      activeData = data
    }
  )

  // 2. 用户快速切换至 2024 年并发起新请求
  ctx.updateContext({ periodKey: 'YEAR:2024' })
  const req2024 = ctx.runGuarded(
    () => fast2024.promise,
    (data) => {
      activeData = data
    }
  )

  // 3. 2024 快响应先到达并应用
  fast2024.resolve({ periodKey: 'YEAR:2024', rows: ['R_2024'] })
  const res2024 = await req2024
  assert.equal(res2024.applied, true)
  assert.deepEqual(activeData, { periodKey: 'YEAR:2024', rows: ['R_2024'] })

  // 4. 2023 慢响应晚到，必须被丢弃，绝不污染 2024 数据
  slow2023.resolve({ periodKey: 'YEAR:2023', rows: ['R_2023_STALE'] })
  const res2023 = await req2023
  assert.equal(res2023.applied, false)
  assert.deepEqual(activeData, { periodKey: 'YEAR:2024', rows: ['R_2024'] })
})

test('G7 切换数据块、单位集或销毁上下文均使旧请求代次失效', async () => {
  const ctx = useWorkspaceContext({
    relUnitGid: '101',
    tmplVersionGid: '501',
    blockKey: 'BLK_A',
    periodKey: 'YEAR:2025',
    compIds: ['C001']
  })

  const blockA = deferred<string>()
  let applied = 'NONE'
  const pA = ctx.runGuarded(
    () => blockA.promise,
    (v) => {
      applied = v
    }
  )

  // 切换数据块
  ctx.updateContext({ blockKey: 'BLK_B' })
  blockA.resolve('STALE_BLOCK_A')
  assert.equal((await pA).applied, false)
  assert.equal(applied, 'NONE')

  // 切换多单位集合
  const singleOrg = deferred<string>()
  const pSingle = ctx.runGuarded(
    () => singleOrg.promise,
    (v) => {
      applied = v
    }
  )
  ctx.updateContext({ compIds: ['C001', 'C002'] })
  singleOrg.resolve('STALE_SINGLE_ORG')
  assert.equal((await pSingle).applied, false)
  assert.equal(applied, 'NONE')

  // 销毁后在途请求丢弃
  const inflight = deferred<string>()
  const pDisposed = ctx.runGuarded(
    () => inflight.promise,
    (v) => {
      applied = v
    }
  )
  ctx.dispose()
  inflight.resolve('AFTER_UNMOUNT')
  assert.equal((await pDisposed).applied, false)
  assert.equal(applied, 'NONE')
})

test('D-07: 异步取数作业仅归属发起上下文，切单位/切块后不展示且弹窗复位后清空', () => {
  const ctx = useWorkspaceContext({
    relUnitGid: '101',
    tmplVersionGid: '501',
    blockKey: 'BLK_A',
    periodKey: 'YEAR:2025',
    compIds: ['C001']
  })

  // 1. 初始无异步作业
  let originKey: string | null = null
  assert.equal(isAsyncJobForContext(originKey, ctx.getWorkspaceKey()), false)

  // 2. 在上下文 A 启动异步作业
  originKey = ctx.getWorkspaceKey()
  assert.equal(isAsyncJobForContext(originKey, ctx.getWorkspaceKey()), true)

  // 3. 切至单位 B 或块 B 后，不展示原上下文的异步进度条
  ctx.updateContext({ relUnitGid: '102', blockKey: 'BLK_B' })
  assert.equal(isAsyncJobForContext(originKey, ctx.getWorkspaceKey()), false)

  // 4. 切回上下文 A 时恢复匹配
  ctx.updateContext({ relUnitGid: '101', blockKey: 'BLK_A' })
  assert.equal(isAsyncJobForContext(originKey, ctx.getWorkspaceKey()), true)

  // 5. 作业终态后再次打开取数弹窗触发 resetJobPoller，originKey 归零
  originKey = null
  assert.equal(isAsyncJobForContext(originKey, ctx.getWorkspaceKey()), false)
})
