import type { Gid } from '../../shared/types/index.ts'
import type { AllBlocksPreviewResponse, ApprovalHistoryItem, MaterialListItem } from '../fill/index.ts'

export type ApprovalRow = MaterialListItem & { versionNo?: number; reportBasis?: string }
export type HistoryItem = ApprovalHistoryItem

export interface ReviewDetail extends AllBlocksPreviewResponse {
  relUnitGid: Gid
  processNode: string
  reportBasis?: string
  businessState: string
  dataRev: number
  bindingRev: number
}

export interface ReviewInput {
  actionType: 'PASS' | 'RETURN'
  expectedNode: string
  reason: string
}

export interface BatchReviewInput extends Omit<ReviewInput, 'expectedNode'> {
  relUnitGids: readonly Gid[]
}

export interface BatchReviewResult {
  succeeded: { relUnitGid: Gid; processNode: string }[]
  failed: { relUnitGid: Gid; message: string }[]
}
