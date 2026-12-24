import { ref } from 'vue'
import { defineStore } from 'pinia'
import { api } from '../api/client'
import type {
  EnumDict,
  ResourceItem,
  SystemFieldMeta,
  TemplateCountResult
} from '../shared/types'

/**
 * 系统只读元数据薄 Store（零 any）：
 * 按需缓存标准枚举字典、内置系统字段、资源目录与模板总数，不承载页面编辑草稿。
 */
export const useMetaStore = defineStore('meta', () => {
  const enums = ref<EnumDict[]>([])
  const systemFields = ref<SystemFieldMeta[]>([])
  const resources = ref<ResourceItem[]>([])
  const designerMetaLoaded = ref<boolean>(false)
  const templateCount = ref<number>(0)

  let designerMetaRequest: Promise<void> | null = null

  async function loadEnums(): Promise<void> {
    const list = await api.get<EnumDict[], EnumDict[]>('/meta/enums')
    enums.value = list ?? []
  }

  async function refreshTemplateCount(): Promise<void> {
    const result = await api.get<TemplateCountResult, TemplateCountResult>('/templates/count')
    templateCount.value = result?.count ?? 0
  }

  async function loadBaseMeta(): Promise<void> {
    await Promise.all([loadEnums(), refreshTemplateCount()])
  }

  async function ensureDesignerMetaLoaded(): Promise<void> {
    if (designerMetaLoaded.value) return
    if (designerMetaRequest) return designerMetaRequest

    const request = Promise.all([
      api.get<SystemFieldMeta[], SystemFieldMeta[]>('/meta/system-fields'),
      api.get<ResourceItem[], ResourceItem[]>('/resources')
    ])
      .then(([fields, resList]) => {
        if (designerMetaRequest !== request) return
        systemFields.value = fields ?? []
        resources.value = resList ?? []
        designerMetaLoaded.value = true
      })
      .finally(() => {
        if (designerMetaRequest === request) {
          designerMetaRequest = null
        }
      })

    designerMetaRequest = request
    await request
  }

  function resetDesignerMeta(): void {
    designerMetaRequest = null
    designerMetaLoaded.value = false
    systemFields.value = []
    resources.value = []
  }

  return {
    enums,
    systemFields,
    resources,
    designerMetaLoaded,
    templateCount,
    loadEnums,
    refreshTemplateCount,
    loadBaseMeta,
    ensureDesignerMetaLoaded,
    resetDesignerMeta
  }
})
