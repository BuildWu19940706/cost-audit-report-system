import axios from 'axios'
import type { AxiosError, AxiosInstance, AxiosRequestConfig, AxiosResponse } from 'axios'
import { ApiError, isApiError } from '../types/index.ts'
import type { ApiResponse, ValidationIssue } from '../types/index.ts'

export type AuthHeaderProvider = () => string | null | undefined
export type ViewContextProvider = () => { drilldown?: boolean; parentCompId?: string | null } | null | undefined
export type ErrorNotifier = (error: ApiError) => void

export interface HttpRequestConfig<D = unknown> extends AxiosRequestConfig<D> {
  /** 为 true 时跳过已注册的全局 errorNotifier，由调用方自行处理错误提示（D-19） */
  silentError?: boolean
}

export interface ViteRuntimeEnv {
  PROD?: boolean
  MODE?: string
  VITE_DEMO_MODE?: string
}

let authHeaderProvider: AuthHeaderProvider | null = null
let viewContextProvider: ViewContextProvider | null = null
let errorNotifier: ErrorNotifier | null = null

/**
 * 注入当前身份头解析器（避免 shared/http 反向导入 stores/ 违反架构边界）。
 */
export function registerAuthHeaderProvider(provider: AuthHeaderProvider | null): void {
  authHeaderProvider = provider
}

/**
 * 注入当前视图只读上下文（用于虚拟穿透入口向服务端传递可信穿透只读头，AT111）。
 */
export function registerViewContextProvider(provider: ViewContextProvider | null): void {
  viewContextProvider = provider
}

/**
 * 注入全局错误提示回调（可选，默认静默仅抛出 ApiError，便于纯单测与按域定制提示）。
 */
export function registerErrorNotifier(notifier: ErrorNotifier | null): void {
  errorNotifier = notifier
}

function readRuntimeEnv(): ViteRuntimeEnv {
  const meta = import.meta as ImportMeta & { env?: ViteRuntimeEnv }
  return meta.env ?? {}
}

/**
 * 仅非生产构建（dev/test）或显式开启 demo 模式时允许默认演示账号回退；
 * 生产构建（import.meta.env.PROD && 非 demo）绝不硬编码默认 X-User: admin（P0-04）。
 */
export function isDemoAuthFallbackAllowed(env: ViteRuntimeEnv = readRuntimeEnv()): boolean {
  const isProd = env.PROD === true
  const isDemo = env.VITE_DEMO_MODE === 'true' || env.MODE === 'demo'
  return !isProd || isDemo
}

export function resolveAuthHeaderUser(env: ViteRuntimeEnv = readRuntimeEnv()): string | null {
  const provided = authHeaderProvider?.()?.trim()
  if (provided) return provided
  if (!isDemoAuthFallbackAllowed(env)) return null
  if (typeof localStorage !== 'undefined') {
    const stored = localStorage.getItem('rpt_current_user')?.trim()
    if (stored) return stored
  }
  return 'admin'
}

interface RawErrorBody {
  code?: unknown
  message?: unknown
  retryable?: unknown
  issues?: unknown
  context?: unknown
  data?: unknown
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null
}

function extractIssues(raw: unknown): ValidationIssue[] {
  if (!Array.isArray(raw)) return []
  return raw.filter((item): item is ValidationIssue => isRecord(item) && typeof item.message === 'string')
}

/**
 * 将服务端 JSON 错误体或任意异常归一化为强类型 ApiError。
 */
export function normalizeApiError(
  payload: unknown,
  httpStatus?: number,
  fallbackMessage = '服务端异常',
  cause?: unknown
): ApiError {
  if (isApiError(payload)) {
    return payload
  }
  if (isRecord(payload)) {
    const body = payload as RawErrorBody
    const code = typeof body.code === 'string' && body.code.trim() ? body.code : 'SERVER_ERROR'
    const message =
      typeof body.message === 'string' && body.message.trim() ? body.message : fallbackMessage
    const retryable = typeof body.retryable === 'boolean' ? body.retryable : false
    const issues = extractIssues(body.issues)
    const details = body.context ?? body.data
    return new ApiError({
      code,
      message,
      retryable,
      details,
      issues,
      httpStatus,
      cause
    })
  }
  if (payload instanceof Error) {
    return new ApiError({
      code: 'NETWORK_ERROR',
      message: payload.message || fallbackMessage,
      retryable: true,
      httpStatus,
      cause: payload
    })
  }
  return new ApiError({
    code: 'UNKNOWN_ERROR',
    message: typeof payload === 'string' && payload.trim() ? payload : fallbackMessage,
    retryable: false,
    details: payload,
    httpStatus,
    cause
  })
}

