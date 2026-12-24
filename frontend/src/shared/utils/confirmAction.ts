import { ElMessageBox } from 'element-plus'

export interface ConfirmActionOptions {
  type?: 'warning' | 'info' | 'error' | 'success'
  confirmText?: string
  cancelText?: string
  danger?: boolean
}

/**
 * 统一的二次确认弹窗封装（替代零散调用 ElMessageBox.confirm）。
 * 核心契约：用户点击确认返回 `true`，取消或关闭返回 `false`，永不 reject（调用方无需 try/catch）；
 * 传入 `options.danger = true` 时将确认按钮样式切换为危险红色。
 */
export function confirmAction(
  message: string,
  title: string,
  options: ConfirmActionOptions = {}
): Promise<boolean> {
  return ElMessageBox.confirm(message, title, {
    type: options.type ?? 'warning',
    confirmButtonText: options.confirmText ?? '确认',
    cancelButtonText: options.cancelText ?? '取消',
    confirmButtonClass: options.danger ? 'el-button--danger' : undefined
  }).then(
    () => true,
    () => false
  )
}
