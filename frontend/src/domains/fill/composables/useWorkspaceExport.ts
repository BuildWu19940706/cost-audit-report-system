import { ref } from 'vue'
import {
  type BlockExportFormat,
  type BlockExportScope,
  computeRowNoStart,
  shouldShowReportingOrgColumn,
  shouldShowRowNo
} from '../../../shared/report-grid/blockDisplayPolicy.ts'
import { exportRowsToCsv, type CsvExportOptions } from '../../../shared/report-grid/csvExport.ts'
import type { GridColumn, GridRow } from '../../../shared/report-grid/types.ts'
import type { EnumDict, Gid } from '../../../shared/types/index.ts'
import {
  collectAllDetailRows as collectVerifiedDetailRows,
  type CsvExportSnapshot
} from '../../../shared/utils/csvExportIntegrity.ts'
import {
  exportBlockNormalFile,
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
import { serializeFilters, type DetailFilters } from './detailFilterState.ts'

export { collectVerifiedDetailRows }
export type {
  CsvDetailPage as VerifiedDetailPage,
  CsvDetailFetcher as VerifiedDetailFetcher
} from '../../../shared/utils/csvExportIntegrity.ts'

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
  downloadNormalBlock?: typeof exportBlockNormalFile
  downloadCsv?: (
    filename: string,
    fields: readonly GridColumn[],
    rows: readonly GridRow[],
    options: boolean | CsvExportOptions
  ) => void
}

