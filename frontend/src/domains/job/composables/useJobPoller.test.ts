import test from 'node:test'
import assert from 'node:assert/strict'
import { effectScope } from 'vue'
import type { AsyncJobRecord } from '../types.ts'
import { useJobPoller } from './useJobPoller.ts'

interface ScheduledTimer {
  id: number
  fn: () => void
  delay: number
  cleared: boolean
}

function createFakeTimers() {
  let seq = 0
  const timers: ScheduledTimer[] = []
  return {
    timers,
    setTimer(fn: () => void, delay: number): ReturnType<typeof setTimeout> {
      const entry: ScheduledTimer = { id: ++seq, fn, delay, cleared: false }
      timers.push(entry)
      return entry.id as unknown as ReturnType<typeof setTimeout>
    },
    clearTimer(handle: ReturnType<typeof setTimeout>): void {
      const id = handle as unknown as number
      const found = timers.find((t) => t.id === id)
      if (found) found.cleared = true
    },
    activeTimers(): ScheduledTimer[] {
      return timers.filter((t) => !t.cleared)
    },
    async flushNext(): Promise<void> {
      const next = timers.find((t) => !t.cleared)
      if (!next) return
      next.cleared = true
      next.fn()
      await Promise.resolve()
      await Promise.resolve()
    }
  }
}

test('G3 useJobPoller: 轮询至 COMPLETED 且 WorkspaceKey 未变时触发刷新回调', async () => {
  const fake = createFakeTimers()
  const responses: AsyncJobRecord[] = [
    { jobGid: '9001', jobType: 'FETCH_COMMIT', jobState: 'PENDING', totalRows: 5001, processedRows: 0, progressPct: 0 },
    { jobGid: '9001', jobType: 'FETCH_COMMIT', jobState: 'RUNNING', totalRows: 5001, processedRows: 2500, progressPct: 50 },
    { jobGid: '9001', jobType: 'FETCH_COMMIT', jobState: 'COMPLETED', totalRows: 5001, processedRows: 5001, progressPct: 100 }
  ]
  let fetchCount = 0
  const completedJobs: AsyncJobRecord[] = []
  const currentKey = '101::10::BLK_DTL::YEAR:2025::C001'

  const poller = useJobPoller({
    fetchJob: async () => responses[fetchCount++] ?? responses[responses.length - 1],
    setTimer: fake.setTimer,
    clearTimer: fake.clearTimer
  })

  await poller.start({
    jobGid: '9001',
    workspaceKey: currentKey,
    getCurrentWorkspaceKey: () => currentKey,
    intervalMs: 100,
    onCompleted: (job) => {
      completedJobs.push(job)
    }
  })

  assert.equal(poller.status.value, 'POLLING')
  assert.equal(poller.job.value?.progressPct, 0)

  await fake.flushNext()
  assert.equal(poller.status.value, 'POLLING')
  assert.equal(poller.job.value?.progressPct, 50)

  await fake.flushNext()
  assert.equal(poller.status.value, 'COMPLETED')
  assert.equal(poller.job.value?.progressPct, 100)
  assert.equal(poller.suppressed.value, false)
  assert.equal(completedJobs.length, 1)
  assert.equal(completedJobs[0].jobGid, '9001')
  assert.equal(fake.activeTimers().length, 0)
})

test('G3 useJobPoller: WorkspaceKey 在终态前变化时抑制过期刷新回调', async () => {
  const fake = createFakeTimers()
  const responses: AsyncJobRecord[] = [
    { jobGid: '9002', jobType: 'FETCH_COMMIT', jobState: 'RUNNING', totalRows: 6000, processedRows: 3000, progressPct: 50 },
    { jobGid: '9002', jobType: 'FETCH_COMMIT', jobState: 'COMPLETED', totalRows: 6000, processedRows: 6000, progressPct: 100 }
  ]
  let fetchCount = 0
  let currentKey = '101::10::BLK_DTL::YEAR:2024::C001'
  let refreshCalled = 0
  let suppressedCalled = 0

  const poller = useJobPoller({
    fetchJob: async () => responses[fetchCount++] ?? responses[responses.length - 1],
    setTimer: fake.setTimer,
    clearTimer: fake.clearTimer
  })

  await poller.start({
    jobGid: '9002',
    workspaceKey: currentKey,
    getCurrentWorkspaceKey: () => currentKey,
    intervalMs: 100,
    onCompleted: () => {
      refreshCalled++
    },
    onSuppressed: () => {
      suppressedCalled++
    }
  })

  // 用户在作业完成前切换了期间
  currentKey = '101::10::BLK_DTL::YEAR:2025::C001'

  await fake.flushNext()
  assert.equal(poller.status.value, 'COMPLETED')
  assert.equal(poller.suppressed.value, true)
  assert.equal(refreshCalled, 0, 'WorkspaceKey 已变化时严禁触发旧上下文刷新回调')
  assert.equal(suppressedCalled, 1)
  assert.equal(fake.activeTimers().length, 0)
})

