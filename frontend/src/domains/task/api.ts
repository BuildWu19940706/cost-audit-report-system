import { httpGet, httpPatch, httpPost } from '../../shared/http/http.ts'
import type { Gid } from '../../shared/types/index.ts'
import type {
  BindingOptions, BindingPatch, BindingRow, MaterialInput, MigrationPreview,
  TaskScope, TemplateOption, VersionCopy
} from './types.ts'

export const taskApi = {
  // @feature task-scope @rule S01
  scopes: (task: Gid) => httpGet<TaskScope[]>(`/tasks/${task}/scopes`),
  updateScope: (task: Gid, comp: string, body: Pick<TaskScope, 'published' | 'locked'>) =>
    httpPatch<void>(`/tasks/${task}/scopes/${encodeURIComponent(comp)}`, body),

  // @feature data-version @rule V01
  copy: (task: Gid, body: VersionCopy) =>
    httpPost<{ copiedInstances: number; copiedRows: number }>(`/tasks/${task}/data-versions/copy`, body),
  freeze: (version: Gid, frozen: boolean) =>
    httpPost<void>(`/data-versions/${version}/${frozen ? 'freeze' : 'unfreeze'}`),
  setProfile: (version: Gid, body: { fetchProfileGid: Gid | null }) =>
    httpPatch<void>(`/data-versions/${version}/fetch-profile`, body),

  // @feature binding @rule AT03
  bindings: (task: Gid) => httpGet<BindingRow[]>(`/tasks/${task}/bindings`),
  templates: () => httpGet<TemplateOption[]>('/templates'),
  createMaterial: (task: Gid, body: MaterialInput) => httpPost<void>(`/tasks/${task}/materials`, body),
  bind: (task: Gid, body: BindingOptions & { sourceIndexGid: Gid }) =>
    httpPost<void>(`/tasks/${task}/bindings`, body),
  patch: (binding: Gid, body: BindingPatch) => httpPatch<void>(`/bindings/${binding}`, body),

  // @feature binding @rule AT61
  preview: (binding: Gid, body: { targetVersionGid: Gid }) =>
    httpPost<MigrationPreview>(`/bindings/${binding}/preview`, body),
  adopt: (binding: Gid, body: { migrationGid: Gid }) =>
    httpPost<{ migratedInstances: number; queryOnly: boolean }>(`/bindings/${binding}/adopt`, body)
}
