import type { GridRow } from '../../shared/report-grid/types.ts'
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

export interface QueryResult {
  rows: GridRow[]
  total: number
  queryConfig?: BlockQueryConfig
  resourceCode: string
  resolvedParams: Record<string, unknown>
}
