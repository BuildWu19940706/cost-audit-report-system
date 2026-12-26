import test from 'node:test'
import assert from 'node:assert/strict'
import type { FillBlockSchema, FillRow } from '../types.ts'
import { collectVerifiedDetailRows, useWorkspaceExport } from './useWorkspaceExport.ts'

test('G1 collectVerifiedDetailRows: 跨页拉取固定携带 periodKey 并完整拼接 2023 年全量行', async () => {
  const requestedPeriods: string[] = []
  const rows = await collectVerifiedDetailRows<FillRow>(
    {
      relUnitGid: '1001',
      blockKey: 'BLK_DTL',
      periodKey: 'YEAR:2023',
      dataRev: 4
    },
    async (pageNum, pageSize) => {
      assert.equal(pageSize, 2)
      requestedPeriods.push(`p${pageNum}:YEAR:2023`)
      if (pageNum === 1) {
        return {
          relUnitGid: '1001',
          blockKey: 'BLK_DTL',
          periodKey: 'YEAR:2023',
          dataRev: 4,
          total: 3,
          rows: [
            { recordKey: 'R1', values: { year: '2023', amt: '10' } },
            { recordKey: 'R2', values: { year: '2023', amt: '20' } }
          ]
        }
      }
      return {
        relUnitGid: '1001',
        blockKey: 'BLK_DTL',
        periodKey: 'YEAR:2023',
        dataRev: 4,
        total: 3,
        rows: [{ recordKey: 'R3', values: { year: '2023', amt: '30' } }]
      }
    },
    2
  )

  assert.equal(rows.length, 3)
  assert.deepEqual(
    rows.map((r) => r.recordKey),
    ['R1', 'R2', 'R3']
  )
  assert.deepEqual(requestedPeriods, ['p1:YEAR:2023', 'p2:YEAR:2023'])
})

test('G1 useWorkspaceExport: 跨页期别漂移（YEAR:2023 → YEAR:2025）立即中止且不触发 CSV 下载', async () => {
  let downloadCount = 0
  const calledParams: Array<{ periodKey?: string; pageNum?: number }> = []

  const exporter = useWorkspaceExport({
    fetchMaterialPage: async (_relUnitGid, params) => {
      assert.equal(params.filtersJson, '{"amt_min":"100"}')
      calledParams.push({ periodKey: params.periodKey, pageNum: params.pageNum })
      if (params.pageNum === 1) {
        return {
          relUnitGid: '1001',
          activeBlockKey: 'BLK_DTL',
          periodKey: 'YEAR:2023',
          dataRev: 5,
          data: {
            rows: [{ recordKey: 'R1', values: { amt: '100' } }],
            total: 2
          }
        }
      }
      // 第 2 页发生期别漂移至末年 YEAR:2025
      return {
        relUnitGid: '1001',
        activeBlockKey: 'BLK_DTL',
        periodKey: 'YEAR:2025',
        dataRev: 5,
        data: {
          rows: [{ recordKey: 'R2', values: { amt: '999' } }],
          total: 2
        }
      }
    },
    downloadCsv: () => {
      downloadCount++
    }
  })

  const block: FillBlockSchema = {
    blockKey: 'BLK_DTL',
    blockName: '明细表',
    tableType: 'DETAIL',
    fields: [{ fieldCode: 'amt', fieldName: '金额', dataType: 'NUMBER' }],
    queryConfig: { exportAll: true }
  }

  await assert.rejects(
    () =>
      exporter.exportBlockCsv({
        relUnitGid: '1001',
        materialName: '测试资料',
        block,
        periodKey: 'YEAR:2023',
        dataRev: 5,
        appliedFilters: { amt_min: '100' },
        pagedRows: [{ recordKey: 'R1', values: { amt: '100' } }],
        multiOrgReadOnly: false,
        pageSize: 1
      }),
    /期别.*YEAR:2023.*YEAR:2025/
  )

  assert.equal(downloadCount, 0, '期别漂移时绝不允许输出跨期拼接脏 CSV')
  assert.deepEqual(calledParams, [
    { periodKey: 'YEAR:2023', pageNum: 1 },
    { periodKey: 'YEAR:2023', pageNum: 2 }
  ])
})

test('G1 useWorkspaceExport: 跨页修订号 dataRev 变更立即中止且不触发 CSV 下载', async () => {
  let downloadCount = 0
  const exporter = useWorkspaceExport({
    fetchMaterialPage: async (_relUnitGid, params) => ({
      relUnitGid: '1001',
      activeBlockKey: 'BLK_DTL',
      periodKey: 'YEAR:2023',
      dataRev: params.pageNum === 1 ? 5 : 6,
      data: {
        rows: [{ recordKey: `R${params.pageNum}`, values: { amt: '100' } }],
        total: 2
      }
    }),
    downloadCsv: () => {
      downloadCount++
    }
  })

  const block: FillBlockSchema = {
    blockKey: 'BLK_DTL',
    blockName: '明细表',
    tableType: 'DETAIL',
    fields: [{ fieldCode: 'amt', fieldName: '金额', dataType: 'NUMBER' }],
    queryConfig: { exportAll: true }
  }

  await assert.rejects(
    () =>
      exporter.exportBlockCsv({
        relUnitGid: '1001',
        materialName: '测试资料',
        block,
        periodKey: 'YEAR:2023',
        dataRev: 5,
        pagedRows: [{ recordKey: 'R1', values: { amt: '100' } }],
        multiOrgReadOnly: false,
        pageSize: 1
      }),
    /修订 #5 → #6/
  )
  assert.equal(downloadCount, 0)
})

