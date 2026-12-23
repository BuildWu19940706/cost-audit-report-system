// CSV 全量导出的跨期/版本一致性纯辅助函数（封堵 P0-01 分份明细 CSV 错期交付）
// 覆盖规则：G1 —— 跨页拉取期间期别漂移或数据修订变更必须立即中止导出，绝不输出跨期拼接脏文件。

export interface CsvExportSnapshot {
  /** 导出发起时锁定的数据块 key */
  blockKey: string
  /** 导出发起时锁定的期间 key（分份资料为具体年度，整期资料为 TASK_PERIOD） */
  periodKey: string
  /** 导出发起时锁定的数据修订号 */
  dataRev: number
}

export interface CsvExportPageResult {
  /** 服务端返回的数据块 key（应与快照一致） */
  blockKey?: string | null
  /** 服务端返回的期间 key（必须与快照一致，否则发生期别漂移） */
  periodKey?: string | null
  /** 服务端返回的数据修订号（必须与快照一致，否则中途有人改数） */
  dataRev?: number | null
}

/** 单页返回是否与导出快照一致（期间未漂移且数据修订未变更）。 */
export function isCsvPageConsistent(
  snapshot: CsvExportSnapshot,
  page: CsvExportPageResult
): boolean {
  return page.periodKey === snapshot.periodKey && page.dataRev === snapshot.dataRev
}

/** 返回不一致的明确中文提示；一致时返回 null。 */
export function describeCsvPageMismatch(
  snapshot: CsvExportSnapshot,
  page: CsvExportPageResult
): string | null {
  if (page.periodKey !== snapshot.periodKey) {
    return `导出中止：数据期别在导出期间由「${snapshot.periodKey}」漂移为「${page.periodKey ?? '空'}」，请刷新后重试`
  }
  if (page.dataRev !== snapshot.dataRev) {
    return `导出中止：数据在导出期间被修改（修订 #${snapshot.dataRev} → #${page.dataRev ?? '空'}），请刷新后重试`
  }
  return null
}
