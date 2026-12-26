import { computed, onScopeDispose, ref, shallowRef, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { useContextStore } from '../../../stores/context.store'
import { useAuthStore } from '../../../stores/auth.store'
import { useMetaStore } from '../../../stores/meta.store'
import { collectMappingIssues } from '../../fetch/utils/fetchMapping'
import { templateApi as api } from '../api'
import type { Id, TemplateSummary, VersionSummary, CheckIssue } from '../types'
import { hasUnsavedChanges, publishWarnings, loadedDraft, saveResult, type Draft } from './draft'

interface DesignerOptions {
  visible: boolean
  versionGid: Id | null
}

// @feature template-designer @rule M04
export function useTemplateDesigner(
  props: DesignerOptions,
  emit: (event: 'saved' | 'published') => void,
  flushForms: () => void
) {
  const auth = useAuthStore()
  const meta = useMetaStore()
  const context = useContextStore()
  const state = shallowRef<Draft>()
  const pendingBySource = ref<Record<string, boolean>>({})
  const editingVer = computed(() => state.value?.version)
  const hasPendingForm = computed(() => Object.values(pendingBySource.value).some(Boolean))
  const dirty = computed(() => hasUnsavedChanges(!!state.value?.dirty, pendingBySource.value))
  const versions = ref<VersionSummary[]>([])
  const catalog = shallowRef<TemplateSummary[]>([])
  const checkVisible = ref(false)
  const checkIssues = ref<CheckIssue[]>([])
  const busy = ref(false)
  let generation = 0
  const activeBlockIdx = ref(0)
  const activeTab = ref('fields')
  const currentBlock = computed(() => editingVer.value?.blocks?.[activeBlockIdx.value])
  const hasDraftVersion = computed(() => versions.value.some((v) => v.versionState === 'DRAFT'))
  const dialogTitle = computed(() =>
    editingVer.value
      ? `模板多块可视化设计器：${editingVer.value.tmplName}（V${editingVer.value.versionNo} · ${editingVer.value.versionState === 'DRAFT' ? '草稿' : '已发布只读'}）`
      : '模板设计器'
  )

  function discard() {
    pendingBySource.value = {}
    if (state.value?.dirty) state.value = { ...state.value, dirty: false }
  }
  const unregister = context.registerDirtyGuard({
    id: 'template-designer',
    isDirty: () => dirty.value,
    label: () => editingVer.value?.tmplName || '模板草稿',
    onDiscard: discard
  })
  watch(dirty, value => context.setUnsaved(value, editingVer.value?.tmplName || '模板草稿'), { flush: 'sync' })
  onScopeDispose(() => {
    generation++
    unregister()
    if (dirty.value) context.setUnsaved(false)
  })

  function update(next: Draft) {
    if (!editingVer.value || editingVer.value.readOnly || next.version.tmplVersionGid !== editingVer.value.tmplVersionGid) return
    state.value = next
  }
  function setPending(source: string, pending: boolean) {
    if (!editingVer.value || editingVer.value.readOnly) {
      if (pendingBySource.value[source]) {
        const next = { ...pendingBySource.value }
        delete next[source]
        pendingBySource.value = next
      }
      return
    }
    if (!!pendingBySource.value[source] === pending) return
    pendingBySource.value = { ...pendingBySource.value, [source]: pending }
  }

  async function loadVersion(id: Id) {
    const request = ++generation
    busy.value = true
    try {
      const version = await api.version(id)
      if (request !== generation) return
      const [history, templates] = await Promise.all([api.versions(version.tmplGid), api.list()])
      if (request !== generation) return
      versions.value = history || []
      catalog.value = templates || []
      pendingBySource.value = {}
      state.value = loadedDraft(version)
      activeBlockIdx.value = 0
      activeTab.value = version.blocks.length ? 'fields' : 'blocks'
      checkVisible.value = false
    } finally {
      if (request === generation) busy.value = false
    }
  }

  watch(
    () => [props.visible, props.versionGid, auth.currentUsername] as const,
    async ([visible, id]) => {
      generation++
      pendingBySource.value = {}
      state.value = undefined
      if (visible && id) await Promise.all([meta.ensureDesignerMetaLoaded(), loadVersion(id)])
    },
    { immediate: true }
  )

  watch([activeTab, activeBlockIdx], ([tab], [, prevBlockIdx]) => {
    if (prevBlockIdx !== activeBlockIdx.value) {
      pendingBySource.value = {}
    } else {
      if (tab !== 'rules') setPending('rules', false)
      if (tab !== 'fetch') setPending('fetch', false)
    }
  })

  watch(activeBlockIdx, () => {
    const blk = currentBlock.value
    if (!blk) return
    // 切换数据块时确保当前页签在目标块有效，避免停留在专属页签造成白屏
    const invalidForBlock =
      ((activeTab.value === 'items' || activeTab.value === 'grid') && blk.tableType !== 'DIMENSION') ||
      (activeTab.value === 'storage' && blk.tableType !== 'DETAIL') ||
      (activeTab.value === 'interface' && blk.tableType !== 'QUERY') ||
      ((activeTab.value === 'rules' || activeTab.value === 'fetch') && blk.tableType === 'QUERY')
    if (invalidForBlock) {
      activeTab.value = 'fields'
    }
  })

  async function onSwitchVersion(id: string) {
    if (busy.value) return
    const previous = state.value
    if (dirty.value && !(await context.confirmLeaveIfDirty('切换模板版本'))) return
    try {
      await loadVersion(id)
    } catch (error) {
      // 确认切换后若目标版本加载失败，恢复仍显示的本地草稿及离开拦截。
      if (previous?.version === editingVer.value) state.value = previous
      throw error
    }
  }

  async function createAdjustmentDraft() {
    if (busy.value || !editingVer.value) return
    const { tmplGid, tmplVersionGid, versionNo } = editingVer.value
    const request = generation
    busy.value = true
    try {
      const draft = await api.newDraft(tmplGid, tmplVersionGid)
      if (request !== generation) return
      ElMessage.success(`已基于 V${versionNo} 创建调整草稿 V${draft.versionNo}`)
      await loadVersion(draft.tmplVersionGid)
      emit('saved')
    } finally {
      if (request === generation) busy.value = false
    }
  }

  /** 落库前汇总检查取数映射与接口契约，返回 false 表示用户选择返回修改。 */
  async function confirmMappingIssuesBeforeSave(): Promise<boolean> {
    const issues = collectMappingIssues(editingVer.value?.blocks || [], meta.resources || [])
    if (!issues.length) return true
    const detail = issues
      .slice(0, 3)
      .map((i) => `${i.blockName || i.blockKey} · ${i.planName || i.planKey}：${i.sourceField || '（空）'}${i.type === 'EMPTY' ? ' 未选择' : ' 不在契约内'}`)
      .join('；')
    try {
      await ElMessageBox.confirm(
        `共 ${issues.length} 条取数映射的来源字段为空或不在接口契约内，保存后执行取数会把对应目标字段写成空值。${detail}${issues.length > 3 ? `；等 ${issues.length} 条` : ''}。是否继续保存草稿？`,
        '取数映射契约校验',
        { confirmButtonText: '继续保存', cancelButtonText: '返回修改', type: 'warning' }
      )
      return true
    } catch {
      return false
    }
  }

  // 同一轮保存、检查和发布共用快照，离开后忽略过期响应。
  // @feature template-publish @rule M17 @rule M18
  async function run(action: 'save' | 'check' | 'publish') {
    if (busy.value || !editingVer.value || editingVer.value.readOnly) return
    const request = generation
    busy.value = true
    try {
      flushForms()
      if (action === 'save' || dirty.value) {
        if (!await confirmMappingIssuesBeforeSave() || request !== generation) return
        const sent = state.value
        if (!sent) return
        const saved = await api.save(sent.version)
        if (request !== generation) return
        if (sent !== state.value) {
          update({ version: { ...editingVer.value, draftRev: saved.draftRev }, dirty: true })
          ElMessage.warning('保存期间有新修改，请再次保存')
          return
        }
        state.value = saveResult(sent, saved)
        ElMessage.success('模板草稿已保存到数据库')
        emit('saved')
      }
      if (action === 'save') return
      const version = editingVer.value
      const issues = await api.check(version.tmplVersionGid)
      if (request !== generation || version !== editingVer.value) return
      if (action === 'check' || issues.some(issue => issue.severity === 'BLOCKING')) {
        checkIssues.value = issues
        checkVisible.value = true
        return
      }
      try {
        await ElMessageBox.confirm(
          `${publishWarnings(issues)}确定将「${editingVer.value.tmplName}」V${editingVer.value.versionNo} 发布为不可变版本吗？发布后已有任务绑定不会自动升级，需在报送设置中预检换版。`,
          '发布确认',
          { confirmButtonText: '确认发布', cancelButtonText: '取消', type: 'info' }
        )
      } catch {
        return
      }
      if (request !== generation || version !== editingVer.value) return
      const pub = await api.publish(version)
      if (request !== generation) return
      state.value = loadedDraft(pub)
      ElMessage.success(`模板已发布为不可变版本 V${pub.versionNo}`)
      emit('published')
      const history = await api.versions(pub.tmplGid)
      if (request === generation) versions.value = history
    } catch (error) {
      if (request !== generation) return
      if (error && typeof error === 'object' && 'code' in error && error.code === 'REV_CONFLICT') {
        if (!state.value) return
        state.value = saveResult(state.value, 'REV_CONFLICT')
        ElMessage.warning('草稿版本冲突，已保留本地修改。请核对最新版本后再保存。')
        return
      }
      throw error
    } finally {
      if (request === generation) busy.value = false
    }
  }
  return {
    editingVer, currentBlock, activeBlockIdx, activeTab, dialogTitle, dirty, hasPendingForm, busy,
    versions, catalog, hasDraftVersion, checkVisible, checkIssues,
    update, setPending, discard, onSwitchVersion, createAdjustmentDraft,
    saveDraft: () => run('save'), checkDraft: () => run('check'), publishDraft: () => run('publish')
  }
}
