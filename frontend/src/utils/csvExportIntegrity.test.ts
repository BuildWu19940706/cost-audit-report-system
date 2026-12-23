import test from 'node:test'
import assert from 'node:assert/strict'
import {
  isCsvPageConsistent,
  describeCsvPageMismatch,
  collectAllDetailRows
} from './csvExportIntegrity.ts'

// 覆盖规则：G1 —— 分份明细全量 CSV 跨页导出期间 relUnitGid/blockKey/periodKey/dataRev 一致性校验

const snapshot = {
  relUnitGid: '9001',
  blockKey: 'BLK_DTL',
  periodKey: 'YEAR:2023',
  dataRev: 5
}

test('四要素一致时判定通过', () => {
  const page = { relUnitGid: '9001', blockKey: 'BLK_DTL', periodKey: 'YEAR:2023', dataRev: 5 }
  assert.equal(isCsvPageConsistent(snapshot, page), true)
  assert.equal(describeCsvPageMismatch(snapshot, page), null)
})

test('期别漂移（YEAR:2023 → YEAR:2025）立即判失败并给出明确提示', () => {
  const page = { relUnitGid: '9001', blockKey: 'BLK_DTL', periodKey: 'YEAR:2025', dataRev: 5 }
  assert.equal(isCsvPageConsistent(snapshot, page), false)
  const msg = describeCsvPageMismatch(snapshot, page)
  assert.ok(msg && msg.includes('期别'))
  assert.ok(msg && msg.includes('YEAR:2025'))
})

test('dataRev 变更立即判失败并给出明确提示', () => {
  const page = { relUnitGid: '9001', blockKey: 'BLK_DTL', periodKey: 'YEAR:2023', dataRev: 6 }
  assert.equal(isCsvPageConsistent(snapshot, page), false)
  const msg = describeCsvPageMismatch(snapshot, page)
  assert.ok(msg && msg.includes('修订'))
  assert.ok(msg && msg.includes('#5'))
  assert.ok(msg && msg.includes('#6'))
})

test('relUnitGid 漂移（中途切换单位）立即判失败', () => {
  const page = { relUnitGid: '9002', blockKey: 'BLK_DTL', periodKey: 'YEAR:2023', dataRev: 5 }
  assert.equal(isCsvPageConsistent(snapshot, page), false)
  const msg = describeCsvPageMismatch(snapshot, page)
  assert.ok(msg && msg.includes('资料实例'))
  assert.ok(msg && msg.includes('9002'))
})

test('服务端漏回期别或修订号视为不一致', () => {
  assert.equal(isCsvPageConsistent(snapshot, { relUnitGid: '9001', blockKey: 'BLK_DTL', periodKey: null, dataRev: 5 }), false)
  assert.equal(isCsvPageConsistent(snapshot, { relUnitGid: '9001', blockKey: 'BLK_DTL', periodKey: 'YEAR:2023', dataRev: undefined }), false)
})

test('collectAllDetailRows：2023 年 2 页明细携带 periodKey 完整拼接', async () => {
  const pages = [
    { relUnitGid: '9001', blockKey: 'BLK_DTL', periodKey: 'YEAR:2023', dataRev: 5, rows: [{ contractNo: 'HT-2023-001' }, { contractNo: 'HT-2023-002' }], total: 3 },
    { relUnitGid: '9001', blockKey: 'BLK_DTL', periodKey: 'YEAR:2023', dataRev: 5, rows: [{ contractNo: 'HT-2023-003' }], total: 3 }
  ]
  let pageNo = 0
  const rows = await collectAllDetailRows(snapshot, async (_page, _size) => pages[pageNo++], 2)
  assert.equal(rows.length, 3)
  assert.deepEqual(rows.map((r) => r.contractNo), ['HT-2023-001', 'HT-2023-002', 'HT-2023-003'])
  assert.equal(pageNo, 2)
})

test('collectAllDetailRows：第 2 页 dataRev 变更立即中止且不产出数据', async () => {
  const pages = [
    { relUnitGid: '9001', blockKey: 'BLK_DTL', periodKey: 'YEAR:2023', dataRev: 5, rows: [{ contractNo: 'HT-2023-001' }], total: 2 },
    { relUnitGid: '9001', blockKey: 'BLK_DTL', periodKey: 'YEAR:2023', dataRev: 6, rows: [{ contractNo: 'HT-2023-002' }], total: 2 }
  ]
  let pageNo = 0
  await assert.rejects(
    () => collectAllDetailRows(snapshot, async (_page, _size) => pages[pageNo++], 1),
    (err: Error) => err.message.includes('修订')
  )
  assert.equal(pageNo, 2)
})

test('collectAllDetailRows：第 2 页 relUnitGid 漂移立即中止', async () => {
  const pages = [
    { relUnitGid: '9001', blockKey: 'BLK_DTL', periodKey: 'YEAR:2023', dataRev: 5, rows: [{ contractNo: 'HT-2023-001' }], total: 2 },
    { relUnitGid: '9002', blockKey: 'BLK_DTL', periodKey: 'YEAR:2023', dataRev: 5, rows: [{ contractNo: 'HT-2023-002' }], total: 2 }
  ]
  let pageNo = 0
  await assert.rejects(
    () => collectAllDetailRows(snapshot, async (_page, _size) => pages[pageNo++], 1),
    (err: Error) => err.message.includes('资料实例')
  )
})

test('collectAllDetailRows：第 2 页期别漂移立即中止', async () => {
  const pages = [
    { relUnitGid: '9001', blockKey: 'BLK_DTL', periodKey: 'YEAR:2023', dataRev: 5, rows: [{ contractNo: 'HT-2023-001' }], total: 2 },
    { relUnitGid: '9001', blockKey: 'BLK_DTL', periodKey: 'YEAR:2025', dataRev: 5, rows: [{ contractNo: 'HT-2025-001' }], total: 2 }
  ]
  let pageNo = 0
  await assert.rejects(
    () => collectAllDetailRows(snapshot, async (_page, _size) => pages[pageNo++], 1),
    (err: Error) => err.message.includes('期别')
  )
})
