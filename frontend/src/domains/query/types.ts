import type { GridRow } from '../../shared/report-grid/types.ts'
import type { BlockExportScope } from '../../shared/report-grid/blockDisplayPolicy.ts'
import type { BlockQueryConfig, MaterialDetail } from '../fill/index.ts'

export type QueryDetail = Pick<MaterialDetail,
  'relUnitGid' | 'tmplVersionGid' | 'materialName' | 'sourceCompName' | 'sourceCompId' |
  'siblingInstances' | 'activeBlockKey' | 'template'>

export interface QueryPage {
  blockKey: string
  compIds: string[]
  filters: Record<string, string>
  pageNum: number
  pageSize: number
}

export interface QueryExportRequest extends QueryPage {
  exportScope: BlockExportScope
  pageSnapshotId?: string
}

export interface QueryResult {
  rows: GridRow[]
  total: number
  totalPages?: number
  pageNum?: number
  pageSize?: number
  outOfRange?: boolean
  pageSnapshotId?: string
  queryConfig?: BlockQueryConfig
  resourceCode: string
  resolvedParams: Record<string, unknown>
}
