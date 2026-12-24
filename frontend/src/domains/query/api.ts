import { httpPost } from '../../shared/http/http.ts'
import { downloadFile } from '../../shared/http/download.ts'
import type { Gid } from '../../shared/types/index.ts'
import type { QueryPage, QueryResult } from './types.ts'

// @feature query-material @rule M11
export const queryApi = {
  execute: (gid: Gid, page: QueryPage) => httpPost<QueryResult>(`/materials/${gid}/query`, page),
  excel: (gid: Gid, data: QueryPage, fallbackFilename: string) =>
    downloadFile({ method: 'POST', url: `/materials/${gid}/query/export`, data, fallbackFilename }),

  // 全量导出只使用上次查询的条件，禁止带入分页或降级为当前页。
  // @feature query-material @rule AT87
  csv(gid: Gid, { blockKey, compIds, filters }: QueryPage, fallbackFilename: string) {
    return downloadFile({
      method: 'POST',
      url: `/materials/${gid}/query/export-csv`,
      data: { blockKey, compIds, filters },
      fallbackFilename
    })
  }
}