test('G1 useWorkspaceExport: 多单位 CSV 跨页期间任意单位修订变化立即中止且不下载', async () => {
  let downloadCount = 0
  let callIndex = 0
  const exporter = useWorkspaceExport({
    fetchMultiOrgPage: async () => {
      callIndex++
      return {
        rows: [{ recordKey: `R${callIndex}`, values: { amt: '100' } }],
        total: 2,
        pageNum: callIndex,
        pageSize: 1,
        unitRevs: {
          '1001': { compId: 'C001', dataRev: 3, bindingRev: 1 },
          '1002': { compId: 'C002', dataRev: callIndex === 1 ? 5 : 6, bindingRev: 1 }
        }
      }
    },
    downloadCsv: () => {
      downloadCount++
    }
  })

  const block: FillBlockSchema = {
    blockKey: 'BLK_DTL',
    blockName: '明细表',
    tableType: 'DETAIL',
    fields: [{ fieldCode: 'amt', fieldName: '金额', dataType: 'NUMBER' }],
    queryConfig: { exportAll: true }
  }

  await assert.rejects(
    () =>
      exporter.exportBlockCsv({
        relUnitGid: '1001',
        materialName: '测试资料',
        block,
        periodKey: 'YEAR:2023',
        dataRev: 3,
        pagedRows: [],
        multiOrgReadOnly: true,
        multiOrgParams: () => new URLSearchParams({ blockKey: 'BLK_DTL' }),
        pageSize: 1
      }),
    /多单位导出期间部分单位数据或绑定版本已变化/
  )
  assert.equal(downloadCount, 0)
})

// @feature fill-workspace @rule AT91 @rule AT103
test('单单位按条件 CSV 固定已生效条件逐页取数，当前页模式不重查且忽略旧 exportAll', async () => {
  const appliedFilters = { name: '合同', amount_min: '0', amount_max: ' ' }
  const requests: Array<string | undefined> = []
  const downloads: unknown[][] = []
  const exporter = useWorkspaceExport({
    fetchMaterialPage: async (gid, params) => {
      assert.equal(gid, '1001')
      assert.equal(params.blockKey, 'B')
      assert.equal(params.periodKey, 'YEAR:2023')
      requests.push(params.filtersJson)
      appliedFilters.name = '后续条件'
      return {
        relUnitGid: gid, activeBlockKey: 'B', periodKey: 'YEAR:2023', dataRev: 7,
        data: { total: 2, rows: [{ recordKey: 'R' + params.pageNum, values: {} }] }
      }
    },
    downloadCsv: (_name, _fields, rows) => { downloads.push(rows.map((row) => row.recordKey)) }
  })
  const block: FillBlockSchema = {
    blockKey: 'B', blockName: '明细', tableType: 'DETAIL', fields: [],
    queryConfig: { exportAll: false }
  }
  const params = {
    relUnitGid: '1001', materialName: '资料', block, periodKey: 'YEAR:2023', dataRev: 7,
    multiOrgReadOnly: false, appliedFilters, pageSize: 1,
    pagedRows: [{ recordKey: '当前页', values: {} }]
  }
  assert.equal(await exporter.exportBlockCsv({ ...params, exportScope: 'FILTERED' }), 2)
  assert.equal(await exporter.exportBlockCsv({ ...params, exportScope: 'CURRENT_PAGE' }), 1)
  assert.deepEqual(requests, Array(2).fill('{"name":"合同","amount_min":"0"}'))
  assert.deepEqual(downloads, [['R1', 'R2'], ['当前页']])
})

test('本块标准 Excel 仅多单位导出携带已生效条件', async () => {
  const requests: Array<string | null> = []
  const exporter = useWorkspaceExport({
    downloadExcel: async (_gid, params, filename) => {
      requests.push(params.get('filtersJson'))
      return { blob: new Blob(), filename, contentType: 'application/octet-stream' }
    }
  })
  for (const multiOrgReadOnly of [false, true]) {
    await exporter.exportExcel({
      relUnitGid: '1001', materialName: '资料', sourceCompName: '本级', blockKey: 'B',
      exportMode: 'STANDARD', singleBlock: true, periodKey: 'YEAR:2023', multiOrgReadOnly,
      multiOrgParams: () => new URLSearchParams({ filtersJson: '{"name":"合同"}' })
    })
  }
  assert.deepEqual(requests, [null, '{"name":"合同"}'])
})

test('AT106 当前页下载携带与快照一致的已生效条件、页码和每页条数', async () => {
  let count = 0
  const exporter = useWorkspaceExport({
    downloadNormalBlock: async (_id, _block, body) => {
      count++
      assert.deepEqual(body.filters, { contractNo: 'HT-E' })
      assert.equal(body.pageSnapshotId, 'snapshot')
      assert.equal(body.pageNum, 2)
      assert.equal(body.pageSize, 20)
    }
  })
  await exporter.exportBlockNormal({
    relUnitGid: '1', materialName: '资料', sourceCompName: '华东', periodKey: 'YEAR:2025',
    block: { blockKey: 'B', blockName: '明细', tableType: 'DETAIL', fields: [] },
    format: 'CSV', scope: 'CURRENT_PAGE', compIds: ['ORG_EAST'], appliedFilters: { contractNo: 'HT-E' },
    pageNum: 2, pageSize: 20, pageSnapshotId: 'snapshot'
  })
  assert.equal(count, 1)
})
