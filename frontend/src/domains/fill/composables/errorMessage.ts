import { isApiError } from '../../../shared/types/index.ts'

/** 从 ApiError / Error / 任意异常对象中提取用户可读提示文本（零 any）。 */
export function getErrorMessage(err: unknown, fallback = '操作失败，请稍后重试'): string {
  if (isApiError(err)) {
    return err.message || fallback
  }
  if (err instanceof Error && err.message.trim()) {
    return err.message
  }
  if (typeof err === 'object' && err !== null && 'message' in err) {
    const msg = (err as { message?: unknown }).message
    if (typeof msg === 'string' && msg.trim()) {
      return msg
    }
  }
  return fallback
}
