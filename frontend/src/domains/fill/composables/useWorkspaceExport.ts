import { ref } from 'vue'
import { exportRowsToCsv } from '../../../shared/report-grid/csvExport.ts'
import type { GridColumn, GridRow } from '../../../shared/report-grid/types.ts'
import type { Gid } from '../../../shared/types/index.ts'
import {
  describeCsvPageMismatch,
  isCsvPageConsistent,
  type CsvExportPageResult,
  type CsvExportSnapshot
} from '../../../utils/csvExportIntegrity.ts'
import {
  exportMaterialExcel,
  getMaterialDetail,
  getMultiOrgData,
  type MaterialDetailParams
} from '../api.ts'
import type {
  FillBlockSchema,
  FillRow,
  MaterialDetail,
  MultiOrgDataResponse,
  WorkspaceExportMode
} from '../types.ts'

export interface VerifiedDetailPage<TRow> extends CsvExportPageResult {
  rows: TRow[]
  total: number
}

export type VerifiedDetailFetcher<TRow> = (
  pageNum: number,
  pageSize: number
) => Promise<VerifiedDetailPage<TRow>>

/**
 * 强类型跨页全量拉取器（复用 csvExportIntegrity 的 P0-01 / G1 一致性判定）：
 * 逐页锁定 relUnitGid / blockKey / periodKey / dataRev，任一分页漂移或改数立即中止抛错。
 */
export async function collectVerifiedDetailRows<TRow>(
  snapshot: CsvExportSnapshot,
  fetchPage: VerifiedDetailFetcher<TRow>,
  pageSize = 5000
): Promise<TRow[]> {
  const allRows: TRow[] = []
  for (let page = 1; ; page++) {
    const res = await fetchPage(page, pageSize)
    if (!isCsvPageConsistent(snapshot, res)) {
      throw new Error(
        describeCsvPageMismatch(snapshot, res) || '导出中止：数据在导出期间发生变化，请刷新后重试'
      )
    }
    const chunk = res.rows ?? []
    allRows.push(...chunk)
    const total = Number(res.total ?? allRows.length)
    if (!chunk.length || allRows.length >= total) break
  }
  return allRows
}

export interface WorkspaceExportDeps {
  fetchMaterialPage?: (
    relUnitGid: Gid,
    params: MaterialDetailParams
  ) => Promise<Pick<MaterialDetail, 'relUnitGid' | 'activeBlockKey' | 'periodKey' | 'dataRev' | 'data'>>
  fetchMultiOrgPage?: (
    relUnitGid: Gid,
    params: URLSearchParams
  ) => Promise<MultiOrgDataResponse>
  downloadExcel?: typeof exportMaterialExcel
  downloadCsv?: (
    filename: string,
    fields: readonly GridColumn[],
    rows: readonly GridRow[],
    includeOrg: boolean
  ) => void
}

export interface ExportCsvParams {
  relUnitGid: Gid
  materialName: string
  block: FillBlockSchema
  periodKey: string
  dataRev: number
  pagedRows: readonly FillRow[]
  loadedRowCount: number
  serverTotal: number
  multiOrgReadOnly: boolean
  multiOrgParams?: () => URLSearchParams
  filterRows?: (rows: readonly FillRow[]) => FillRow[]
  pageSize?: number
}

export interface ExportExcelParams {
  relUnitGid: Gid
  materialName: string
  sourceCompName: string
  periodKey: string
  blockKey: string
  blockName?: string
  exportMode: WorkspaceExportMode
  singleBlock?: boolean
  blankTemplate?: boolean
  multiOrgReadOnly?: boolean
  multiOrgParams?: () => URLSearchParams
}

/**
 * 工作台导入导出 Composable（G1 跨期 CSV 完整性 + shared/http/download 错误还原）。
 */
