import { ElMessageBox } from 'element-plus'

export function confirmAction(message: string, title: string) {
  return ElMessageBox.confirm(message, title, {
    type: 'warning', confirmButtonText: '确认', cancelButtonText: '取消'
  }).then(() => true, () => false)
}
