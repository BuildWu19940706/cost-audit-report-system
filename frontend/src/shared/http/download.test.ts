import test from 'node:test'
import assert from 'node:assert/strict'
import { ApiError } from '../types/index.ts'
import { parseContentDispositionFilename, resolveBlobResponse } from './download.ts'
import { isDemoAuthFallbackAllowed, resolveAuthHeaderUser, registerAuthHeaderProvider } from './http.ts'

test('parseContentDispositionFilename: 解析 RFC 5987 UTF-8 编码文件名与常规 filename', () => {
  const utf8Header =
    "attachment; filename=\"fallback.xlsx\"; filename*=UTF-8''%E6%88%90%E6%9C%AC%E7%9B%91%E5%AE%A1%E6%8A%A5%E8%A1%A8_2025.xlsx"
  assert.equal(parseContentDispositionFilename(utf8Header), '成本监审报表_2025.xlsx')

  const lowerUtf8Header = "attachment; filename*=utf-8''%E5%AF%BC%E5%87%BA%20%E6%98%8E%E7%BB%86.csv"
  assert.equal(parseContentDispositionFilename(lowerUtf8Header), '导出 明细.csv')

  assert.equal(
    parseContentDispositionFilename('attachment; filename="report-2025.xlsx"'),
    'report-2025.xlsx'
  )
  assert.equal(
    parseContentDispositionFilename('attachment; filename=plain_export.xlsx'),
    'plain_export.xlsx'
  )
  assert.equal(parseContentDispositionFilename(undefined, '默认文件.xlsx'), '默认文件.xlsx')
})

test('resolveBlobResponse: 正常二进制 Blob 返回文件对象与解析后文件名', async () => {
  const bytes = new Uint8Array([0x50, 0x4b, 0x03, 0x04])
  const blob = new Blob([bytes], {
    type: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet'
  })
  const result = await resolveBlobResponse(
    {
      data: blob,
      status: 200,
      headers: {
        'content-type': 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',
        'content-disposition':
          "attachment; filename*=UTF-8''%E6%A0%87%E5%87%86%E5%AF%BC%E5%87%BA.xlsx"
      }
    },
    'fallback.xlsx'
  )

  assert.equal(result.filename, '标准导出.xlsx')
  assert.equal(result.blob.size, 4)
  assert.equal(
    result.contentType,
    'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet'
  )
})

test('resolveBlobResponse: 服务端返回 application/json 错误 Blob 时精确解包为 ApiError（零静默当 Excel 下载）', async () => {
  const errorPayload = {
    code: 'REV_CONFLICT',
    message: '数据已被其他用户更新，请刷新后重试',
    retryable: true,
    issues: [{ severity: 'BLOCKING', code: 'REV_CONFLICT', message: '版本冲突' }]
  }
  const blob = new Blob([JSON.stringify(errorPayload)], {
    type: 'application/json;charset=UTF-8'
  })

  await assert.rejects(
    () =>
      resolveBlobResponse({
        data: blob,
        status: 409,
        headers: {
          'content-type': 'application/json;charset=UTF-8'
        }
      }),
    (err: unknown) => {
      assert.ok(err instanceof ApiError, '必须抛出 ApiError 实例')
      assert.equal(err.code, 'REV_CONFLICT')
      assert.equal(err.message, '数据已被其他用户更新，请刷新后重试')
      assert.equal(err.retryable, true)
      assert.equal(err.httpStatus, 409)
      assert.equal(err.issues.length, 1)
      return true
    }
  )
})

test('resolveBlobResponse: 即使 HTTP 200 但响应头为 application/json 也拒绝静默下载并还原 ApiError', async () => {
  const errorPayload = {
    code: 'VALIDATION_ERROR',
    message: '导出行数超出 50000 行上限，请缩小筛选范围',
    retryable: false
  }
  const blob = new Blob([JSON.stringify(errorPayload)], { type: 'application/json' })

  await assert.rejects(
    () =>
      resolveBlobResponse({
        data: blob,
        status: 200,
        headers: {
          'Content-Type': 'application/json'
        }
      }),
    (err: unknown) => {
      assert.ok(err instanceof ApiError)
      assert.equal(err.code, 'VALIDATION_ERROR')
      assert.equal(err.message, '导出行数超出 50000 行上限，请缩小筛选范围')
      assert.equal(err.retryable, false)
      return true
    }
  )
})

test('http 认证头策略: 生产非 demo 构建绝不默认回退 X-User: admin，注入回调优先生效', () => {
  registerAuthHeaderProvider(null)
  assert.equal(isDemoAuthFallbackAllowed({ PROD: true, MODE: 'production' }), false)
  assert.equal(resolveAuthHeaderUser({ PROD: true, MODE: 'production' }), null)

  assert.equal(isDemoAuthFallbackAllowed({ PROD: true, MODE: 'demo' }), true)
  assert.equal(isDemoAuthFallbackAllowed({ PROD: false, MODE: 'development' }), true)
  assert.equal(resolveAuthHeaderUser({ PROD: false, MODE: 'development' }), 'admin')

  registerAuthHeaderProvider(() => 'auditor_01')
  try {
    assert.equal(resolveAuthHeaderUser({ PROD: true, MODE: 'production' }), 'auditor_01')
  } finally {
    registerAuthHeaderProvider(null)
  }
})
