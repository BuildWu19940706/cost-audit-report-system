import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref, watch, type Ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import type {
  BulkPatchPayload,
  CellPatch,
  GridRow,
  GridRowDeletePayload
} from '../../../shared/report-grid/types.ts'
import {
  type BlockExportFormat,
  type BlockExportScope,
  computeRowNoStart,
  isDetailBlock,
  isDimensionBlock,
  isMultiOrgAllowed,
  shouldShowReportingOrgColumn,
  shouldShowRowNo
} from '../../../shared/report-grid/blockDisplayPolicy.ts'
import { confirmAction } from '../../../shared/utils/confirmAction.ts'
import { useAuthStore } from '../../../stores/auth.store.ts'
import { useContextStore } from '../../../stores/context.store.ts'
import { useMetaStore } from '../../../stores/meta.store.ts'
import {
  calculateMaterial,
  freezeMaterial,
  getMaterialDetail,
  getMultiOrgData,
  reopenMaterial,
  reviewCopiedAggregation,
  saveBlock,
  saveMultiOrgBlock,
  setBusinessState,
  submitMaterial,
  unfreezeMaterial,
  validateMaterial,
  withdrawMaterial
} from '../api.ts'
import type {
  BlockFixedParam,
  BlockStateInfo,
  FillBlockColumn,
  FillBlockSchema,
  FillRow,
  MaterialDetail,
  MultiOrgUnitRev,
  ValidateIssueItem,
  ValidateResponse,
  WorkspaceExportMode
} from '../types.ts'
import { createBlockTabGuard } from './blockTabMeta.ts'
import {
  filtersDirty as areFiltersDirty,
  hasAppliedFilters,
  resolveFilterAction,
  serializeFilters
} from './detailFilterState.ts'
import { getErrorMessage } from './errorMessage.ts'
import { useBlockDraft } from './useBlockDraft.ts'
import { isAsyncJobForContext, useFetchExecution } from './useFetchExecution.ts'
import { useWorkspaceContext } from './useWorkspaceContext.ts'
import { useWorkspaceExport } from './useWorkspaceExport.ts'
import {
  buildUnitSwitchNavigation,
  mayEditSourceRow,
  evaluateUnsavedTransferGuard,
  type WorkspaceDataTransferAction
} from './workspaceGuards.ts'

export interface ReportGridExposed {
  focusCell: (rowKeyOrId: string, fieldKeyOrCode: string) => Promise<void> | void
}

/**
 * 填报工作台核心编排 Composable：
 * 组合 `useWorkspaceContext`（G7 防串页）、`useBlockDraft`（受控补丁/冲突保留/脏守卫）、
 * `useWorkspaceExport`（G1 跨期 CSV 与二进制下载错误还原）与 `useFetchExecution`（G3 异步轮询）。
 */
