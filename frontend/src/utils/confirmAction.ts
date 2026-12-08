import { ElMessageBox } from 'element-plus'

export interface ConfirmActionOptions {
  type?: 'warning' | 'info' | 'error' | 'success'
  confirmText?: string
  cancelText?: string
  danger?: boolean
}

export function confirmAction(message: string, title: string, options: ConfirmActionOptions = {}) {
  return ElMessageBox.confirm(message, title, {
    type: options.type ?? 'warning',
    confirmButtonText: options.confirmText ?? '确认',
    cancelButtonText: options.cancelText ?? '取消',
    confirmButtonClass: options.danger ? 'el-button--danger' : undefined
  }).then(() => true, () => false)
}