async function normalizeAxiosError(error: AxiosError): Promise<ApiError> {
  const status = error.response?.status
  let rawData: unknown = error.response?.data

  if (typeof Blob !== 'undefined' && rawData instanceof Blob) {
    try {
      const text = await rawData.text()
      rawData = JSON.parse(text) as unknown
    } catch {
      rawData = undefined
    }
  }

  if (rawData !== undefined) {
    return normalizeApiError(rawData, status, error.message || '服务端异常', error)
  }

  const isTimeout = error.code === 'ECONNABORTED'
  return new ApiError({
    code: isTimeout ? 'REQUEST_TIMEOUT' : 'NETWORK_ERROR',
    message: error.message || (isTimeout ? '请求超时，请稍后重试' : '网络连接异常'),
    retryable: true,
    httpStatus: status,
    cause: error
  })
}

function isApiEnvelope(body: unknown): body is ApiResponse<unknown> {
  return isRecord(body) && typeof body.code === 'string'
}

function notifyIfRegistered(err: ApiError, config?: HttpRequestConfig): ApiError {
  if (!config?.silentError) {
    errorNotifier?.(err)
  }
  return err
}

/**
 * 唯一 Axios 底层实例（baseURL: /api/v1）。
 * 仅允许 domains/*\/api.ts 与 shared/http/download.ts 使用，views/components/stores 严禁直导。
 */
export const httpClient: AxiosInstance = axios.create({
  baseURL: '/api/v1',
  timeout: 60000
})

httpClient.interceptors.request.use((config) => {
  const user = resolveAuthHeaderUser()
  if (user) {
    config.headers.set('X-User', user)
  }
  const viewCtx = viewContextProvider?.()
  if (viewCtx?.drilldown) {
    config.headers.set('X-Drilldown-Mode', '1')
    if (viewCtx.parentCompId) {
      config.headers.set('X-Drilldown-Parent-Comp-Id', viewCtx.parentCompId)
    }
  }
  return config
})

httpClient.interceptors.response.use(
  (resp: AxiosResponse) => {
    if (resp.config.responseType === 'blob') {
      return resp
    }
    const body: unknown = resp.data
    if (isApiEnvelope(body) && body.code !== 'OK') {
      const apiErr = normalizeApiError(body, resp.status, '请求失败')
      return Promise.reject(notifyIfRegistered(apiErr, resp.config as HttpRequestConfig))
    }
    return resp
  },
  async (err: unknown) => {
    const apiErr = axios.isAxiosError(err)
      ? await normalizeAxiosError(err)
      : normalizeApiError(err, undefined, '服务端异常', err)
    const cfg = axios.isAxiosError(err) ? (err.config as HttpRequestConfig | undefined) : undefined
    return Promise.reject(notifyIfRegistered(apiErr, cfg))
  }
)

function unwrapResponse<T>(resp: AxiosResponse<ApiResponse<T> | T>): T {
  const body = resp.data
  if (isApiEnvelope(body)) {
    return body.data as T
  }
  return body as T
}

export async function httpRequest<T, D = unknown>(config: HttpRequestConfig<D>): Promise<T> {
  const resp = await httpClient.request<ApiResponse<T> | T, AxiosResponse<ApiResponse<T> | T>, D>(
    config
  )
  return unwrapResponse(resp)
}

export async function httpGet<T>(url: string, config?: HttpRequestConfig): Promise<T> {
  return httpRequest<T>({ ...config, method: 'GET', url })
}

export async function httpPost<T, D = unknown>(
  url: string,
  data?: D,
  config?: HttpRequestConfig<D>
): Promise<T> {
  return httpRequest<T, D>({ ...config, method: 'POST', url, data })
}

export async function httpPut<T, D = unknown>(
  url: string,
  data?: D,
  config?: HttpRequestConfig<D>
): Promise<T> {
  return httpRequest<T, D>({ ...config, method: 'PUT', url, data })
}

export async function httpPatch<T, D = unknown>(
  url: string,
  data?: D,
  config?: HttpRequestConfig<D>
): Promise<T> {
  return httpRequest<T, D>({ ...config, method: 'PATCH', url, data })
}

export async function httpDelete<T>(url: string, config?: HttpRequestConfig): Promise<T> {
  return httpRequest<T>({ ...config, method: 'DELETE', url })
}