// @feature fill-workspace @rule AT09 @rule AT68 @rule AT73 @rule AT80 @rule AT84
export function useMaterialWorkspace(gridRef: Ref<ReportGridExposed | null>) {
  const route = useRoute()
  const router = useRouter()
  const authStore = useAuthStore()
  const contextStore = useContextStore()
  const metaStore = useMetaStore()

  const relUnitGid = computed(() => String(route.params.relUnitGid ?? ''))
  const detail = ref<MaterialDetail | null>(null)
  const loadingDetail = ref(true)
  const loadError = ref('')
  const activeBlockKey = computed(() => detail.value?.activeBlockKey ?? '')
  const activePeriodKey = ref('')

  const savingBlock = ref(false)
  const calculating = ref(false)
  const validating = ref(false)
  const submitting = ref(false)
  const withdrawing = ref(false)
  const updatingNoBusiness = ref(false)
  const locatingIssue = ref(false)

  // 6 弹窗 + 1 抽屉按需挂载状态
  const fetchDialogVisible = ref(false)
  const aggDialogVisible = ref(false)
  const importDialogVisible = ref(false)
  const exportDialogVisible = ref(false)
  const noBusinessDialogVisible = ref(false)
  const approvalDialogVisible = ref(false)
  const approvalDialogMode = ref<'submit' | 'reopen' | 'history'>('submit')
  const valDrawerVisible = ref(false)
  const valResult = ref<ValidateResponse | null>(null)

  const selectedWorkspaceCompIds = ref<string[]>([])
  const blockOrgSelections = ref<Record<string, string[]>>({})
  const multiOrgUnitRevs = ref<Record<string, MultiOrgUnitRev>>({})
  const selectedRows = ref<FillRow[]>([])
  const showDetailFilters = ref(true)
  const detailFilters = reactive<Record<string, string>>({})
  const appliedFilters = ref<Record<string, string>>({})
  const detailPageNum = ref(1)
  const detailPageSize = ref(50)
  const detailServerTotal = ref(0)
  const hasWritableSource = ref(false)
  const currentPageSnapshotId = ref<string | undefined>(undefined)

  let retryParams: [string?, number?, number?] = []
  let pendingUnitSwitch: { gid: string; blockKey: string; compId: string } | undefined

  const activeBlock = computed<FillBlockSchema | null>(
    () => detail.value?.template?.blocks?.find((b) => b.blockKey === activeBlockKey.value) ?? null
  )

  const wsContext = useWorkspaceContext({ relUnitGid: relUnitGid.value })
  const exporter = useWorkspaceExport()
  const fetchExec = useFetchExecution()

  // D-07：仅当异步取数作业归属当前工作台上下文时才透传展示进度条，避免切单位/切块残留误导
  const isActiveJobForCurrentContext = computed(() =>
    isAsyncJobForContext(fetchExec.originWorkspaceKey.value, wsContext.getWorkspaceKey())
  )
  const currentContextActiveJob = computed(() =>
    isActiveJobForCurrentContext.value ? fetchExec.activeJob.value : null
  )
  const currentContextIsPollingJob = computed(
    () => isActiveJobForCurrentContext.value && fetchExec.isPollingJob.value
  )
  const currentContextJobStatus = computed(() =>
    isActiveJobForCurrentContext.value ? fetchExec.jobStatus.value : ('IDLE' as const)
  )
  const currentContextJobState = computed(() =>
    isActiveJobForCurrentContext.value ? fetchExec.jobState.value : ('PENDING' as const)
  )
  const currentContextJobError = computed(() =>
    isActiveJobForCurrentContext.value ? fetchExec.jobError.value : ''
  )

  const draft = useBlockDraft({
    dirtyGuard: {
      id: 'material-workspace-draft',
      label: () =>
        `${detail.value?.materialName || '当前资料'} / ${activeBlock.value?.blockName || '数据块'}`,
      registerDirtyGuard: contextStore.registerDirtyGuard,
      setUnsaved: contextStore.setUnsaved
    }
  })

  const workspaceBusy = computed(
    () =>
      loadingDetail.value ||
      savingBlock.value ||
      calculating.value ||
      validating.value ||
      submitting.value ||
      withdrawing.value ||
      updatingNoBusiness.value ||
      fetchExec.committing.value ||
      locatingIssue.value
  )

  const isDrilldownMode = computed(
    () => route.query.drilldown === '1' || Boolean(detail.value?.drilldownReadOnly)
  )
  const isQueryBlock = computed(() => activeBlock.value?.tableType === 'QUERY')
  const allowMultiOrg = computed(
    () => isDetailBlock(activeBlock.value) && isMultiOrgAllowed(activeBlock.value)
  )
  const multiOrgReadOnly = computed(
    () => allowMultiOrg.value && selectedWorkspaceCompIds.value.length > 1
  )
  const showReportingOrgColumn = computed(() =>
    shouldShowReportingOrgColumn(activeBlock.value, selectedWorkspaceCompIds.value.length)
  )
  const showRowNoColumn = computed(() => shouldShowRowNo(activeBlock.value))
  const rowNoStart = computed(() =>
    computeRowNoStart(detailPageNum.value, detailPageSize.value)
  )
  const siblingCompIds = computed<string[]>(() =>
    (detail.value?.siblingInstances ?? []).map((s) => s.compId)
  )

  // AT80 上级代填下级守卫 + AT111 虚拟穿透全程只读
  const proxyFillForbidden = computed(() => detail.value?.allowProxyFill === false)
  const selfCompId = computed(() => authStore.org?.compId || '')
  const proxyFillBlocked = computed(() => {
    if (isDrilldownMode.value) return false
    const d = detail.value
    if (!d || !proxyFillForbidden.value) return false
    if (!selfCompId.value) return Boolean(d.delegatedFill)
    return d.sourceCompId !== selfCompId.value
  })
  function rowProxyFillBlocked(row: GridRow): boolean {
    if (isDrilldownMode.value) return true
    if (!proxyFillForbidden.value) return false
    const self = selfCompId.value
    return Boolean(self && row.sourceCompId && row.sourceCompId !== self)
  }
  const canModifySourceRows = (row: GridRow): boolean =>
    mayEditSourceRow(isDrilldownMode.value, multiOrgReadOnly.value, row.sourceWritable) && !rowProxyFillBlocked(row)
  const selectedRowsBlocked = computed(() => selectedRows.value.some(row => !canModifySourceRows(row)))
  const proxyFillBlockedUnitNames = computed(() => {
    if (isDrilldownMode.value || !proxyFillForbidden.value || !selfCompId.value) return [] as string[]
    return (detail.value?.siblingInstances ?? [])
      .filter(
        (s) => s.compId !== selfCompId.value && selectedWorkspaceCompIds.value.includes(s.compId)
      )
      .map((s) => s.compName || s.compId)
  })

  const noBusinessDeclared = computed(() => detail.value?.businessState === 'NO_BUSINESS')
  const canEdit = computed(
    () =>
      !isDrilldownMode.value &&
      Boolean(detail.value?.writable) &&
      !multiOrgReadOnly.value &&
      !noBusinessDeclared.value
  )
  // 主实例冻结或禁代填时，其他单位的可写行仍可协同修改。
  const canModifyRows = computed(() => {
    if (isDrilldownMode.value || isQueryBlock.value) return false
    if (multiOrgReadOnly.value) return hasWritableSource.value
    return !proxyFillBlocked.value && Boolean(detail.value?.writable) && !noBusinessDeclared.value
  })
  const isPureQueryMaterial = computed(() => {
    const blks = detail.value?.template?.blocks ?? []
    return blks.length > 0 && blks.every((b) => b.tableType === 'QUERY')
  })

  const canShowSave = computed(() => !isDrilldownMode.value && !isQueryBlock.value)
  const canShowCalc = computed(() => {
    if (isDrilldownMode.value) return false
    const b = activeBlock.value
    if (!b || b.tableType === 'QUERY') return false
    return (b.rules ?? []).some((r) => r.rulePurpose === 'CALC')
  })
  const canShowValidate = computed(() => {
    if (isDrilldownMode.value || isPureQueryMaterial.value) return false
    if (detail.value?.requireValidation) return true
    for (const b of detail.value?.template?.blocks ?? []) {
      if (b.tableType === 'QUERY') continue
      if ((b.rules ?? []).some((r) => r.rulePurpose === 'VALIDATE')) return true
      if (!b.reportInfo?.presetTable) {
        if (
          (b.fields ?? []).some(
            (f) => f.required && !['ITEM_CODE', 'ITEM_NAME'].includes(String(f.role ?? ''))
          )
        ) {
          return true
        }
        if (
          (b.items ?? []).some((it) =>
            Object.values(it.cellConfig ?? {}).some((cc) => Boolean(cc?.required))
          )
        ) {
          return true
        }
      }
    }
    return false
  })
  const canShowFetch = computed(() => {
    if (isDrilldownMode.value) return false
    const b = activeBlock.value
    if (!b || b.tableType === 'QUERY') return false
    return (b.fetchPlans ?? []).length > 0
  })
  const canShowAggregate = computed(() => {
    if (isDrilldownMode.value) return false
    const b = activeBlock.value
    if (!b || b.tableType !== 'DIMENSION') return false
    return (
      Boolean(b.unitAggregation?.enabled) &&
      !b.unitAggregation?.forbidden &&
      !b.reportInfo?.presetTable
    )
  })
  const canShowMaterialExport = computed(
    () =>
      !isDrilldownMode.value &&
      (detail.value?.template?.blocks ?? []).some((blk) =>
        (blk.fields ?? []).some((field) => field.exportable !== false)
      )
  )
  const canShowBlockExport = computed(() =>
    (activeBlock.value?.fields ?? []).some((f) => f.visible !== false)
  )
  const hasDynamicHeaderExport = computed(() =>
    (detail.value?.template?.blocks ?? []).some((b) => b.reportInfo?.dynamicHeaderExport?.enabled)
  )
  const csvExportLabel = computed(() => {
    if (activeBlock.value?.tableType === 'DIMENSION') return '全量导出 CSV'
    return '普通导出 CSV'
  })
  const allowManualAdd = computed(
    () => !isDrilldownMode.value && activeBlock.value?.queryConfig?.allowManualAdd !== false
  )
  const excelImportPolicy = computed<'FULL' | 'UPDATE_ONLY' | 'DISABLED'>(() => {
    const b = activeBlock.value
    if (!b || b.tableType !== 'DETAIL') return 'FULL'
    const raw = b.queryConfig?.excelImportPolicy
    if (raw === 'FULL' || raw === 'UPDATE_ONLY' || raw === 'DISABLED') return raw
    return b.queryConfig?.allowExcelImport === false ? 'DISABLED' : 'FULL'
  })
  const canShowBlockImport = computed(
    () =>
      !isDrilldownMode.value &&
      Boolean(activeBlock.value) &&
      !isQueryBlock.value &&
      excelImportPolicy.value !== 'DISABLED'
  )
  const canImportInCurrentView = computed(() => {
    if (!canShowBlockImport.value) return false
    if (multiOrgReadOnly.value) return activeBlock.value?.tableType === 'DETAIL'
    return Boolean(detail.value?.writable) && !proxyFillBlocked.value && !noBusinessDeclared.value
  })
  const blockExcelExportLabel = computed(() => {
    if (!multiOrgReadOnly.value) return '下载标准回导文件'
    return activeBlock.value?.tableType === 'DETAIL' && excelImportPolicy.value !== 'DISABLED'
      ? '下载标准回导文件(多单位)'
      : '下载标准回导文件'
  })
  const blockExcelImportLabel = computed(() => {
    if (!multiOrgReadOnly.value) return '标准Excel回导'
    return activeBlock.value?.tableType === 'DETAIL'
      ? '标准Excel回导(多单位)'
      : '标准Excel回导(请切回单单位)'
  })
  const canShowBlankTemplate = computed(
    () =>
      !isDrilldownMode.value &&
      activeBlock.value?.tableType === 'DETAIL' &&
      canShowBlockExport.value &&
      excelImportPolicy.value === 'FULL' &&
      !multiOrgReadOnly.value
  )
  const canShowNoBusiness = computed(() => !isDrilldownMode.value && !isPureQueryMaterial.value)
  const canShowFreeze = computed(() => !isDrilldownMode.value && !isPureQueryMaterial.value)
  const canShowSubmit = computed(
    () => !isDrilldownMode.value && !isPureQueryMaterial.value && Boolean(detail.value?.writable)
  )
  const canShowWithdraw = computed(
    () =>
      !isDrilldownMode.value &&
      !isPureQueryMaterial.value &&
      ['MGMT_AUDIT', 'LEGAL_AUDIT'].includes(detail.value?.processNode ?? '')
  )
  const isDetailSelectable = computed(
    () =>
      !isDrilldownMode.value &&
      activeBlock.value?.tableType === 'DETAIL' &&
      Boolean(activeBlock.value?.queryConfig?.multiple)
  )
  const canShowBatchDelete = computed(() => isDetailSelectable.value && canModifyRows.value)
  const activeFixedParams = computed<BlockFixedParam[]>(() =>
    (activeBlock.value?.queryConfig?.fixedParams ?? []).filter(
      (fp) => fp?.paramKey && String(fp.paramKey).trim()
    )
  )
  const currentBlockState = computed<BlockStateInfo | undefined>(
    () => detail.value?.blockStates?.[activeBlockKey.value]
  )
  const activePeriodLabel = computed(
    () =>
      detail.value?.periods?.find((p) => p.periodKey === activePeriodKey.value)?.label ??
      activePeriodKey.value
  )

  const queryableFields = computed<FillBlockColumn[]>(() =>
    (activeBlock.value?.fields ?? []).filter((f) => Boolean(f.queryable))
  )
  const activeFilterCount = computed(() => Object.keys(appliedFilters.value).length)
  const filtersDirty = computed(() => areFiltersDirty(detailFilters, appliedFilters.value))

  function updateDetailFilter(payload: { key: string; value: string }): void {
    detailFilters[payload.key] = payload.value
  }

  function clearDetailFilters(): void {
    appliedFilters.value = {}
    Object.keys(detailFilters).forEach((k) => delete detailFilters[k])
  }

  const workspaceTableMaxHeight = computed(() => {
    let offset = 376 + 48 // 选项卡 40px + 下间距 8px
    if (activeBlock.value?.reportInfo?.instructions) offset += 44
    if (
      activeBlock.value?.tableType === 'DETAIL' &&
      queryableFields.value.length &&
      showDetailFilters.value
    ) {
      offset += 68
    }
    if (valResult.value) offset += 48
    return `max(320px, calc(100vh - ${offset}px))`
  })

  function isBlockingIssue(severity?: string): boolean {
    const s = String(severity || '').trim().toUpperCase()
    return s === 'BLOCKING' || s === 'ERROR'
  }
  const valBlockingCount = computed(() => {
    if (valResult.value?.blockingCount !== undefined) return Number(valResult.value.blockingCount)
    return (valResult.value?.issues ?? []).filter((i) => isBlockingIssue(i.severity)).length
  })
  const activeBlockIssueMap = computed<Record<string, string>>(() => {
    const map: Record<string, string> = {}
    if (multiOrgReadOnly.value) return map
    for (const iss of valResult.value?.issues ?? []) {
      if (iss.blockKey && iss.blockKey !== activeBlockKey.value) continue
      const rk = iss.itemKey || iss.recordKey || '*'
      const fk = iss.fieldKey || '*'
      map[`${rk}::${fk}`] = iss.message
    }
    return map
  })

  function buildMultiOrgParams(): URLSearchParams {
    const params = new URLSearchParams({
      blockKey: activeBlockKey.value,
      periodKey: detail.value?.periodKey || activePeriodKey.value || 'TASK_PERIOD'
    })
    selectedWorkspaceCompIds.value.forEach((id) => params.append('compIds', id))
    const filtersJson = serializeFilters(appliedFilters.value)
    if (filtersJson) params.set('filtersJson', filtersJson)
    return params
  }

  async function runAction(
    pending: Ref<boolean>,
    action: (isCurrent: () => boolean) => Promise<void>
  ): Promise<void> {
    if (workspaceBusy.value || loadError.value || !detail.value) return
    const originKey = wsContext.getWorkspaceKey()
    pending.value = true
    try {
      await action(() => wsContext.getWorkspaceKey() === originKey)
    } catch (err: unknown) {
      ElMessage.error(getErrorMessage(err))
    } finally {
      pending.value = false
    }
  }

  async function fetchMergedPage(
    pageNum: number,
    pageSize: number,
    seq: number
  ): Promise<boolean> {
    const params = buildMultiOrgParams()
    params.set('pageNum', String(pageNum))
    params.set('pageSize', String(pageSize))
    const merged = await getMultiOrgData(relUnitGid.value, params)
    if (!wsContext.isSeqCurrent(seq)) return false

    hasWritableSource.value = (merged.rows ?? []).some(canModifySourceRows)
    draft.resetFromServer(merged.rows ?? [], { multiOrg: true })
    multiOrgUnitRevs.value = merged.unitRevs ?? {}
    detailServerTotal.value = merged.total
    detailPageNum.value = merged.pageNum
    detailPageSize.value = merged.pageSize
    currentPageSnapshotId.value = merged.pageSnapshotId
    selectedRows.value = []
    return true
  }

  async function loadDetail(
    blockKey?: string,
    targetPageNum?: number,
    targetPageSize?: number,
    mergedOnly = false
  ): Promise<boolean> {
    const gid = relUnitGid.value
    const reqBlockKey = blockKey || activeBlockKey.value || ''
    wsContext.updateContext({
      relUnitGid: gid,
      blockKey: reqBlockKey,
      periodKey: activePeriodKey.value,
      compIds: selectedWorkspaceCompIds.value
    })
    const seq = wsContext.currentSeq.value

    retryParams = [blockKey, targetPageNum, targetPageSize]
    loadingDetail.value = true
    loadError.value = ''

    try {
      if (mergedOnly) {
        return await fetchMergedPage(targetPageNum ?? 1, targetPageSize ?? detailPageSize.value, seq)
      }

      const reqPageNum = targetPageNum ?? 1
      const knownBlk = (detail.value?.template?.blocks ?? []).find((b) => b.blockKey === reqBlockKey)
      const knownNoPagination =
        knownBlk?.tableType === 'DETAIL' && knownBlk?.queryConfig?.pagination === false
      const reqPageSize =
        targetPageSize ??
        (knownNoPagination
          ? 5000
          : (knownBlk?.queryConfig?.defaultPageSize ?? (detailPageSize.value || 50)))

      const filtersJson = multiOrgReadOnly.value ? undefined : serializeFilters(appliedFilters.value)
      let res = await getMaterialDetail(gid, {
        openWorkspace: !detail.value && !isDrilldownMode.value ? true : undefined,
        filtersJson,
        blockKey: reqBlockKey || undefined,
        periodKey: activePeriodKey.value || undefined,
        pageNum: reqPageNum,
        pageSize: reqPageSize
      })
      if (!wsContext.isSeqCurrent(seq)) return false

      const loadedBlk = (res.template?.blocks ?? []).find((b) => b.blockKey === res.activeBlockKey)
      if (loadedBlk?.tableType === 'DETAIL' && targetPageSize === undefined) {
        const noPag = loadedBlk.queryConfig?.pagination === false
        const desiredSize = noPag ? 5000 : Number(loadedBlk.queryConfig?.defaultPageSize || 50)
        if (
          desiredSize !== reqPageSize &&
          (noPag ? Number(res.data?.total ?? 0) > reqPageSize : desiredSize !== reqPageSize)
        ) {
          res = await getMaterialDetail(gid, {
            filtersJson,
            blockKey: res.activeBlockKey,
            periodKey: activePeriodKey.value || res.periodKey || undefined,
            pageNum: reqPageNum,
            pageSize: desiredSize
          })
          if (!wsContext.isSeqCurrent(seq)) return false
        }
      }

      detail.value = res
      activePeriodKey.value = res.periodKey

      const remembered = blockOrgSelections.value[res.activeBlockKey]
      const available = (res.siblingInstances ?? []).map((s) => s.compId)
      let defaultMultiIds = available
      if (
        isDrilldownMode.value &&
        typeof route.query.compIds === 'string' &&
        route.query.compIds.trim()
      ) {
        const scoped = route.query.compIds
          .split(',')
          .map((s) => s.trim())
          .filter((id) => available.includes(id))
        if (scoped.length) defaultMultiIds = scoped
      }
      const ids = allowMultiOrg.value
        ? (remembered || defaultMultiIds).filter((id) => available.includes(id))
        : []
      selectedWorkspaceCompIds.value = ids.length ? ids : [res.sourceCompId]

      wsContext.syncResolvedMeta({
        relUnitGid: String(res.relUnitGid),
        tmplVersionGid: String(res.tmplVersionGid),
        blockKey: res.activeBlockKey,
        periodKey: res.periodKey,
        compIds: selectedWorkspaceCompIds.value
      })

      if (ids.length === 1 && ids[0] !== res.sourceCompId) {
        await onWorkspaceOrgSingleChange(ids[0])
        return false
      }
      if (allowMultiOrg.value) {
        blockOrgSelections.value[res.activeBlockKey] = [...selectedWorkspaceCompIds.value]
      }

      draft.resetFromServer(res.data?.rows ?? [], { multiOrg: false })
      detailServerTotal.value = Number(res.data?.total ?? res.data?.rows?.length ?? 0)
      detailPageNum.value = Number(res.data?.pageNum ?? reqPageNum)
      currentPageSnapshotId.value = res.data?.pageSnapshotId ?? res.pageSnapshotId
      const blkDefaultSize = activeBlock.value?.queryConfig?.defaultPageSize ?? 50
      detailPageSize.value =
        targetPageSize ??
        (activeBlock.value?.tableType === 'DETAIL'
          ? Number(res.data?.pageSize ?? blkDefaultSize)
          : blkDefaultSize)
      selectedRows.value = []

      if (multiOrgReadOnly.value) {
        const size =
          loadedBlk?.queryConfig?.pagination === false && !targetPageSize
            ? 10000
            : detailPageSize.value
        return await fetchMergedPage(reqPageNum, size, seq)
      }
      return true
    } catch (err: unknown) {
      if (wsContext.isSeqCurrent(seq)) {
        loadError.value = getErrorMessage(err, '请稍后重试')
      }
      return false
    } finally {
      if (wsContext.isSeqCurrent(seq)) {
        loadingDetail.value = false
      }
    }
  }

  function retryDetail(): Promise<boolean> {
    return loadDetail(...retryParams)
  }

  // @feature fill-workspace @rule AT71
  const onSelectBlockChange = createBlockTabGuard({
    activeBlockKey,
    busy: workspaceBusy,
    dirty: draft.isDirty,
    context: wsContext,
    confirmLeave: () => contextStore.confirmLeaveIfDirty('切换数据块'),
    select: (key) => {
      clearDetailFilters()
      return loadDetail(key)
    }
  })

  async function onPeriodChange(nextPeriodKey: string): Promise<void> {
    if (!nextPeriodKey || nextPeriodKey === activePeriodKey.value) return
    if (!(await contextStore.confirmLeaveIfDirty('切换期间'))) return
    activePeriodKey.value = nextPeriodKey
    valResult.value = null
    clearDetailFilters()
    await loadDetail(activeBlockKey.value, 1)
  }

  async function onWorkspaceOrgSingleChange(compId: string): Promise<void> {
    const target = (detail.value?.siblingInstances ?? []).find((s) => s.compId === compId)
    if (!target || String(target.relUnitGid) === relUnitGid.value) return
    if (!(await contextStore.confirmLeaveIfDirty(`切换到「${target.compName}」`))) return
    pendingUnitSwitch = {
      gid: String(target.relUnitGid),
      blockKey: activeBlockKey.value,
      compId
    }
    try {
      const targetNav = buildUnitSwitchNavigation(
        target.relUnitGid,
        isDrilldownMode.value,
        route.query as Record<string, unknown>
      )
      await router.push(targetNav)
    } finally {
      pendingUnitSwitch = undefined
    }
  }

  async function onWorkspaceOrgMultiChange(compIds: string[]): Promise<void> {
    if (!detail.value) return
    const ids = compIds.length ? compIds : [detail.value.sourceCompId]
    if (ids.length === 1 && ids[0] !== detail.value.sourceCompId) {
      await onWorkspaceOrgSingleChange(ids[0])
      return
    }
    if (
      ids.length === selectedWorkspaceCompIds.value.length &&
      ids.every((id) => selectedWorkspaceCompIds.value.includes(id))
    ) {
      return
    }
    if (!(await contextStore.confirmLeaveIfDirty('切换查看单位'))) return
    selectedWorkspaceCompIds.value = ids
    blockOrgSelections.value[activeBlockKey.value] = [...ids]
    if (ids.length === 1) {
      await loadDetail(activeBlockKey.value, 1)
      return
    }
    await loadDetail(activeBlockKey.value, 1, detailPageSize.value, true)
  }

  // @feature fill-workspace @rule AT91
  async function handleFilterAction(action: 'query' | 'reset'): Promise<void> {
    if (workspaceBusy.value) return
    const decision = await resolveFilterAction(
      action, detailFilters, appliedFilters.value, contextStore.confirmLeaveIfDirty
    )
    if (decision.kind === 'cancel') return
    if (action === 'reset') clearDetailFilters()
    if (decision.kind !== 'reload') return
    appliedFilters.value = decision.filters
    await loadDetail(activeBlockKey.value, 1, detailPageSize.value, multiOrgReadOnly.value)
  }

  async function onDetailPageChange(nextPageNum: number): Promise<void> {
    if (nextPageNum === detailPageNum.value) return
    if (!(await contextStore.confirmLeaveIfDirty('切换分页'))) return
    await loadDetail(activeBlockKey.value, nextPageNum, detailPageSize.value, multiOrgReadOnly.value)
  }

  async function onDetailPageSizeChange(nextPageSize: number): Promise<void> {
    if (!(await contextStore.confirmLeaveIfDirty('调整每页条数'))) return
    await loadDetail(activeBlockKey.value, 1, nextPageSize, multiOrgReadOnly.value)
  }

  // 受控表格补丁事件
  function onCellPatch(patch: CellPatch): void {
    if (canModifyRows.value) draft.applyCellPatch(patch)
  }
  function onBulkPatch(patches: CellPatch[]): void {
    if (canModifyRows.value) draft.applyBulkPatches(patches)
  }
  function onPasteOutcome(outcome: BulkPatchPayload): void {
    ElMessage.success(`已粘贴填充 ${outcome.updatedCount} 个可编辑单元格`)
  }
  function addDetailRow(): void {
    if (canEdit.value && !proxyFillBlocked.value) draft.addTempRow()
  }
  async function onDeleteDetailRow({ row }: GridRowDeletePayload): Promise<void> {
    const ok = await confirmAction(
      '确定删除该条明细记录？（需点击“保存本块”后生效）',
      '删除明细行',
      { type: 'warning', confirmText: '删除', cancelText: '取消', danger: true }
    )
    if (!ok || !canModifyRows.value || !canModifySourceRows(row)) return
    draft.deleteRow(row)
    selectedRows.value = selectedRows.value.filter((r) => r.rowKey !== row.rowKey)
  }
  function onTableSelectionChange(rows: GridRow[]): void {
    selectedRows.value = rows as FillRow[]
  }
  async function batchDeleteSelectedRows(): Promise<void> {
    if (!selectedRows.value.length || selectedRowsBlocked.value || !canModifyRows.value) return
    const ok = await confirmAction(
      `确定批量删除选中的 ${selectedRows.value.length} 条明细记录？（需点击“保存本块”后生效）`,
      '批量删除明细行',
      { type: 'warning', confirmText: '批量删除', cancelText: '取消', danger: true }
    )
    if (!ok || selectedRowsBlocked.value || !canModifyRows.value) return
    draft.deleteRows(selectedRows.value)
    selectedRows.value = []
  }

  // 保存（冲突时完整保留草稿）
  async function persistCurrentBlock(isCurrent: () => boolean): Promise<'changed' | 'unchanged' | false> {
    if (!detail.value) return false
    if (multiOrgReadOnly.value) {
      const units = draft.buildMultiOrgSaveUnits(multiOrgUnitRevs.value)
      if (!units.length) {
        draft.discardDraft()
        ElMessage.info('没有需要保存的修改')
        return 'unchanged'
      }
      const saved = await draft.executeSave(() =>
        saveMultiOrgBlock(relUnitGid.value, activeBlockKey.value, {
          periodKey: detail.value?.periodKey || activePeriodKey.value,
          units
        })
      )
      if (!isCurrent()) return false
      draft.commitLocalSuccess()
      ElMessage.success(
        `多单位修改已保存（涉及 ${saved.affectedUnits ?? units.length} 家单位，更新 ${saved.upsertedCount ?? 0} 条 / 删除 ${saved.deletedCount ?? 0} 条）`
      )
      valResult.value = null
      return 'changed'
    }

    const payload = draft.buildSingleOrgSavePayload()
    const saved = await draft.executeSave(() =>
      saveBlock(relUnitGid.value, activeBlockKey.value, {
        periodKey: detail.value?.periodKey || activePeriodKey.value,
        expectedDataRev: detail.value?.dataRev ?? 0,
        expectedBindingRev: detail.value?.bindingRev ?? 0,
        rows: payload.rows,
        deleteRecordKeys: payload.deleteRecordKeys
      })
    )
    if (!isCurrent()) return false
    detail.value.dataRev = saved.dataRev
    draft.commitLocalSuccess()
    ElMessage.success('本块业务数据已保存')
    valResult.value = null
    return saved.changed ? 'changed' : 'unchanged'
  }

  // @feature fill-workspace @rule AT91
  function reloadAfterWrite(): Promise<boolean> {
    clearDetailFilters()
    // 协同写入也重新读取主单位元数据，保证页签行数和修订号同步。
    return loadDetail(activeBlockKey.value, 1, detailPageSize.value)
  }

  async function saveAndReload(isCurrent: () => boolean): Promise<boolean> {
    if (draft.isDirty.value) {
      const result = await persistCurrentBlock(isCurrent)
      if (!result) return false
      if (result === 'changed') return reloadAfterWrite()
    } else {
      ElMessage.info('当前没有未保存的修改')
    }
    return loadDetail(activeBlockKey.value, detailPageNum.value, detailPageSize.value, multiOrgReadOnly.value)
  }

  function undoDraft(): void {
    if (!canModifyRows.value || workspaceBusy.value) return
    if (draft.undo()) {
      ElMessage.info('已撤销上一步修改')
    }
  }

  function saveCurrentBlock(): Promise<void> {
    if (!canModifyRows.value || !canShowSave.value) return Promise.resolve()
    return runAction(savingBlock, async (isCurrent) => {
      await saveAndReload(isCurrent)
    })
  }

  function runCalc(): Promise<void> {
    if (!canEdit.value || !canShowCalc.value) return Promise.resolve()
    return runAction(calculating, async (isCurrent) => {
      const saved = draft.isDirty.value ? await persistCurrentBlock(isCurrent) : 'unchanged'
      if (!saved) return
      let calculated = false
      try {
        const res = await calculateMaterial(relUnitGid.value, {
          blockKey: activeBlockKey.value,
          periodKey: detail.value?.periodKey || activePeriodKey.value,
          expectedDataRev: detail.value?.dataRev ?? 0
        })
        if (!isCurrent()) return
        calculated = true
        if ((res.unverifiedChildCount ?? 0) > 0) {
          const names = (res.unverifiedChildren ?? [])
            .map((c) => c.compName || c.compId)
            .join('、')
          ElMessage.warning(
            `计算完成（更新 ${res.updatedCells} 格），注意：引用了 ${res.unverifiedChildCount} 家未审核下级最新数据（${names}）`
          )
        } else {
          ElMessage.success(`计算完成：执行 ${res.evaluatedRules} 条规则，更新 ${res.updatedCells} 个单元格`)
        }
        valResult.value = null
      } finally {
        if (isCurrent()) {
          if (calculated || saved === 'changed') await reloadAfterWrite()
          else await loadDetail(activeBlockKey.value, detailPageNum.value, detailPageSize.value)
        }
      }
    })
  }

  function runValidate(): Promise<void> {
    if (!canShowValidate.value) return Promise.resolve()
    return runAction(validating, async (isCurrent) => {
      if (draft.isDirty.value && canEdit.value && !(await saveAndReload(isCurrent))) return
      const result = await validateMaterial(relUnitGid.value, {
        periodKey: detail.value?.periodKey || activePeriodKey.value
      })
      if (!isCurrent()) return
      valResult.value = result
      if (result.persisted && result.blockStates && detail.value) {
        detail.value.blockStates = result.blockStates
      }
      valDrawerVisible.value = true
    })
  }

  // @feature fill-workspace @rule AT91
  async function jumpToIssue(issue: ValidateIssueItem): Promise<void> {
    if (workspaceBusy.value || !detail.value) return
    const rowId = issue.itemKey || issue.recordKey
    if (!rowId || !issue.fieldKey || !issue.blockKey) return
    const gid = relUnitGid.value
    const matchesRow = (row: FillRow) => (row.itemKey || row.recordKey) === rowId
    locatingIssue.value = true
    try {
      if (issue.blockKey !== activeBlockKey.value || multiOrgReadOnly.value) {
        if (!(await contextStore.confirmLeaveIfDirty('定位主单位校验问题'))) return
        clearDetailFilters()
        blockOrgSelections.value[issue.blockKey] = [detail.value.sourceCompId]
        if (!(await loadDetail(issue.blockKey))) return
      }
      if (!draft.displayRows.value.some(matchesRow) && activeBlock.value?.tableType === 'DETAIL') {
        if (!(await contextStore.confirmLeaveIfDirty('定位其他明细页'))) return
        const pageSize = detailPageSize.value
        const wasFiltered = hasAppliedFilters(appliedFilters.value)
        clearDetailFilters()
        // 先恢复未筛选总数，原结果为零时也能检索后续页。
        if (wasFiltered && !(await loadDetail(issue.blockKey, 1, pageSize))) return
        const searchSize = Math.max(500, pageSize)
        for (let offset = 0; offset < detailServerTotal.value && !draft.displayRows.value.some(matchesRow); offset += searchSize) {
          const result = await getMaterialDetail(gid, {
            blockKey: issue.blockKey,
            periodKey: activePeriodKey.value || undefined,
            pageNum: offset / searchSize + 1,
            pageSize: searchSize
          })
          if (gid !== relUnitGid.value || activeBlockKey.value !== issue.blockKey) return
          const rows = result.data?.rows ?? []
          const index = rows.findIndex(matchesRow)
          if (index >= 0) {
            if (
              !(await loadDetail(issue.blockKey, Math.floor((offset + index) / pageSize) + 1, pageSize))
            ) {
              return
            }
            break
          }
          if (rows.length < searchSize) break
        }
      }
      if (!draft.displayRows.value.some(matchesRow)) {
        ElMessage.warning('未找到对应记录，请重新校验')
        return
      }
      valDrawerVisible.value = false
      locatingIssue.value = false
      await nextTick()
      await gridRef.value?.focusCell(rowId, issue.fieldKey)
    } catch (err: unknown) {
      ElMessage.error(getErrorMessage(err, '定位校验单元格失败'))
    } finally {
      locatingIssue.value = false
    }
  }

  // 弹窗操作
  function openFetchDialog(): void {
    fetchExec.clearPreview()
    if (!fetchExec.isPollingJob.value) {
      fetchExec.resetJobPoller()
    }
    fetchDialogVisible.value = true
  }

  // @feature fill-workspace @rule AT91
  async function onFetchCommitted(message: string): Promise<void> {
    fetchDialogVisible.value = false
    ElMessage.success(message)
    // 后台取数期间可能产生新的表格草稿，刷新前仍须保护。
    if (draft.isDirty.value && !(await contextStore.confirmLeaveIfDirty('刷新取数结果'))) return
    await reloadAfterWrite()
  }

  async function handleFetchPreview(mockScenario: string): Promise<void> {
    if (!detail.value || !activeBlock.value) return
    try {
      const res = await fetchExec.runPreview({
        relUnitGid: relUnitGid.value,
        payload: {
          blockKey: activeBlockKey.value,
          periodKey: detail.value.periodKey,
          params: { mockScenario },
          directCommit: activeBlock.value.tableType === 'DETAIL'
        },
        workspaceKey: wsContext.getWorkspaceKey(),
        getCurrentWorkspaceKey: wsContext.getWorkspaceKey,
        onCommitted: () => onFetchCommitted('接口取数已原子提交'),
        onAsyncCompleted: () => onFetchCommitted('异步取数作业已完成'),
        onAsyncSuppressed: () => {
          ElMessage.info('后台异步取数已完成（已切换视图，未覆盖当前页）')
        },
        onAsyncFailed: (_job, msg) => {
          ElMessage.error(`异步取数失败：${msg}`)
        }
      })
      if (res.status === 'ASYNC') {
        ElMessage.info('明细取数超过 5,000 行，已转后台异步执行并实时追踪进度')
      }
    } catch (err: unknown) {
      ElMessage.error(getErrorMessage(err, '接口取数预检失败'))
    }
  }

  async function handleFetchCommit(): Promise<void> {
    const execGid = fetchExec.previewResult.value?.execGid
    if (!canEdit.value || !execGid) return
    const originKey = wsContext.getWorkspaceKey()
    try {
      await fetchExec.commitCurrentPreview(execGid)
      fetchDialogVisible.value = false
      if (wsContext.getWorkspaceKey() !== originKey) {
        ElMessage.info('接口取数已提交（当前已切换上下文，未覆盖新页面）')
        return
      }
      await onFetchCommitted('接口取数已原子提交')
    } catch (err: unknown) {
      ElMessage.error(getErrorMessage(err, '接口取数提交失败'))
    }
  }

  function ensureNoUnsavedBusinessData(action: WorkspaceDataTransferAction): boolean {
    const verdict = evaluateUnsavedTransferGuard(draft.isDirty.value, action)
    if (!verdict.allowed) {
      ElMessage.warning(verdict.message || '当前存在未保存的数据，请先保存后再操作。')
      return false
    }
    return true
  }

  function openImportDialog(): void {
    if (!ensureNoUnsavedBusinessData('EXCEL_UPLOAD_PREVIEW')) return
    importDialogVisible.value = true
  }

  async function handleExportExcel(opts: {
    exportMode: WorkspaceExportMode
    singleBlock: boolean
    blankTemplate: boolean
  }): Promise<void> {
    if (!detail.value || !activeBlock.value) return
    const action: WorkspaceDataTransferAction = opts.blankTemplate
      ? 'BLANK_TEMPLATE_DOWNLOAD'
      : opts.singleBlock
        ? 'STANDARD_REIMPORT_DOWNLOAD'
        : opts.exportMode === 'PRESENTATION'
          ? 'WHOLE_PRESENTATION'
          : 'WHOLE_STANDARD'
    if (!ensureNoUnsavedBusinessData(action)) return
    try {
      await exporter.exportExcel({
        relUnitGid: relUnitGid.value,
        materialName: detail.value.materialName,
        sourceCompName: detail.value.sourceCompName,
        periodKey: detail.value.periodKey,
        blockKey: activeBlockKey.value,
        blockName: activeBlock.value.blockName,
        exportMode: opts.exportMode,
        singleBlock: opts.singleBlock,
        blankTemplate: opts.blankTemplate,
        multiOrgReadOnly: multiOrgReadOnly.value,
        multiOrgParams: buildMultiOrgParams
      })
      if (opts.exportMode === 'PRESENTATION') ElMessage.success('正式展示版 Excel 已导出')
      else if (opts.blankTemplate) ElMessage.success('空白导入模板已下载')
      else ElMessage.success('标准 Excel 已导出')
    } catch (err: unknown) {
      ElMessage.error(getErrorMessage(err, '导出失败'))
    }
  }

  async function handleExportBlockNormal(payload: {
    scope: BlockExportScope
    format: BlockExportFormat
  }): Promise<void> {
    if (!detail.value || !activeBlock.value) return
    const action: WorkspaceDataTransferAction =
      payload.scope === 'CURRENT_PAGE'
        ? 'BLOCK_NORMAL_CURRENT_PAGE'
        : payload.scope === 'FILTERED'
          ? 'BLOCK_NORMAL_FILTERED'
          : 'BLOCK_NORMAL_ALL'
    if (!ensureNoUnsavedBusinessData(action)) return
    try {
      await exporter.exportBlockNormal({
        relUnitGid: relUnitGid.value,
        materialName: detail.value.materialName,
        sourceCompName: detail.value.sourceCompName,
        block: activeBlock.value,
        periodKey: activePeriodKey.value || detail.value.periodKey || 'TASK_PERIOD',
        format: payload.format,
        scope: payload.scope,
        compIds: selectedWorkspaceCompIds.value.length
          ? selectedWorkspaceCompIds.value
          : [detail.value.sourceCompId],
        appliedFilters: appliedFilters.value,
        pageNum: detailPageNum.value,
        pageSize: detailPageSize.value,
        pageSnapshotId: payload.scope === 'CURRENT_PAGE' ? currentPageSnapshotId.value : undefined
      })
      ElMessage.success(payload.format === 'EXCEL' ? '普通 Excel 导出成功' : '普通 CSV 导出成功')
    } catch (err: unknown) {
      ElMessage.error(getErrorMessage(err, '导出失败'))
    }
  }

  async function handleExportCsv(): Promise<void> {
    await handleExportBlockNormal({
      scope: isDimensionBlock(activeBlock.value) ? 'ALL' : 'FILTERED',
      format: 'CSV'
    })
  }

  async function openNoBusinessDialog(): Promise<void> {
    if (!(await contextStore.confirmLeaveIfDirty('切换无相关业务声明'))) return
    noBusinessDialogVisible.value = true
  }

  async function confirmNoBusiness(nextState: 'HAS_DATA' | 'NO_BUSINESS'): Promise<void> {
    if (!detail.value) return
    await runAction(updatingNoBusiness, async (isCurrent) => {
      await setBusinessState(relUnitGid.value, {
        businessState: nextState,
        expectedDataRev: detail.value?.dataRev ?? 0
      })
      if (!isCurrent()) return
      noBusinessDialogVisible.value = false
      ElMessage.success(nextState === 'NO_BUSINESS' ? '已显式声明无相关业务' : '已恢复有业务状态')
      await loadDetail(activeBlockKey.value, detailPageNum.value, detailPageSize.value)
    })
  }

  async function toggleFreeze(freeze: boolean): Promise<void> {
    if (!(await contextStore.confirmLeaveIfDirty(freeze ? '冻结本表' : '单表解冻'))) return
    const ok = await confirmAction(
      freeze
        ? '确认冻结本张报表？冻结后将锁定写入与审批流转，但不改变原审批节点与取数资格。'
        : '确认执行单表解冻？解冻仅解除物理冻结锁，不改变当前审批节点与取数资格（已办结表仍保持只读，如需退回修改请使用“已办结重开”）。',
      freeze ? '确认冻结本表' : '确认单表解冻',
      { type: 'warning', confirmText: freeze ? '确认冻结' : '确认解冻', cancelText: '取消', danger: freeze }
    )
    if (!ok) return
    try {
      if (freeze) await freezeMaterial(relUnitGid.value)
      else await unfreezeMaterial(relUnitGid.value)
      ElMessage.success(freeze ? '本表已冻结' : '本表已解冻（原审批状态与资格已保留）')
      await loadDetail(activeBlockKey.value, detailPageNum.value, detailPageSize.value)
    } catch (err: unknown) {
      ElMessage.error(getErrorMessage(err, freeze ? '冻结失败' : '解冻失败'))
    }
  }

  async function reviewCopiedAgg(): Promise<void> {
    if (!(await contextStore.confirmLeaveIfDirty('复核复制汇总值'))) return
    try {
      await reviewCopiedAggregation(relUnitGid.value)
      ElMessage.success('已复核并沿用复制版本的当前汇总值与人工调整')
      await loadDetail(activeBlockKey.value, detailPageNum.value, detailPageSize.value)
    } catch (err: unknown) {
      ElMessage.error(getErrorMessage(err, '复核复制汇总值失败'))
    }
  }

  function openApprovalDialog(mode: 'submit' | 'reopen' | 'history'): void {
    approvalDialogMode.value = mode
    approvalDialogVisible.value = true
  }

  async function handleSubmitMaterial(reportBasis: string): Promise<void> {
    if (!canShowSubmit.value) return
    await runAction(submitting, async (isCurrent) => {
      if (draft.isDirty.value && !(await saveAndReload(isCurrent))) return
      await submitMaterial(relUnitGid.value, {
        reportBasis,
        expectedDataRev: detail.value?.dataRev ?? 0
      })
      if (!isCurrent()) return
      ElMessage.success('整表提报成功')
      approvalDialogVisible.value = false
      await loadDetail(activeBlockKey.value)
    })
  }

  async function handleReopenMaterial(reason: string): Promise<void> {
    if (!(await contextStore.confirmLeaveIfDirty('已办结重开'))) return
    await runAction(submitting, async (isCurrent) => {
      await reopenMaterial(relUnitGid.value, reason)
      if (!isCurrent()) return
      ElMessage.success('已办结表已重开并退回初始填报（DRAFT）')
      approvalDialogVisible.value = false
      await loadDetail(activeBlockKey.value, detailPageNum.value, detailPageSize.value)
    })
  }

  async function handleWithdraw(): Promise<void> {
    if (!canShowWithdraw.value) return
    await runAction(withdrawing, async (isCurrent) => {
      const ok = await confirmAction('撤回后报表将返回填报节点，确定撤回整表吗？', '撤回整表', {
        type: 'warning',
        confirmText: '撤回整表',
        cancelText: '取消'
      })
      if (!ok || !isCurrent()) return
      await withdrawMaterial(relUnitGid.value)
      if (!isCurrent()) return
      ElMessage.success('整表已撤回')
      await loadDetail(activeBlockKey.value)
    })
  }

  async function handleAggExecuted(): Promise<void> {
    aggDialogVisible.value = false
    await loadDetail(activeBlockKey.value)
  }

  async function handleImportCommitted(): Promise<void> {
    importDialogVisible.value = false
    await reloadAfterWrite()
  }

  function goBack(): void {
    void router.push('/compile')
  }

  function handleBeforeUnload(e: BeforeUnloadEvent): void {
    if (draft.isDirty.value) {
      e.preventDefault()
      e.returnValue = ''
    }
  }

  function handleSaveShortcut(e: KeyboardEvent): void {
    if (!(e.ctrlKey || e.metaKey)) return
    const key = e.key.toLowerCase()
    if (key === 's') {
      e.preventDefault()
      if (!e.repeat && canModifyRows.value && canShowSave.value && !workspaceBusy.value) {
        void saveCurrentBlock()
      }
      return
    }
    if (key === 'z' && !e.shiftKey) {
      const target = e.target
      const isEditingInput =
        target instanceof HTMLInputElement ||
        target instanceof HTMLTextAreaElement ||
        (target instanceof HTMLElement && target.isContentEditable)
      if (!isEditingInput && !e.repeat && canModifyRows.value && draft.canUndo.value && !workspaceBusy.value) {
        e.preventDefault()
        undoDraft()
      }
    }
  }

  watch(relUnitGid, (gid) => {
    const target = pendingUnitSwitch?.gid === gid ? pendingUnitSwitch : undefined
    blockOrgSelections.value = {}
    if (target?.blockKey) blockOrgSelections.value[target.blockKey] = [target.compId]
    selectedWorkspaceCompIds.value = []
    detail.value = null
    valResult.value = null
    valDrawerVisible.value = false
    fetchExec.clearPreview()
    fetchDialogVisible.value = false
    aggDialogVisible.value = false
    importDialogVisible.value = false
    exportDialogVisible.value = false
    noBusinessDialogVisible.value = false
    approvalDialogVisible.value = false
    clearDetailFilters()
    void loadDetail(target?.blockKey)
  })

  onMounted(() => {
    window.addEventListener('beforeunload', handleBeforeUnload)
    window.addEventListener('keydown', handleSaveShortcut)
    void loadDetail()
  })

  onBeforeUnmount(() => {
    window.removeEventListener('beforeunload', handleBeforeUnload)
    window.removeEventListener('keydown', handleSaveShortcut)
    wsContext.dispose()
  })

  return {
    relUnitGid,
    detail,
    loadingDetail,
    loadError,
    activeBlockKey,
    activePeriodKey,
    activePeriodLabel,
    activeBlock,
    enums: computed(() => metaStore.enums),
    workspaceBusy,
    draft,
    filtersDirty,
    detailFilters,
    showDetailFilters,
    activeFilterCount,
    queryableFields,
    detailPageNum,
    detailPageSize,
    detailServerTotal,
    workspaceTableMaxHeight,
    selectedWorkspaceCompIds,
    isDrilldownMode,
    allowMultiOrg,
    multiOrgReadOnly,
    showReportingOrgColumn,
    showRowNoColumn,
    rowNoStart,
    selectedRows,
    selectedRowsBlocked,
    proxyFillBlocked,
    proxyFillBlockedUnitNames,
    noBusinessDeclared,
    canEdit,
    canModifyRows,
    canModifySourceRows,
    canShowSave,
    canShowCalc,
    canShowValidate,
    canShowFetch,
    canShowAggregate,
    canShowMaterialExport,
    canShowBlockExport,
    hasDynamicHeaderExport,
    canShowBlankTemplate,
    canShowBlockImport,
    canImportInCurrentView,
    excelImportPolicy,
    blockExcelExportLabel,
    blockExcelImportLabel,
    csvExportLabel,
    allowManualAdd,
    canShowNoBusiness,
    canShowFreeze,
    canShowSubmit,
    canShowWithdraw,
    isQueryBlock,
    isDetailSelectable,
    canShowBatchDelete,
    activeFixedParams,
    currentBlockState,
    savingBlock,
    calculating,
    validating,
    submitting,
    withdrawing,
    updatingNoBusiness,
    locatingIssue,
    valResult,
    valBlockingCount,
    activeBlockIssueMap,
    exporter,
    fetchExec,
    isActiveJobForCurrentContext,
    currentContextActiveJob,
    currentContextIsPollingJob,
    currentContextJobStatus,
    currentContextJobState,
    currentContextJobError,
    fetchDialogVisible,
    aggDialogVisible,
    importDialogVisible,
    exportDialogVisible,
    noBusinessDialogVisible,
    approvalDialogVisible,
    approvalDialogMode,
    valDrawerVisible,
    retryDetail,
    goBack,
    onSelectBlockChange,
    onPeriodChange,
    onWorkspaceOrgSingleChange,
    onWorkspaceOrgMultiChange,
    updateDetailFilter,
    handleFilterAction,
    onDetailPageChange,
    onDetailPageSizeChange,
    onCellPatch,
    onBulkPatch,
    onPasteOutcome,
    addDetailRow,
    onDeleteDetailRow,
    onTableSelectionChange,
    batchDeleteSelectedRows,
    saveCurrentBlock,
    undoDraft,
    runCalc,
    runValidate,
    jumpToIssue,
    openFetchDialog,
    handleFetchPreview,
    handleFetchCommit,
    handleExportExcel,
    handleExportBlockNormal,
    handleExportCsv,
    ensureNoUnsavedBusinessData,
    openImportDialog,
    openNoBusinessDialog,
    confirmNoBusiness,
    toggleFreeze,
    reviewCopiedAgg,
    openApprovalDialog,
    handleSubmitMaterial,
    handleReopenMaterial,
    handleWithdraw,
    handleAggExecuted,
    handleImportCommitted
  }
}
