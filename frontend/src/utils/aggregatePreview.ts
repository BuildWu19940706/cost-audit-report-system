// @feature aggregate @rule H06
export interface AggregatePreviewRow {
  compId: string
  compName: string
  status: string
}

interface PreviewSource {
  compId?: string
  compName?: string
  status?: string
  businessState?: string
  reason?: string
}

interface AggregatePreview {
  eligibleSources?: PreviewSource[]
  missingSources?: PreviewSource[]
}

const ELIGIBLE_STATUS_LABELS: Record<string, string> = {
  NO_BUSINESS: '已声明无相关业务',
  HAS_DATA: '正常数据'
}

// @feature aggregate @rule H06
export function aggregatePreviewRows(preview: AggregatePreview | null | undefined): AggregatePreviewRow[] {
  if (!preview || typeof preview !== 'object') return []

  const rows: AggregatePreviewRow[] = []

  for (const source of Array.isArray(preview.eligibleSources) ? preview.eligibleSources : []) {
    if (!source) continue
    const raw = source.businessState ?? source.status
    const status = (raw === 'NO_BUSINESS' || raw === 'HAS_DATA')
      ? ELIGIBLE_STATUS_LABELS[raw]
      : '状态未知'
    rows.push({
      compId: source.compId as string,
      compName: source.compName as string,
      status
    })
  }

  for (const source of Array.isArray(preview.missingSources) ? preview.missingSources : []) {
    if (!source) continue
    rows.push({
      compId: source.compId as string,
      compName: source.compName as string,
      status: source.reason as string
    })
  }

  return rows
}
