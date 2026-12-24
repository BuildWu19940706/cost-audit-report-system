import type { TagTone } from '../types/index.ts'

/**
 * 全站枚举码 → 中文显示文案与语义 Tag 统一映射工具（零 any 强类型版）。
 */

export function nodeLabel(node?: string | null): string {
  if (!node) return '-'
  const map: Record<string, string> = {
    DRAFT: '初始填报',
    MGMT_FILL: '管理填报(退回)',
    MGMT_AUDIT: '待管理审核',
    MGMT_REVIEW: '待管理复核',
    LEGAL_FILL: '法人填报',
    LEGAL_AUDIT: '待法人审核',
    LEGAL_REVIEW: '待法人复核',
    COMPLETED: '已办结',
    QUERY_ONLY: '只读查询'
  }
  return map[node] || node
}

export function nodeTagType(node?: string | null): TagTone {
  if (node === 'COMPLETED') return 'success'
  if (node === 'MGMT_FILL') return 'warning'
  if (
    node === 'MGMT_AUDIT' ||
    node === 'MGMT_REVIEW' ||
    node === 'LEGAL_AUDIT' ||
    node === 'LEGAL_REVIEW'
  ) {
    return 'primary'
  }
  return 'info'
}

export function roundStateLabel(state?: string | null): string {
  if (!state) return '-'
  const map: Record<string, string> = {
    OPEN: '进行中',
    ACTIVE: '进行中',
    COMPLETED: '已办结',
    CLOSED: '已结束',
    INVALIDATED: '已作废'
  }
  return map[state] || state
}

export function roundStateTagType(state?: string | null): TagTone {
  if (state === 'COMPLETED') return 'success'
  if (state === 'INVALIDATED') return 'danger'
  if (state === 'OPEN' || state === 'ACTIVE') return 'primary'
  return 'info'
}

export function actionTypeLabel(action?: string | null): string {
  if (!action) return '-'
  const map: Record<string, string> = {
    SUBMIT: '整表提报',
    PASS: '审核通过',
    RETURN: '退回修改',
    REJECT: '驳回',
    WITHDRAW: '撤回提报',
    REOPEN_RESET: '重开重置',
    MIGRATE_RESET: '换版重置',
    FREEZE: '冻结',
    UNFREEZE: '解冻'
  }
  return map[action] || action
}

export function actionTypeTagType(action?: string | null): TagTone {
  if (action === 'PASS') return 'success'
  if (action === 'RETURN' || action === 'REJECT') return 'danger'
  if (action === 'WITHDRAW' || action === 'REOPEN_RESET' || action === 'MIGRATE_RESET') {
    return 'warning'
  }
  if (action === 'SUBMIT') return 'primary'
  return 'info'
}

export function reportBasisLabel(basis?: string | null): string {
  if (!basis) return '-'
  const map: Record<string, string> = {
    MANAGEMENT: '管理口径',
    LEGAL: '法人口径'
  }
  return map[basis] || basis
}

export function tableTypeLabel(type?: string | null): string {
  if (!type) return '-'
  const map: Record<string, string> = {
    DIMENSION: '维度表',
    DETAIL: '明细表',
    DETAIL_JSON: '公共明细表',
    QUERY: '查询表',
    MULTI: '多数据块'
  }
  return map[type] || type
}

export function storageModeLabel(mode?: string | null): string {
  if (!mode) return '-'
  const map: Record<string, string> = {
    DIM_JSON: '维度JSON',
    DTL_JSON: '明细JSON',
    ENTITY: '物理实体',
    QUERY_ONLY: '只读查询'
  }
  return map[mode] || mode
}

export function versionStateLabel(state?: string | null): string {
  if (!state) return '-'
  const map: Record<string, string> = {
    DRAFT: '草稿',
    PUBLISHED: '已发布',
    ARCHIVED: '已归档'
  }
  return map[state] || state
}

export function versionStateTagType(state?: string | null): TagTone {
  if (state === 'PUBLISHED') return 'success'
  if (state === 'DRAFT') return 'warning'
  return 'info'
}

export function severityLabel(severity?: string | null): string {
  const s = String(severity || '').trim().toUpperCase()
  if (s === 'BLOCKING' || s === 'ERROR') return '错误(阻断)'
  if (s === 'WARNING' || s === 'WARN') return '警告'
  if (s === 'INFO') return '提示'
  return severity || '-'
}

