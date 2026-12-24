import type { Gid } from '../../shared/types/index.ts'

export interface TaskScope {
  sourceCompId: string
  compName: string
  compCode: string
  published: boolean
  locked: boolean
}

export interface TemplateOption {
  tmplCode: string
  tmplName: string
  primaryTableType: string
  queryOnly: boolean
  latestVersionGid?: Gid
  latestVersionNo?: number
  blockCount: number
}

export interface BindingOptions {
  tmplVersionGid: Gid
  scopeCompIds: string[]
  requireValidation: boolean
  allowProxyFill: boolean
}

export interface MaterialInput extends BindingOptions {
  costMonitorId: string
  materialName: string
  labelName: string
}

export interface BindingRow extends Partial<BindingOptions> {
  sourceIndexGid: Gid
  bindingGid?: Gid
  latestVersionGid?: Gid
  costMonitorId: string
  materialName: string
  tmplName?: string
  versionNo?: number
  latestVersionNo?: number
  blockCount?: number
  blockNames?: string[]
  hasNewerVersion: boolean
  queryOnly: boolean
  isComAnn: boolean
  hasBusinessData: boolean
}

export type BindingPatch = Partial<Pick<BindingRow,
  'requireValidation' | 'allowProxyFill' | 'scopeCompIds' | 'isComAnn'>>

export interface MigrationPreview {
  migrationGid: Gid
  canAdopt: boolean
  queryOnly: boolean
  riskSummary: string
  fromVersionNo: number
  toVersionNo: number
  affectedInstanceCount: number
  approvalResetCount: number
  affectedVersionNames: string[]
  scopeOrgNames: string[]
  applicableOrgNames: string[]
  frozenBlockers: { versionName: string; sourceCompId: string; reason: string }[]
  ruleRefBlockers: string[]
  diff?: { notes: string[] }
}

export interface VersionCopy {
  fromVersionGid: Gid
  calVersion: string
  versionName: string
  detailDesc: string
  fetchProfileGid: Gid
}
