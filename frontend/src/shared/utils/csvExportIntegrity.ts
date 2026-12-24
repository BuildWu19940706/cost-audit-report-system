// CSV 全量导出的跨期/版本一致性纯辅助函数（封堵 P0-01 分份明细 CSV 错期交付）
// 覆盖规则：G1 —— 跨页拉取期间期别漂移、数据修订变更或单位切换必须立即中止导出，绝不输出跨期拼接脏文件。

export interface CsvExportSnapshot {
  /** 导出发起时锁定的资料实例主键（防止中途切换单位混行） */
  relUnitGid: string
  /** 导出发起时锁定的数据块 key */
  blockKey: string
  /** 导出发起时锁定的期间 key（分份资料为 YEAR:2023 等，整期资料为 TASK_PERIOD） */
  periodKey: string
  /** 导出发起时锁定的数据修订号 */
  dataRev: number
}

export interface CsvExportPageResult {
  /** 服务端返回的资料实例主键（应与快照一致） */
  relUnitGid?: string | null
  /** 服务端返回的数据块 key（应与快照一致） */
  blockKey?: string | null
  /** 服务端返回的期间 key（必须与快照一致，否则发生期别漂移） */
  periodKey?: string | null
  /** 服务端返回的数据修订号（必须与快照一致，否则中途有人改数） */
  dataRev?: number | null
}

/** 单页返回与导出快照的不一致提示；一致时返回 null（唯一判断来源，避免重复判定逻辑）。 */
export function describeCsvPageMismatch(
  snapshot: CsvExportSnapshot,
  page: CsvExportPageResult
): string | null {
  if (page.relUnitGid !== snapshot.relUnitGid) {
    return `导出中止：资料实例在导出期间由「${snapshot.relUnitGid}」切换为「${page.relUnitGid ?? '空'}」，请刷新后重试`
  }
  if (page.blockKey !== snapshot.blockKey) {
    return `导出中止：数据块在导出期间由「${snapshot.blockKey}」切换为「${page.blockKey ?? '空'}」，请刷新后重试`
  }
  if (page.periodKey !== snapshot.periodKey) {
    return `导出中止：数据期别在导出期间由「${snapshot.periodKey}」漂移为「${page.periodKey ?? '空'}」，请刷新后重试`
  }
  if (page.dataRev !== snapshot.dataRev) {
    return `导出中止：数据在导出期间被修改（修订 #${snapshot.dataRev} → #${page.dataRev ?? '空'}），请刷新后重试`
  }
  return null
}

/** 单页返回是否与导出快照一致。 */
export function isCsvPageConsistent(snapshot: CsvExportSnapshot, page: CsvExportPageResult): boolean {
  return describeCsvPageMismatch(snapshot, page) === null
}

export interface CsvDetailPage<TRow> extends CsvExportPageResult {
  rows: TRow[]
  total: number
}

export type CsvDetailFetcher<TRow> = (pageNum: number, pageSize: number) => Promise<CsvDetailPage<TRow>>

/**
 * 按快照跨页拉取明细全量行：逐页校验 relUnitGid / blockKey / periodKey / dataRev 一致，
 * 任一分页发生漂移或改数立即抛错中止（不产出任何下载数据）。
 */
export async function collectAllDetailRows<TRow>(
  snapshot: CsvExportSnapshot,
  fetchPage: CsvDetailFetcher<TRow>,
  pageSize = 5000
): Promise<TRow[]> {
  const allRows: TRow[] = []
  for (let page = 1; ; page++) {
    const res = await fetchPage(page, pageSize)
    if (!isCsvPageConsistent(snapshot, res)) {
      throw new Error(describeCsvPageMismatch(snapshot, res) || '导出中止：数据在导出期间发生变化，请刷新后重试')
    }
    const chunk = res.rows || []
    allRows.push(...chunk)
    const total = Number(res.total ?? allRows.length)
    if (!chunk.length || allRows.length >= total) break
  }
  return allRows
}