export function severityTagType(severity?: string | null): 'danger' | 'warning' | 'info' {
  const s = String(severity || '').trim().toUpperCase()
  if (s === 'BLOCKING' || s === 'ERROR') return 'danger'
  if (s === 'WARNING' || s === 'WARN') return 'warning'
  return 'info'
}

export function dataTypeLabel(dt?: string | null): string {
  if (!dt) return '-'
  const map: Record<string, string> = {
    TEXT: '文本',
    NUMBER: '数值',
    DATE: '日期',
    BOOLEAN: '布尔',
    ENUM: '枚举'
  }
  return map[dt] || dt
}

export function queryModeLabel(mode?: string | null): string {
  if (!mode) return '-'
  const map: Record<string, string> = {
    NONE: '不筛选',
    EQ: '精确',
    LIKE: '模糊',
    RANGE: '区间',
    IN: '多值'
  }
  return map[mode] || mode
}

export function writeStrategyLabel(strategy?: string | null): string {
  if (!strategy) return '-'
  const map: Record<string, string> = {
    FIELD_UPDATE: '字段更新',
    SYNC_KEYS: '按主键同步',
    REPLACE_PERIOD: '清空当期覆盖',
    APPEND: '追加写入'
  }
  return map[strategy] || strategy
}

export function emptyPolicyLabel(policy?: string | null): string {
  if (!policy) return '-'
  const map: Record<string, string> = {
    KEEP: '保留原值',
    CLEAR: '清空原值',
    ERROR: '报错阻断'
  }
  return map[policy] || policy
}

export function auditObjectTypeLabel(type?: string | null): string {
  if (!type) return '-'
  const map: Record<string, string> = {
    TEMPLATE: '创建模板',
    TEMPLATE_CREATE: '创建模板',
    TEMPLATE_SAVE: '保存模板草稿',
    TEMPLATE_DRAFT: '创建模板草稿',
    TEMPLATE_PUBLISH: '模板发布',
    TEMPLATE_BUNDLE_IMPORT: '模板配置包导入',
    TEMPLATE_EXCEL_IMPORT: 'Excel导入生成模板',
    TASK_BINDING: '任务绑定',
    TEMPLATE_MIGRATION: '换版迁移',
    MIGRATE_ROW: '换版行数据迁移',
    VERSION_COPY: '数据版本复制',
    VERSION_FREEZE: '版本冻结/解冻',
    SINGLE_FREEZE: '单表冻结',
    SINGLE_UNFREEZE: '单表解冻',
    COMPLETED_REOPEN: '已办结单表重开',
    ORG_TRANSFER: '组织调动',
    DIM_SAVE: '维度数据保存',
    DTL_SAVE: '明细数据保存',
    DTL_DELETE: '明细数据删除',
    ENTITY_SAVE: '实体数据保存',
    ENTITY_DELETE: '实体数据删除',
    BUSINESS_STATE: '无业务声明变更',
    FETCH_COMMIT: '接口取数提交',
    UNIT_AGGREGATE: '跨单位汇总',
    AGGREGATE: '跨单位汇总',
    COPY_AGG_REVIEW: '复制汇总复核确认',
    EXCEL_IMPORT: '标准Excel回导',
    APPROVAL_SUBMIT: '整表提报',
    APPROVAL_PASS: '审核/复核通过',
    APPROVAL_RETURN: '审批退回',
    APPROVAL_WITHDRAW: '撤回提报',
    CALC_EXECUTE: '公式计算'
  }
  return map[type] || type
}

export function jobTypeLabel(type?: string | null): string {
  if (!type) return '-'
  const map: Record<string, string> = {
    EXCEL_IMPORT: 'Excel异步导入',
    EXCEL_EXPORT: 'Excel异步导出',
    FETCH_EXEC: '接口异步取数',
    UNIT_AGGREGATE: '跨单位异步汇总',
    VERSION_COPY: '版本异步复制',
    TEMPLATE_MIGRATION: '换版异步迁移',
    IMPORT_TEST: '导入测试作业'
  }
  return map[type] || type
}

export function jobStateLabel(state?: string | null): string {
  if (!state) return '-'
  const map: Record<string, string> = {
    PENDING: '排队中',
    RUNNING: '执行中',
    COMPLETED: '已完成',
    FAILED: '执行失败'
  }
  return map[state] || state
}

export function jobStateTagType(state?: string | null): TagTone {
  if (state === 'COMPLETED') return 'success'
  if (state === 'FAILED') return 'danger'
  if (state === 'RUNNING') return 'primary'
  if (state === 'PENDING') return 'warning'
  return 'info'
}