test('G3 useJobPoller: 作业 FAILED 时停止轮询并暴露清晰错误状态', async () => {
  const fake = createFakeTimers()
  let failedMsg = ''

  const poller = useJobPoller({
    fetchJob: async () => ({
      jobGid: '9003',
      jobType: 'FETCH_COMMIT',
      jobState: 'FAILED',
      totalRows: 5500,
      processedRows: 1000,
      progressPct: 18,
      errorMessage: '外部接口契约字段缺失'
    }),
    setTimer: fake.setTimer,
    clearTimer: fake.clearTimer
  })

  await poller.start({
    jobGid: '9003',
    workspaceKey: '101::10::BLK_DTL::YEAR:2025::C001',
    getCurrentWorkspaceKey: () => '101::10::BLK_DTL::YEAR:2025::C001',
    onFailed: (_job, message) => {
      failedMsg = message
    }
  })

  assert.equal(poller.status.value, 'FAILED')
  assert.equal(poller.errorMessage.value, '外部接口契约字段缺失')
  assert.equal(failedMsg, '外部接口契约字段缺失')
  assert.equal(fake.activeTimers().length, 0)

  // WorkspaceKey 变化后，旧作业 FAILED 必须抑制 onFailed 回调，不干扰当前视图
  let staleFailedCalls = 0
  let currentKey = '101::10::BLK_DTL::YEAR:2025::C001'
  const poller2 = useJobPoller({
    fetchJob: async () => {
      currentKey = '101::10::BLK_DTL::YEAR:2026::C001'
      return {
        jobGid: '9004',
        jobType: 'FETCH_COMMIT',
        jobState: 'FAILED',
        totalRows: 5500,
        processedRows: 0,
        progressPct: 0,
        errorMessage: '旧期间失败'
      }
    },
    setTimer: fake.setTimer,
    clearTimer: fake.clearTimer
  })
  await poller2.start({
    jobGid: '9004',
    workspaceKey: '101::10::BLK_DTL::YEAR:2025::C001',
    getCurrentWorkspaceKey: () => currentKey,
    onFailed: () => {
      staleFailedCalls++
    }
  })
  assert.equal(poller2.status.value, 'FAILED')
  assert.equal(poller2.suppressed.value, true)
  assert.equal(staleFailedCalls, 0)
})

test('G3 useJobPoller: 手动 cancel 与 effectScope 销毁均自动清理定时器并丢弃晚到响应', async () => {
  const fake = createFakeTimers()
  let resolveSlowFetch: ((job: AsyncJobRecord) => void) | null = null
  let refreshCalled = 0

  const poller = useJobPoller({
    fetchJob: () =>
      new Promise<AsyncJobRecord>((resolve) => {
        resolveSlowFetch = resolve
      }),
    setTimer: fake.setTimer,
    clearTimer: fake.clearTimer
  })

  const startPromise = poller.start({
    jobGid: '9004',
    workspaceKey: 'K1',
    getCurrentWorkspaceKey: () => 'K1',
    onCompleted: () => {
      refreshCalled++
    }
  })

  poller.cancel('用户手动取消')
  assert.equal(poller.status.value, 'CANCELLED')
  assert.equal(poller.errorMessage.value, '用户手动取消')

  // 晚到的 COMPLETED 响应必须被丢弃
  resolveSlowFetch?.({
    jobGid: '9004',
    jobType: 'FETCH_COMMIT',
    jobState: 'COMPLETED',
    totalRows: 5001,
    processedRows: 5001,
    progressPct: 100
  })
  await startPromise
  assert.equal(refreshCalled, 0)
  assert.equal(fake.activeTimers().length, 0)

  // 验证 onScopeDispose 自动清理活动定时器
  const scope = effectScope()
  let scopedPoller!: ReturnType<typeof useJobPoller>
  scope.run(() => {
    scopedPoller = useJobPoller({
      fetchJob: async () => ({
        jobGid: '9005',
        jobType: 'FETCH_COMMIT',
        jobState: 'RUNNING',
        totalRows: 5001,
        processedRows: 500,
        progressPct: 10
      }),
      setTimer: fake.setTimer,
      clearTimer: fake.clearTimer
    })
  })

  await scopedPoller.start({
    jobGid: '9005',
    workspaceKey: 'K2',
    getCurrentWorkspaceKey: () => 'K2'
  })
  assert.equal(fake.activeTimers().length, 1)

  scope.stop()
  assert.equal(fake.activeTimers().length, 0, 'scope 销毁后必须立即清理轮询定时器')
  assert.equal(scopedPoller.status.value, 'CANCELLED')
})
