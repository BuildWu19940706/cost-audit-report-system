import { httpDelete, httpGet, httpPost, httpPut } from '../../shared/http/http.ts'
import type { Gid } from '../../shared/types/index.ts'
import type { FetchProfile, FetchProfileInput, TemplateBlock } from './types.ts'

// @feature fetch @rule AT79
export const fetchApi = {
  list: () => httpGet<FetchProfile[]>('/fetch-profiles'),
  blocks: () => httpGet<TemplateBlock[]>('/fetch-profiles/template-blocks'),
  detail: (gid: Gid) => httpGet<FetchProfileInput & { profileGid: Gid }>(`/fetch-profiles/${gid}`),
  create: (body: FetchProfileInput) => httpPost<void>('/fetch-profiles', body),
  update: (gid: Gid, body: FetchProfileInput) => httpPut<void>(`/fetch-profiles/${gid}`, body),
  remove: (gid: Gid) => httpDelete<void>(`/fetch-profiles/${gid}`)
}
