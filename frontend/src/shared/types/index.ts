/**
 * 前端共享核心强类型契约定义（零 any，与后端 ApiResponse / PageResult / ValidationIssue / GID 规范对齐）。
 */

/** 19 位 Snowflake 主键统一以字符串在前端传递，防止 IEEE-754 精度截断（P0-06 / G5）。 */
export type Gid = string

/** 高精度十进制金额/数值原值字符串，严禁经 Number() 中转（P0-06 / G5）。 */
export type DecimalText = string

/** Element Plus 语义标签色系。 */
export type TagTone = 'primary' | 'success' | 'info' | 'warning' | 'danger'

/** 校验问题严重级别。 */
export type ValidationSeverity = 'BLOCKING' | 'ERROR' | 'WARNING' | 'WARN' | 'INFO' | (string & {})

/** 校验规则来源溯源项（CR-004 / AT78）。 */
export interface ValidationIssueSource {
  refKey?: string
  materialCode?: string
  materialName?: string
  blockKey?: string
  periodKey?: string
  compId?: string
  compName?: string
  value?: DecimalText | string | null
  [key: string]: unknown
}

/** 统一校验问题结构，与后端 com.pipeline.report.shared.api.ValidationIssue 对齐。 */
export interface ValidationIssue {
  severity: ValidationSeverity
  code?: string
  blockKey?: string
  periodKey?: string
  itemKey?: string
  recordKey?: string
  fieldKey?: string
  compId?: string
  message: string
  ruleKey?: string
  ruleName?: string
  expressionText?: string
  operator?: string
  actualValue?: DecimalText | string | null
  expectedValue?: DecimalText | string | null
  diffValue?: DecimalText | string | null
  tolerance?: DecimalText | string | null
  sources?: ValidationIssueSource[]
}

/** 后端统一 JSON 响应外壳，与 com.pipeline.report.shared.api.ApiResponse<T> 对齐。 */
export interface ApiResponse<T = unknown> {
  code: string
  message: string
  data: T
  context?: Record<string, unknown>
  issues?: ValidationIssue[]
  retryable?: boolean
}

/** 通用分页结果，与 com.pipeline.report.shared.api.PageResult<T> 对齐。 */
export interface PageResult<T> {
  items: T[]
  total: number
  pageNum: number
  pageSize: number
}

export interface ApiErrorOptions {
  code: string
  message: string
  retryable?: boolean
  details?: unknown
  issues?: ValidationIssue[]
  httpStatus?: number
  cause?: unknown
}

/**
 * 前端统一结构化接口异常（替代裸服务端对象或 AxiosError 透传）。
 * 注意：避免使用 TS 构造参数属性语法，确保在 Node 原生 Type Stripping 环境下可直接运行。
 */
export class ApiError extends Error {
  readonly code: string
  readonly retryable: boolean
  readonly details: unknown
  readonly issues: ValidationIssue[]
  readonly httpStatus: number | undefined

  constructor(options: ApiErrorOptions) {
    super(options.message || '服务端异常')
    this.name = 'ApiError'
    this.code = options.code || 'UNKNOWN_ERROR'
    this.retryable = Boolean(options.retryable)
    this.details = options.details
    this.issues = Array.isArray(options.issues) ? options.issues : []
    this.httpStatus = options.httpStatus
    if (options.cause !== undefined) {
      Object.defineProperty(this, 'cause', {
        value: options.cause,
        configurable: true,
        writable: true
      })
    }
  }
}

export function isApiError(value: unknown): value is ApiError {
  return value instanceof ApiError
}

/** 当前登录用户信息。 */
export interface UserInfo {
  userId?: Gid
  username: string
  displayName: string
  compId: string
  roles: string[]
  permissions?: string[]
}

/** 组织机构树节点。 */
export interface OrgNode {
  compId: string
  compCode?: string
  compName: string
  parentCompId?: string | null
  level?: number
  sortOrder?: number
  children?: OrgNode[]
}

/** /auth/me 响应载荷。 */
export interface AuthMeResponse {
  user: UserInfo | null
  org: OrgNode | null
  manageableOrgs: OrgNode[]
  availableUsers: UserInfo[]
}

/** 监审任务摘要。 */
export interface TaskSummary {
  taskGid: Gid
  taskCode?: string
  taskTitle: string
  taskYear?: number
  startYear?: number
  endYear?: number
  status?: string
  [key: string]: unknown
}

/** 监审数据版本摘要。 */
export interface DataVersionSummary {
  dataVersionGid: Gid
  taskGid?: Gid
  versionCode?: string
  versionName: string
  frozen?: boolean
  freezeTime?: string | null
  instanceCount?: number
  remarks?: string | null
  [key: string]: unknown
}

/** 枚举字典选项。 */
export interface EnumOption {
  value: string
  label: string
  sortOrder?: number
  disabled?: boolean
}

/** 标准枚举字典定义。 */
export interface EnumDict {
  code: string
  name?: string
  aliasOf?: string | null
  options: EnumOption[]
  labelsByValue?: Map<string, string>
}

/** 明细表内置系统字段元数据。 */
export interface SystemFieldMeta {
  code: string
  name: string
  type: string
  desc: string
}

/** 系统资源目录项（枚举、接口取数契约、实体目录等）。 */
export interface ResourceItem {
  resourceGid?: Gid
  resourceCode?: string
  resourceName?: string
  resourceKind?: string
  code?: string
  name?: string
  kind?: string
  status?: string
  contractJson?: unknown
  [key: string]: unknown
}

/** 模板计数响应。 */
export interface TemplateCountResult {
  count: number
}

/** 异步作业状态枚举值。 */
export type AsyncJobState = 'PENDING' | 'RUNNING' | 'COMPLETED' | 'FAILED'

/** 异步作业进度摘要。 */
export interface AsyncJobSummary {
  jobGid: Gid
  jobType: string
  state: AsyncJobState
  progressPct: number
  processedRows?: number
  totalRows?: number
  stageMessage?: string | null
  errorMessage?: string | null
  createdTime?: string
  updatedTime?: string
}
