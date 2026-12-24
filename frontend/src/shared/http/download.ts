import type { AxiosRequestConfig, AxiosResponseHeaders, RawAxiosResponseHeaders } from 'axios'
import { ApiError } from '../types/index.ts'
import { httpClient, normalizeApiError } from './http.ts'

export type DownloadHeaders =
  | RawAxiosResponseHeaders
  | AxiosResponseHeaders
  | Record<string, string | string[] | number | boolean | undefined>

export interface BlobResponseLike {
  data: Blob
  status?: number
  headers?: DownloadHeaders
}

export interface DownloadedFile {
  blob: Blob
  filename: string
  contentType: string
}

export interface DownloadRequestConfig<D = unknown>
  extends Omit<AxiosRequestConfig<D>, 'responseType'> {
  fallbackFilename?: string
  autoSave?: boolean
}

function readHeader(headers: DownloadHeaders | undefined, name: string): string {
  if (!headers) return ''
  const target = name.toLowerCase()
  for (const [key, rawValue] of Object.entries(headers)) {
    if (key.toLowerCase() === target && rawValue !== undefined && rawValue !== null) {
      return Array.isArray(rawValue) ? String(rawValue[0] ?? '') : String(rawValue)
    }
  }
  return ''
}

function sanitizeFilename(name: string): string {
  return name.replace(/[\\/]/g, '_').trim()
}

/**
 * 解析 HTTP Content-Disposition 响应头中的文件名：
 * 优先解析 RFC 5987 `filename*=UTF-8''...`（支持中文与空格百分号解码），
 * 其次回退至 `filename="..."` 或未加引号的 `filename=...`。
 */
export function parseContentDispositionFilename(
  header?: string | null,
  fallbackFilename = 'download'
): string {
  if (!header) return fallbackFilename

  const utf8Match = /filename\*\s*=\s*(?:UTF-8|utf-8)''([^;\r\n]+)/i.exec(header)
  if (utf8Match?.[1]) {
    const rawEncoded = utf8Match[1].trim().replace(/^["']|["']$/g, '')
    try {
      const decoded = sanitizeFilename(decodeURIComponent(rawEncoded))
      if (decoded) return decoded
    } catch {
      const fallback = sanitizeFilename(rawEncoded)
      if (fallback) return fallback
    }
  }

  const quotedMatch = /filename\s*=\s*"([^"]+)"/i.exec(header)
  if (quotedMatch?.[1]) {
    const cleaned = sanitizeFilename(quotedMatch[1])
    if (cleaned) return cleaned
  }

  const plainMatch = /filename\s*=\s*([^;\r\n]+)/i.exec(header)
  if (plainMatch?.[1]) {
    const cleaned = sanitizeFilename(plainMatch[1].replace(/^["']|["']$/g, ''))
    if (cleaned) return cleaned
  }

  return fallbackFilename
}

function isJsonContentType(contentType: string): boolean {
  const lower = contentType.toLowerCase()
  return lower.includes('application/json') || lower.includes('+json')
}

/**
 * 校验并解包二进制 Blob 响应：
 * - 若服务端返回 application/json 错误体（含 HTTP 4xx/5xx 或 HTTP 200 误包裹），
 *   立即异步读取 JSON 并还原为强类型 ApiError 抛出，绝不静默把错误 JSON 当 Excel 下载；
 * - 正常二进制响应返回 { blob, filename, contentType }。
 */
export async function resolveBlobResponse(
  response: BlobResponseLike,
  fallbackFilename = 'download'
): Promise<DownloadedFile> {
  const contentType =
    readHeader(response.headers, 'content-type') || response.data.type || 'application/octet-stream'
  const status = response.status ?? 200

  if (isJsonContentType(contentType) || isJsonContentType(response.data.type) || status >= 400) {
    let parsed: unknown
    try {
      const text = await response.data.text()
      parsed = JSON.parse(text) as unknown
    } catch (cause) {
      throw new ApiError({
        code: 'DOWNLOAD_ERROR',
        message: '文件下载失败，服务端返回非预期错误响应',
        retryable: status >= 500,
        httpStatus: status,
        cause
      })
    }
    throw normalizeApiError(parsed, status, '文件下载失败')
  }

  const disposition = readHeader(response.headers, 'content-disposition')
  const filename = parseContentDispositionFilename(disposition, fallbackFilename)

  return {
    blob: response.data,
    filename,
    contentType
  }
}

export function triggerBrowserDownload(blob: Blob, filename: string): void {
  if (typeof document === 'undefined' || typeof URL === 'undefined') return
  const objectUrl = URL.createObjectURL(blob)
  try {
    const link = document.createElement('a')
    link.href = objectUrl
    link.download = filename
    document.body.appendChild(link)
    link.click()
    document.body.removeChild(link)
  } finally {
    setTimeout(() => URL.revokeObjectURL(objectUrl), 1000)
  }
}

/**
 * 强类型二进制文件下载入口（自动解析 Content-Disposition 与解包 JSON 错误体）。
 */
export async function downloadFile<D = unknown>(
  config: DownloadRequestConfig<D>
): Promise<DownloadedFile> {
  const { fallbackFilename = 'download', autoSave = true, ...axiosConfig } = config
  const response = await httpClient.request<Blob>({
    ...axiosConfig,
    responseType: 'blob'
  })
  const file = await resolveBlobResponse(
    {
      data: response.data,
      status: response.status,
      headers: response.headers
    },
    fallbackFilename
  )
  if (autoSave) {
    triggerBrowserDownload(file.blob, file.filename)
  }
  return file
}
