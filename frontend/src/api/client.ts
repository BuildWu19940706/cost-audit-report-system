import axios from 'axios'
import { ElMessage } from 'element-plus'

export const api = axios.create({
  baseURL: '/api/v1',
  timeout: 60000
})

api.interceptors.request.use((config) => {
  const user = localStorage.getItem('rpt_current_user') || 'admin'
  config.headers['X-User'] = user
  return config
})

api.interceptors.response.use(
  (resp) => {
    if (resp.config.responseType === 'blob') {
      return resp
    }
    const body = resp.data
    if (body && body.code && body.code !== 'OK') {
      ElMessage.error(body.message || '请求失败')
      return Promise.reject(body)
    }
    return body?.data ?? body
  },
  async (err) => {
    let data = err.response?.data
    // responseType: 'blob' 请求失败时，err.response.data 为 Blob，需异步解包还原后端真实错误消息
    if (data instanceof Blob) {
      try {
        const text = await data.text()
        data = JSON.parse(text)
      } catch {
        // 非 JSON 保持原始错误提示
      }
    }
    const msg = data?.message || err.message || '服务端异常'
    ElMessage.error(msg)
    return Promise.reject(data || err)
  }
)
