import { computed, getCurrentScope, onScopeDispose, ref, shallowRef } from 'vue'
import type { CellPatch, GridCellValue, GridRow } from '../../../shared/report-grid/types.ts'
import type {
  FillRow,
  MultiOrgUnitRev,
  SaveBlockRowPayload,
  SaveMultiOrgUnitPayload
} from '../types.ts'

export interface DirtyGuardBinding {
  id: string
  label: () => string
  registerDirtyGuard: (guard: {
    id: string
    isDirty: () => boolean
    label?: () => string
    onDiscard?: () => void
  }) => () => void
  setUnsaved: (dirty: boolean, label?: string) => void
}

export interface UseBlockDraftOptions {
  dirtyGuard?: DirtyGuardBinding
}

interface DraftSnapshotState {
  patchesByRow: Map<string, Record<string, GridCellValue>>
  addedRows: FillRow[]
  deletedRowKeys: Set<string>
  deletedKeys: string[]
  deletedByUnit: Record<string, string[]>
}

const TEMP_ROW_PREFIX = '__new__'

/**
 * 为受控表格行解析稳定行键：
 * - 多单位协同模式下将 `relUnitGid` 编入前缀（`${relUnitGid}::${baseKey}`），防止不同单位同名 `itemKey`/`recordKey` 互相覆盖；
 * - 单单位模式下沿用稳定 `rowKey / itemKey / recordKey / itemCode / row_${index}`。
 */
export function resolveDraftRowKey(row: GridRow, index: number, multiOrg: boolean): string {
  const existing = typeof row.rowKey === 'string' && row.rowKey ? row.rowKey : ''
  if (existing.startsWith(TEMP_ROW_PREFIX)) {
    return existing
  }
  const baseKey =
    (typeof row.itemKey === 'string' && row.itemKey) ||
    (typeof row.recordKey === 'string' && row.recordKey) ||
    (typeof row.itemCode === 'string' && row.itemCode) ||
    existing ||
    `row_${index}`

  if (multiOrg) {
    const unitId = row.relUnitGid !== undefined && row.relUnitGid !== null ? String(row.relUnitGid) : ''
    if (unitId) {
      return existing.startsWith(`${unitId}::`) ? existing : `${unitId}::${baseKey}`
    }
  }
  return existing || baseKey
}

function clonePatchesMap(
  source: ReadonlyMap<string, Readonly<Record<string, GridCellValue>>>
): Map<string, Record<string, GridCellValue>> {
  const next = new Map<string, Record<string, GridCellValue>>()
  for (const [rowKey, fields] of source.entries()) {
    next.set(rowKey, { ...fields })
  }
  return next
}

function cloneDeletedByUnit(
  source: Readonly<Record<string, readonly string[]>>
): Record<string, string[]> {
  const next: Record<string, string[]> = {}
  for (const [uid, keys] of Object.entries(source)) {
    if (keys.length > 0) {
      next[uid] = [...keys]
    }
  }
  return next
}

function valuesEqual(a: GridCellValue, b: GridCellValue): boolean {
  const normA = a === undefined ? null : a
  const normB = b === undefined ? null : b
  if (normA === normB) return true
  if (normA === '' && normB === null) return true
  if (normA === null && normB === '') return true
  return false
}

/**
 * 数据块草稿状态管理 Composable（G7 + AT73）：
 * - 唯一持有未保存 `CellPatch` 集合、新增临时行与删除键集合；
 * - 绝不原地突变服务端原始行快照（通过深冻结单测守护）；
 * - 支持单格/批量补丁、撤销、多单位按 `relUnitGid` 隔离行键，以及保存 `REV_CONFLICT` 冲突时完整保留未保存草稿；
 * - 对接 `useContextStore().registerDirtyGuard` 并同步 `unsavedDirty` 兼容路由离开拦截。
 */