// @feature excel-io @rule AT71 @rule AT72
export function useWorkspaceExport(deps: WorkspaceExportDeps = {}) {
  const fetchMaterialPage = deps.fetchMaterialPage ?? getMaterialDetail
  const fetchMultiOrgPage = deps.fetchMultiOrgPage ?? getMultiOrgData
  const downloadExcel = deps.downloadExcel ?? exportMaterialExcel
  const downloadCsv =
    deps.downloadCsv ??
    ((filename, fields, rows, includeOrg) => exportRowsToCsv(filename, fields, rows, includeOrg))

  const exporting = ref(false)

  async function exportExcel(params: ExportExcelParams): Promise<void> {
    exporting.value = true
    try {
      const singleBlock = Boolean(params.singleBlock)
      const blankTemplate = Boolean(params.blankTemplate)
      const merged = singleBlock && !blankTemplate && Boolean(params.multiOrgReadOnly)
      const qs =
        merged && params.multiOrgParams
          ? params.multiOrgParams()
          : new URLSearchParams({ periodKey: params.periodKey })

      if (singleBlock) {
        qs.set('singleBlock', 'true')
        qs.set('blockKey', params.blockKey)
      }
      if (blankTemplate) {
        qs.set('blankTemplate', 'true')
      }
      qs.set('exportMode', params.exportMode)

      const suffix = blankTemplate
        ? '_空白导入模板'
        : params.exportMode === 'PRESENTATION'
          ? '_正式展示版'
          : ''
      const blockPart = singleBlock && params.blockName ? `_${params.blockName}` : ''
      const orgPart = merged ? '多单位合并' : params.sourceCompName
      const fallbackFilename = `${params.materialName}${blockPart}_${orgPart}${suffix}.xlsx`

      await downloadExcel(params.relUnitGid, qs, fallbackFilename)
    } finally {
      exporting.value = false
    }
  }

  async function exportBlockCsv(params: ExportCsvParams): Promise<number> {
    exporting.value = true
    try {
      const { block } = params
      const filename = `${params.materialName}_${block.blockName}.csv`
      let rowsToExport: readonly FillRow[] = params.pagedRows

      if (block.queryConfig?.exportAll !== false) {
        if (params.multiOrgReadOnly && params.multiOrgParams) {
          const qs = params.multiOrgParams()
          qs.set('pageSize', String(params.pageSize ?? 10000))
          const collected: FillRow[] = []
          let baselineUnitRevSig: string | null = null
          for (let page = 1; ; page++) {
            qs.set('pageNum', String(page))
            const result = await fetchMultiOrgPage(params.relUnitGid, qs)
            const unitEntries = Object.entries(result.unitRevs ?? {})
              .sort(([a], [b]) => a.localeCompare(b))
              .map(([gid, rev]) => `${gid}:${rev.dataRev}:${rev.bindingRev}`)
              .join('|')
            if (baselineUnitRevSig === null) {
              baselineUnitRevSig = unitEntries
            } else if (unitEntries !== baselineUnitRevSig) {
              throw new Error('多单位导出期间部分单位数据或绑定版本已变化，已中止 CSV 导出，请刷新后重试')
            }
            const chunk = result.rows ?? []
            collected.push(...chunk)
            if (!chunk.length || collected.length >= result.total) break
          }
          rowsToExport = collected
        } else if (block.tableType === 'DETAIL' && params.serverTotal > params.loadedRowCount) {
          const snapshot: CsvExportSnapshot = {
            relUnitGid: String(params.relUnitGid),
            blockKey: block.blockKey,
            periodKey: params.periodKey || 'TASK_PERIOD',
            dataRev: Number(params.dataRev)
          }
          const allRows = await collectVerifiedDetailRows<FillRow>(
            snapshot,
            async (pageNum, pageSize) => {
              const res = await fetchMaterialPage(snapshot.relUnitGid, {
                blockKey: snapshot.blockKey,
                periodKey: snapshot.periodKey,
                pageNum,
                pageSize
              })
              return {
                relUnitGid: String(res.relUnitGid),
                blockKey: res.activeBlockKey,
                periodKey: res.periodKey,
                dataRev: Number(res.dataRev),
                rows: res.data?.rows ?? [],
                total: Number(res.data?.total ?? 0)
              }
            },
            params.pageSize ?? 5000
          )
          rowsToExport = params.filterRows ? params.filterRows(allRows) : allRows
        }
      }

      downloadCsv(filename, block.fields ?? [], rowsToExport, params.multiOrgReadOnly)
      return rowsToExport.length
    } finally {
      exporting.value = false
    }
  }

  return {
    exporting,
    exportExcel,
    exportBlockCsv
  }
}
