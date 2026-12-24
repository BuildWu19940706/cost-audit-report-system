import { httpGet } from '../http/http'
import type {
  AuthMeResponse, DataVersionSummary, EnumDict, Gid, OrgNode,
  ResourceItem, SystemFieldMeta, TaskSummary, TemplateCountResult
} from '../types'

const http = { get: httpGet }

// @feature write-guard
export const bootstrapApi = {
  enums() {
    return http.get<EnumDict[]>('/meta/enums')
  },
  templateCount() {
    return http.get<TemplateCountResult>('/templates/count')
  },
  systemFields() {
    return http.get<SystemFieldMeta[]>('/meta/system-fields')
  },
  resources() {
    return http.get<ResourceItem[]>('/resources')
  },
  me() {
    return http.get<AuthMeResponse>('/auth/me')
  },
  manageableOrgs() {
    return http.get<OrgNode[]>('/orgs/manageable')
  },
  orgTree() {
    return http.get<OrgNode[]>('/orgs/tree')
  },
  tasks() {
    return http.get<TaskSummary[]>('/tasks')
  },
  dataVersions(taskGid: Gid) {
    return http.get<DataVersionSummary[]>(`/tasks/${taskGid}/data-versions`)
  }
}