// @feature fill-workspace @rule AT09 @rule AT73
export function useBlockDraft(options: UseBlockDraftOptions = {}) {
  const serverRows = shallowRef<readonly FillRow[]>([])
  const multiOrgMode = ref(false)
  const patchesByRow = shallowRef<Map<string, Record<string, GridCellValue>>>(new Map())
  const addedRows = shallowRef<FillRow[]>([])
  const deletedRowKeys = shallowRef<Set<string>>(new Set())
  const deletedKeys = shallowRef<string[]>([])
  const deletedByUnit = shallowRef<Record<string, string[]>>({})
  const undoStack = shallowRef<DraftSnapshotState[]>([])

  let tempRowSeq = 0

  const serverRowIndex = computed<Map<string, FillRow>>(() => {
    const map = new Map<string, FillRow>()
    const list = serverRows.value
    for (let i = 0; i < list.length; i++) {
      const row = list[i]
      const key = resolveDraftRowKey(row, i, multiOrgMode.value)
      map.set(key, row)
    }
    return map
  })

  /** 传给 ReportGrid 的纯受控不可变视图行（合入未保存补丁与新增行，过滤已删除行）。 */
  const displayRows = computed<readonly FillRow[]>(() => {
    const rows: FillRow[] = []
    const patches = patchesByRow.value
    const deleted = deletedRowKeys.value

    for (let i = 0; i < serverRows.value.length; i++) {
      const base = serverRows.value[i]
      const rowKey = resolveDraftRowKey(base, i, multiOrgMode.value)
      if (deleted.has(rowKey)) continue
      const rowPatch = patches.get(rowKey)
      rows.push({
        ...base,
        rowKey,
        values: rowPatch ? { ...(base.values ?? {}), ...rowPatch } : { ...(base.values ?? {}) }
      })
    }

    for (const temp of addedRows.value) {
      const rowKey = temp.rowKey || ''
      const rowPatch = rowKey ? patches.get(rowKey) : undefined
      rows.push({
        ...temp,
        values: rowPatch ? { ...(temp.values ?? {}), ...rowPatch } : { ...(temp.values ?? {}) }
      })
    }

    return rows
  })

  const isDirty = computed<boolean>(
    () =>
      patchesByRow.value.size > 0 ||
      addedRows.value.length > 0 ||
      deletedRowKeys.value.size > 0 ||
      deletedKeys.value.length > 0 ||
      Object.keys(deletedByUnit.value).length > 0
  )

  const canUndo = computed<boolean>(() => undoStack.value.length > 0)

  function syncDirtyGuard(): void {
    if (!options.dirtyGuard) return
    options.dirtyGuard.setUnsaved(isDirty.value, isDirty.value ? options.dirtyGuard.label() : '')
  }

  function pushUndoSnapshot(): void {
    const snap: DraftSnapshotState = {
      patchesByRow: clonePatchesMap(patchesByRow.value),
      addedRows: addedRows.value.map((r) => ({ ...r, values: { ...(r.values ?? {}) } })),
      deletedRowKeys: new Set(deletedRowKeys.value),
      deletedKeys: [...deletedKeys.value],
      deletedByUnit: cloneDeletedByUnit(deletedByUnit.value)
    }
    const nextStack = [...undoStack.value, snap]
    undoStack.value = nextStack.length > 50 ? nextStack.slice(nextStack.length - 50) : nextStack
  }

  function clearDraftOnly(): void {
    patchesByRow.value = new Map()
    addedRows.value = []
    deletedRowKeys.value = new Set()
    deletedKeys.value = []
    deletedByUnit.value = {}
    undoStack.value = []
    syncDirtyGuard()
  }

  function resetFromServer(
    rows: readonly FillRow[],
    resetOptions: { multiOrg?: boolean } = {}
  ): void {
    multiOrgMode.value = Boolean(resetOptions.multiOrg)
    serverRows.value = rows
    clearDraftOnly()
  }

  function discardDraft(): void {
    clearDraftOnly()
  }

  /**
   * 保存接口已成功落库后立即固化本地草稿基线并清空脏状态（D-06）：
   * 避免紧随其后的 loadDetail 因网络抖动失败时，draft.isDirty 仍为 true 且 addedRows/deletedKeys 残留导致重复提交。
   */
  function commitLocalSuccess(): void {
    serverRows.value = displayRows.value.map((row) => ({
      ...row,
      values: { ...(row.values ?? {}) }
    }))
    clearDraftOnly()
  }

  function applyPatchesInternal(
    targetMap: Map<string, Record<string, GridCellValue>>,
    patches: readonly CellPatch[]
  ): boolean {
    let mutated = false
    const serverIndex = serverRowIndex.value

    for (const patch of patches) {
      const rowKey = patch.rowKey
      if (!rowKey || deletedRowKeys.value.has(rowKey)) continue

      const baseRow = serverIndex.get(rowKey)
      const isTempRow = rowKey.startsWith(TEMP_ROW_PREFIX)
      if (!baseRow && !isTempRow) continue

      const existingRowPatch = targetMap.get(rowKey)
      const nextRowPatch: Record<string, GridCellValue> = existingRowPatch
        ? { ...existingRowPatch }
        : {}

      if (!isTempRow && baseRow) {
        const baseVal = baseRow.values?.[patch.fieldCode]
        if (valuesEqual(patch.value, baseVal)) {
          if (Object.prototype.hasOwnProperty.call(nextRowPatch, patch.fieldCode)) {
            delete nextRowPatch[patch.fieldCode]
            mutated = true
          }
        } else {
          const hasExisting = Object.prototype.hasOwnProperty.call(nextRowPatch, patch.fieldCode)
          if (!hasExisting || !valuesEqual(nextRowPatch[patch.fieldCode], patch.value)) {
            nextRowPatch[patch.fieldCode] = patch.value
            mutated = true
          }
        }
      } else {
        const currentVal = Object.prototype.hasOwnProperty.call(nextRowPatch, patch.fieldCode)
          ? nextRowPatch[patch.fieldCode]
          : addedRows.value.find((r) => r.rowKey === rowKey)?.values?.[patch.fieldCode]
        if (!valuesEqual(currentVal, patch.value)) {
          nextRowPatch[patch.fieldCode] = patch.value
          mutated = true
        }
      }

      if (Object.keys(nextRowPatch).length > 0) {
        targetMap.set(rowKey, nextRowPatch)
      } else {
        targetMap.delete(rowKey)
      }
    }

    return mutated
  }

  function applyCellPatch(patch: CellPatch): void {
    pushUndoSnapshot()
    const nextMap = clonePatchesMap(patchesByRow.value)
    if (!applyPatchesInternal(nextMap, [patch])) {
      undoStack.value = undoStack.value.slice(0, -1)
      return
    }
    patchesByRow.value = nextMap
    syncDirtyGuard()
  }

  function applyBulkPatches(patches: readonly CellPatch[]): void {
    if (!patches.length) return
    pushUndoSnapshot()
    const nextMap = clonePatchesMap(patchesByRow.value)
    if (!applyPatchesInternal(nextMap, patches)) {
      undoStack.value = undoStack.value.slice(0, -1)
      return
    }
    patchesByRow.value = nextMap
    syncDirtyGuard()
  }

  function addTempRow(initialValues: Record<string, GridCellValue> = {}): FillRow & { rowKey: string } {
    pushUndoSnapshot()
    const rowKey = `${TEMP_ROW_PREFIX}${++tempRowSeq}`
    const nextRow: FillRow & { rowKey: string } = {
      rowKey,
      recordKey: '',
      values: { ...initialValues }
    }
    addedRows.value = [...addedRows.value, nextRow]
    syncDirtyGuard()
    return nextRow
  }

  function deleteRows(rowsToDelete: readonly GridRow[]): void {
    if (!rowsToDelete.length) return
    pushUndoSnapshot()

    const nextPatches = clonePatchesMap(patchesByRow.value)
    let nextAdded = [...addedRows.value]
    const nextDeletedRowKeys = new Set(deletedRowKeys.value)
    const nextDeletedKeys = [...deletedKeys.value]
    const nextDeletedByUnit = cloneDeletedByUnit(deletedByUnit.value)

    let changed = false
    for (const row of rowsToDelete) {
      const rowKey = typeof row.rowKey === 'string' ? row.rowKey : ''
      if (!rowKey) continue

      if (rowKey.startsWith(TEMP_ROW_PREFIX)) {
        const beforeLen = nextAdded.length
        nextAdded = nextAdded.filter((item) => item.rowKey !== rowKey)
        if (nextAdded.length !== beforeLen) {
          nextPatches.delete(rowKey)
          changed = true
        }
        continue
      }

      if (!serverRowIndex.value.has(rowKey) || nextDeletedRowKeys.has(rowKey)) {
        continue
      }

      nextDeletedRowKeys.add(rowKey)
      nextPatches.delete(rowKey)
      changed = true

      const recordKey = typeof row.recordKey === 'string' ? row.recordKey : ''
      if (recordKey) {
        if (multiOrgMode.value) {
          const uid =
            row.relUnitGid !== undefined && row.relUnitGid !== null ? String(row.relUnitGid) : ''
          if (uid) {
            const list = nextDeletedByUnit[uid] ?? []
            if (!list.includes(recordKey)) {
              nextDeletedByUnit[uid] = [...list, recordKey]
            }
          }
        } else if (!nextDeletedKeys.includes(recordKey)) {
          nextDeletedKeys.push(recordKey)
        }
      }
    }

    if (!changed) {
      undoStack.value = undoStack.value.slice(0, -1)
      return
    }

    patchesByRow.value = nextPatches
    addedRows.value = nextAdded
    deletedRowKeys.value = nextDeletedRowKeys
    deletedKeys.value = nextDeletedKeys
    deletedByUnit.value = nextDeletedByUnit
    syncDirtyGuard()
  }

  function deleteRow(row: GridRow): void {
    deleteRows([row])
  }

  function undo(): boolean {
    if (!undoStack.value.length) return false
    const stack = [...undoStack.value]
    const previous = stack.pop()
    if (!previous) return false
    undoStack.value = stack
    patchesByRow.value = previous.patchesByRow
    addedRows.value = previous.addedRows
    deletedRowKeys.value = previous.deletedRowKeys
    deletedKeys.value = previous.deletedKeys
    deletedByUnit.value = previous.deletedByUnit
    syncDirtyGuard()
    return true
  }

  /** 构建单单位保存载荷（保留所有当前未删除行及删除记录键）。 */
  function buildSingleOrgSavePayload(): {
    rows: SaveBlockRowPayload[]
    deleteRecordKeys: string[]
  } {
    const rows: SaveBlockRowPayload[] = displayRows.value.map((row) => ({
      recordKey: row.recordKey,
      itemKey: row.itemKey,
      itemCode: row.itemCode,
      itemName: row.itemName,
      expectedRowRev: row.rowRev || undefined,
      values: { ...row.values }
    }))
    return {
      rows,
      deleteRecordKeys: [...deletedKeys.value]
    }
  }

  /** 构建多单位协同保存单位级增量载荷（仅包含发生修改或删除的单位）。 */
  function buildMultiOrgSaveUnits(
    unitRevs: Readonly<Record<string, MultiOrgUnitRev>>
  ): SaveMultiOrgUnitPayload[] {
    const rowsByUnit = new Map<string, SaveBlockRowPayload[]>()

    for (const [rowKey] of patchesByRow.value.entries()) {
      if (deletedRowKeys.value.has(rowKey)) continue
      const row = displayRows.value.find((item) => item.rowKey === rowKey)
      if (!row || row.relUnitGid === undefined || row.relUnitGid === null) continue
      const uid = String(row.relUnitGid)
      const list = rowsByUnit.get(uid) ?? []
      list.push({
        recordKey: row.recordKey,
        itemKey: row.itemKey,
        itemCode: row.itemCode,
        expectedRowRev: row.rowRev || undefined,
        values: { ...row.values }
      })
      rowsByUnit.set(uid, list)
    }

    const unitIds = new Set<string>([...rowsByUnit.keys(), ...Object.keys(deletedByUnit.value)])
    const units: SaveMultiOrgUnitPayload[] = []
    for (const uid of unitIds) {
      const unitRows = rowsByUnit.get(uid) ?? []
      const unitDeletes = deletedByUnit.value[uid] ?? []
      if (!unitRows.length && !unitDeletes.length) continue
      const rev = unitRevs[uid]
      units.push({
        relUnitGid: uid,
        expectedDataRev: rev?.dataRev,
        expectedBindingRev: rev?.bindingRev,
        rows: unitRows,
        deleteRecordKeys: [...unitDeletes]
      })
    }
    return units
  }

  /**
   * 包装保存执行器：
   * - 保存失败（如遇乐观锁 `REV_CONFLICT`）时绝不清空草稿，完整保留用户的补丁、新增行与删除键；
   * - 保存成功后由调用方按最新服务端响应刷新快照。
   */
  async function executeSave<T>(saveFn: () => Promise<T>): Promise<T> {
    return await saveFn()
  }

  let unregisterGuard: (() => void) | null = null
  if (options.dirtyGuard) {
    unregisterGuard = options.dirtyGuard.registerDirtyGuard({
      id: options.dirtyGuard.id,
      isDirty: () => isDirty.value,
      label: options.dirtyGuard.label,
      onDiscard: () => discardDraft()
    })
  }

  if (getCurrentScope()) {
    onScopeDispose(() => {
      unregisterGuard?.()
      options.dirtyGuard?.setUnsaved(false)
    })
  }

  return {
    serverRows,
    displayRows,
    patchesByRow,
    addedRows,
    deletedKeys,
    deletedRowKeys,
    deletedByUnit,
    isDirty,
    canUndo,
    resetFromServer,
    discardDraft,
    commitLocalSuccess,
    applyCellPatch,
    applyBulkPatches,
    addTempRow,
    deleteRow,
    deleteRows,
    undo,
    buildSingleOrgSavePayload,
    buildMultiOrgSaveUnits,
    executeSave
  }
}