export interface ExportCsvParams {
  relUnitGid: Gid
  materialName: string
  block: FillBlockSchema
  periodKey: string
  dataRev: number
  pagedRows: readonly FillRow[]
  multiOrgReadOnly: boolean
  selectedCompIds?: readonly string[]
  multiOrgParams?: () => URLSearchParams
  appliedFilters?: DetailFilters
  exportScope?: BlockExportScope
  pageNum?: number
  pageSize?: number
  enums?: readonly EnumDict[]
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

export interface ExportNormalBlockParams {
  relUnitGid: Gid
  materialName: string
  sourceCompName: string
  block: FillBlockSchema
  periodKey: string
  format: BlockExportFormat
  scope: BlockExportScope
  compIds: readonly string[]
  appliedFilters?: DetailFilters
  pageNum: number
  pageSize: number
  pageSnapshotId?: string
}

const SCOPE_LABEL: Record<BlockExportScope, string> = {
  ALL: '全量',
  FILTERED: '按条件',
  CURRENT_PAGE: '当前页'
}

/**
 * 工作台导入导出 Composable（CR-026：整表导出 / 本块标准回导文件 / 本块普通三范围导出彻底分离）。
 */
// @feature excel-io @rule AT71 @rule AT72 @rule AT103 @rule AT106 @rule AT107
export function useWorkspaceExport(deps: WorkspaceExportDeps = {}) {
  const fetchMaterialPage = deps.fetchMaterialPage ?? getMaterialDetail
  const fetchMultiOrgPage = deps.fetchMultiOrgPage ?? getMultiOrgData
  const downloadExcel = deps.downloadExcel ?? exportMaterialExcel
  const downloadNormalBlock = deps.downloadNormalBlock ?? exportBlockNormalFile
  const downloadCsv =
    deps.downloadCsv ??
    ((filename, fields, rows, options) => exportRowsToCsv(filename, fields, rows, options))

  const exporting = ref(false)

  /** 整表导出（STANDARD / PRESENTATION）或本块标准回导文件 / 空白导入模板下载。 */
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
        : singleBlock
          ? '_标准回导文件'
          : params.exportMode === 'PRESENTATION'
            ? '_正式展示版'
            : '_整表标准'
      const blockPart = singleBlock && params.blockName ? `_${params.blockName}` : ''
      const orgPart = merged ? '多单位' : params.sourceCompName
      const fallbackFilename = `${params.materialName}${blockPart}_${orgPart}${suffix}.xlsx`

      await downloadExcel(params.relUnitGid, qs, fallbackFilename)
    } finally {
      exporting.value = false
    }
  }

  /** 数据块普通导出（ALL / FILTERED / CURRENT_PAGE × EXCEL / CSV，经后端统一渲染与页快照校验）。 */
  // @feature excel-io @rule AT103 @rule AT104 @rule AT105 @rule AT106
  async function exportBlockNormal(params: ExportNormalBlockParams): Promise<void> {
    exporting.value = true
    try {
      const ext = params.format === 'EXCEL' ? 'xlsx' : 'csv'
      const orgTag = params.compIds.length > 1 ? `多单位(${params.compIds.length}家)` : params.sourceCompName
      const filename = `${params.materialName}_${params.block.blockName}_${orgTag}_${SCOPE_LABEL[params.scope]}.${ext}`
      const cleanFilters: Record<string, string> = {}
      if (params.scope !== 'ALL' && params.appliedFilters) {
        for (const [k, v] of Object.entries(params.appliedFilters)) {
          if (v !== null && v !== undefined && String(v).trim() !== '') {
            cleanFilters[k] = String(v)
          }
        }
      }
      await downloadNormalBlock(
        params.relUnitGid,
        params.block.blockKey,
        {
          format: params.format,
          scope: params.scope,
          periodKey: params.periodKey,
          compIds: [...params.compIds],
          filters: cleanFilters,
          pageNum: params.pageNum,
          pageSize: params.pageSize,
          pageSnapshotId: params.scope === 'CURRENT_PAGE' ? params.pageSnapshotId : undefined
        },
        filename
      )
    } finally {
      exporting.value = false
    }
  }

  // 保留纯前端跨页校验 CSV 导出辅助（供单测与兼容路径调用，遵循 CR-026 三范围与列显示规则）
  // @feature fill-workspace @rule AT91 @rule AT103 @rule AT104 @rule AT105
  async function exportBlockCsv(params: ExportCsvParams): Promise<number> {
    exporting.value = true
    try {
      const { block } = params
      const scope: BlockExportScope = params.exportScope ?? 'FILTERED'
      const selectedCount = params.selectedCompIds?.length ?? (params.multiOrgReadOnly ? 2 : 1)
      const showReportingOrg = shouldShowReportingOrgColumn(block, selectedCount)
      const showRowNo = shouldShowRowNo(block)
      const rowNoStart = scope === 'CURRENT_PAGE'
        ? computeRowNoStart(params.pageNum ?? 1, params.pageSize ?? 50)
        : 1
      const filename = `${params.materialName}_${block.blockName}_${SCOPE_LABEL[scope]}.csv`
      let rowsToExport: readonly FillRow[] = params.pagedRows

      if (scope !== 'CURRENT_PAGE') {
        const effFilters = scope === 'ALL' ? {} : (params.appliedFilters ?? {})
        if (params.multiOrgReadOnly && params.multiOrgParams) {
          const qs = params.multiOrgParams()
          if (scope === 'ALL') qs.delete('filtersJson')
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
        } else if (block.tableType === 'DETAIL') {
          const snapshot: CsvExportSnapshot = {
            relUnitGid: String(params.relUnitGid),
            blockKey: block.blockKey,
            periodKey: params.periodKey || 'TASK_PERIOD',
            dataRev: Number(params.dataRev)
          }
          const filtersJson = serializeFilters(effFilters)
          rowsToExport = await collectVerifiedDetailRows<FillRow>(
            snapshot,
            async (pageNum, pageSize) => {
              const res = await fetchMaterialPage(snapshot.relUnitGid, {
                blockKey: snapshot.blockKey,
                periodKey: snapshot.periodKey,
                filtersJson,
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
        }
      }

      downloadCsv(filename, block.fields ?? [], rowsToExport, {
        showReportingOrg,
        showRowNo,
        rowNoStart,
        enums: params.enums
      })
      return rowsToExport.length
    } finally {
      exporting.value = false
    }
  }

  return {
    exporting,
    exportExcel,
    exportBlockNormal,
    exportBlockCsv
  }
}
