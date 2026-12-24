import type { ComputedRef, InjectionKey, Ref } from 'vue'
import type {
  CellPolicy,
  GridBlockItem,
  GridCellDirection,
  GridCellValue,
  GridColumn,
  GridEnumLookup,
  GridRow
} from './types.ts'

export interface ReportGridContext {
  readonly itemMap: ComputedRef<ReadonlyMap<string, GridBlockItem>>
  readonly enumMap: ComputedRef<ReadonlyMap<string, GridEnumLookup>>
  readonly activeCellKey: Ref<string>
  readonly flashingCellKey: Ref<string>
  readonly setActiveCell: (key: string) => void
  readonly cellKey: (row: GridRow, field: GridColumn) => string
  readonly getCellPolicy: (row: GridRow, field: GridColumn) => CellPolicy
  readonly issueCellDomId: (row: GridRow, field: GridColumn) => string
  readonly findCellElement: (domId: string) => HTMLElement | null
  readonly canEditRow: (row: GridRow) => boolean
  readonly emitCellPatch: (row: GridRow, field: GridColumn, value: GridCellValue) => void
  readonly moveToAdjacentCell: (
    row: GridRow,
    field: GridColumn,
    direction: GridCellDirection
  ) => boolean
  readonly pasteMatrix: (row: GridRow, field: GridColumn, text: string) => boolean
}

export const reportGridContextKey: InjectionKey<ReportGridContext> = Symbol('ReportGridContext')
