import { filtersDirty, hasAppliedFilters, normalizeFilters } from '../fill/index.ts'

export type QueryFilterMap = Readonly<Record<string, string | null | undefined>>

export interface QueryPanelHeightOptions {
  hasTabs: boolean
  hasFixedParams: boolean
  hasMultiOrgAlert: boolean
  hasVisibleFilters: boolean
}

export function resolveQueryCompIds(
  allowMultiOrg: boolean,
  selectedCompIds: readonly string[],
  sourceCompId: string
): string[] {
  if (allowMultiOrg && selectedCompIds.length) {
    return [...selectedCompIds]
  }
  return sourceCompId ? [sourceCompId] : []
}

export function resolveQueryResetAction(applied: QueryFilterMap): 'clearDraft' | 'reload' {
  return hasAppliedFilters(applied) ? 'reload' : 'clearDraft'
}

export function countQueryActiveFilters(applied: QueryFilterMap): number {
  return Object.keys(normalizeFilters(applied)).length
}

export function isQueryFiltersDirty(draft: QueryFilterMap, applied: QueryFilterMap): boolean {
  return filtersDirty(draft, applied)
}

export function normalizeQueryFilters(filters: QueryFilterMap): Record<string, string> {
  return normalizeFilters(filters)
}

export function computeQueryTableMaxHeight(opts: QueryPanelHeightOptions): string {
  // 对齐填报工作台：单行顶卡 + 块工具栏 + 分页条基础占用约 332px，再按可视区块累加
  let offset = 332
  if (opts.hasTabs) offset += 48
  if (opts.hasFixedParams) offset += 36
  if (opts.hasMultiOrgAlert) offset += 48
  if (opts.hasVisibleFilters) offset += 68
  return `max(320px, calc(100vh - ${offset}px))`
}
