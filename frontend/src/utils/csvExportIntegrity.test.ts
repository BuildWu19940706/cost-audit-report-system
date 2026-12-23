import test from 'node:test'
import assert from 'node:assert/strict'
import {
  isCsvPageConsistent,
  describeCsvPageMismatch
} from './csvExportIntegrity.ts'

// 覆盖规则：G1 —— 分份明细全量 CSV 跨页导出期间期别/dataRev 一致性校验

const snapshot = { blockKey: 'BLK_DTL', periodKey: '2023', dataRev: 5 }

test('期别与 dataRev 均一致时判定通过', () => {
  const page = { blockKey: 'BLK_DTL', periodKey: '2023', dataRev: 5 }
  assert.equal(isCsvPageConsistent(snapshot, page), true)
  assert.equal(describeCsvPageMismatch(snapshot, page), null)
})

test('期别漂移（2023 → 2025）立即判失败并给出明确提示', () => {
  const page = { blockKey: 'BLK_DTL', periodKey: '2025', dataRev: 5 }
  assert.equal(isCsvPageConsistent(snapshot, page), false)
  const msg = describeCsvPageMismatch(snapshot, page)
  assert.ok(msg && msg.includes('期别'))
  assert.ok(msg && msg.includes('2025'))
})

test('dataRev 变更立即判失败并给出明确提示', () => {
  const page = { blockKey: 'BLK_DTL', periodKey: '2023', dataRev: 6 }
  assert.equal(isCsvPageConsistent(snapshot, page), false)
  const msg = describeCsvPageMismatch(snapshot, page)
  assert.ok(msg && msg.includes('修订'))
  assert.ok(msg && msg.includes('#5'))
  assert.ok(msg && msg.includes('#6'))
})

test('服务端漏回期别或修订号视为不一致', () => {
  assert.equal(isCsvPageConsistent(snapshot, { periodKey: null, dataRev: 5 }), false)
  assert.equal(isCsvPageConsistent(snapshot, { periodKey: '2023', dataRev: undefined }), false)
})

test('不修改输入对象', () => {
  const page = { blockKey: 'BLK_DTL', periodKey: '2024', dataRev: 7 }
  const pageSnapshot = JSON.stringify(page)
  const snapSnapshot = JSON.stringify(snapshot)
  isCsvPageConsistent(snapshot, page)
  describeCsvPageMismatch(snapshot, page)
  assert.equal(JSON.stringify(page), pageSnapshot)
  assert.equal(JSON.stringify(snapshot), snapSnapshot)
})
