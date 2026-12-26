import { httpPost } from '../../shared/http/http.ts'
import { downloadFile } from '../../shared/http/download.ts'
import type { Gid } from '../../shared/types/index.ts'
import type { QueryExportRequest, QueryPage, QueryResult } from './types.ts'

// @feature query-material @rule M11 @rule AT100 @rule AT103 @rule AT106
export const queryApi = {
  execute: (gid: Gid, page: QueryPage) => httpPost<QueryResult>(`/materials/${gid}/query`, page),

  excel: (gid: Gid, data: QueryExportRequest | QueryPage, fallbackFilename: string) =>
    downloadFile({
      method: 'POST',
      url: `/materials/${gid}/query/export`,
      data: 'exportScope' in data ? data : { ...data, exportScope: 'FILTERED' },
      fallbackFilename
    }),

  // @feature query-material @rule AT87 @rule AT103 @rule AT105 @rule AT106
  csv(gid: Gid, data: QueryExportRequest | QueryPage, fallbackFilename: string) {
    const scope = 'exportScope' in data ? data.exportScope : 'FILTERED'
    const payload: Record<string, unknown> = {
      blockKey: data.blockKey,
      compIds: data.compIds,
      filters: scope === 'ALL' ? {} : data.filters,
      exportScope: scope
    }
    if (scope === 'CURRENT_PAGE') {
      payload.pageNum = data.pageNum
      payload.pageSize = data.pageSize
      if ('pageSnapshotId' in data && data.pageSnapshotId) {
        payload.pageSnapshotId = data.pageSnapshotId
      }
    }
    return downloadFile({
      method: 'POST',
      url: `/materials/${gid}/query/export-csv`,
      data: payload,
      fallbackFilename
    })
  }
}
