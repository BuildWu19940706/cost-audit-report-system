export type DetailFilters = Readonly<Record<string, string | null | undefined>>

// @feature fill-workspace @rule AT91
export function normalizeFilters(filters: DetailFilters): Record<string, string> {
  // 仅忽略全空白，保留精确匹配值的前后空格。
  return Object.fromEntries(
    Object.entries(filters).filter((entry): entry is [string, string] => Boolean(entry[1]?.trim()))
  )
}

export function hasAppliedFilters(applied: DetailFilters): boolean {
  return Object.keys(normalizeFilters(applied)).length > 0
}

export function filtersDirty(draft: DetailFilters, applied: DetailFilters): boolean {
  const next = normalizeFilters(draft)
  const current = normalizeFilters(applied)
  return Object.keys(next).length !== Object.keys(current).length ||
    Object.entries(next).some(([key, value]) => current[key] !== value)
}

export function serializeFilters(applied: DetailFilters): string | undefined {
  const filters = normalizeFilters(applied)
  return Object.keys(filters).length ? JSON.stringify(filters) : undefined
}

type FilterDecision =
  | { kind: 'cancel' | 'clearDraft' }
  | { kind: 'reload'; filters: Record<string, string> }

// @feature fill-workspace @rule AT91
export async function resolveFilterAction(
  action: 'query' | 'reset',
  draft: DetailFilters,
  applied: DetailFilters,
  confirmLeaveIfDirty: (target: string) => Promise<boolean>
): Promise<FilterDecision> {
  if (action === 'reset' && !hasAppliedFilters(applied)) return { kind: 'clearDraft' }
  const filters = action === 'query' ? normalizeFilters(draft) : {}
  const confirmed = await confirmLeaveIfDirty(action === 'query' ? '重新查询明细' : '重置筛选条件')
  return confirmed ? { kind: 'reload', filters } : { kind: 'cancel' }
}
