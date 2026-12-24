import type { Gid } from '../../shared/types/index.ts'

export interface FetchRoute {
  tmplGid: Gid
  blockKey: string
  planKey: string
  extraParams: Record<string, unknown>
}

export interface RouteDraft {
  tmplGid: Gid | null
  blockKey: string
  planKey: string
  _targetKey: string
  _extraParamsText: string
}

export interface FetchProfileInput {
  profileCode: string
  profileName: string
  description: string
  enabled: boolean
  items: FetchRoute[]
}

export interface FetchProfile extends Omit<FetchProfileInput, 'items'> {
  profileGid: Gid
  itemCount: number
  boundVersionCount: number
}

export interface TemplateBlock {
  tmplGid: Gid
  tmplName: string
  blockKey: string
  blockName: string
  routable: boolean
  draftPlanCount?: number
  draftVersionNo?: number
  defaultPlanKey?: string
  rules: {
    planKey: string
    planName: string
    resourceCode: string
    resourceName: string
    isDefault?: boolean
  }[]
}
