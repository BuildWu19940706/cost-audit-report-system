import test from 'node:test'
import assert from 'node:assert/strict'
import { httpClient } from '../../shared/http/http.ts'
import { queryApi } from './api.ts'

test('全量 CSV 只发送已查询的块、单位、筛选条件并解包文件', async (t) => {
  const gid = '9223372036854775806'
  const requests: unknown[] = []
  const original = httpClient.defaults.adapter
  t.after(() => { httpClient.defaults.adapter = original })
  httpClient.defaults.adapter = async (config) => {
    assert.equal(config.baseURL, '/api/v1')
    requests.push([config.method, config.url, JSON.parse(config.data)])
    assert.equal(config.responseType, 'blob')
    return { config, status: 200, statusText: 'OK', headers: { 'content-disposition': 'attachment; filename="export.csv"' },
      data: new Blob(['完整数据'], { type: 'text/csv' }) }
  }

  const criteria = { blockKey: 'B', compIds: ['C1', 'C2'], filters: { name: '天然气' } }
  const file = await queryApi.csv(gid, { ...criteria, pageNum: 3, pageSize: 20 }, '备用.csv')
  assert.deepEqual(requests, [['post', `/materials/${gid}/query/export-csv`, criteria]])
  assert.equal(file.filename, 'export.csv')
  assert.equal(await file.blob.text(), '完整数据')
})

test('全量导出超限时还原 JSON 错误，不重试分页下载', async (t) => {
  const original = httpClient.defaults.adapter
  t.after(() => { httpClient.defaults.adapter = original })
  let calls = 0
  httpClient.defaults.adapter = async (config) => {
    calls++
    const body = JSON.stringify({ code: 'VALIDATION_ERROR', message: '超出导出上限' })
    return {
      config, status: 200, statusText: 'OK', headers: {},
      data: new Blob([body], { type: 'application/json' })
    }
  }
  await assert.rejects(queryApi.csv('9223372036854775806', {
    blockKey: 'B', compIds: ['C1'], filters: {}, pageNum: 1, pageSize: 20
  }, '查询.csv'), { code: 'VALIDATION_ERROR', message: '超出导出上限' })
  assert.equal(calls, 1)
})
