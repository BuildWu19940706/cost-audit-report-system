import test from 'node:test'
import assert from 'node:assert/strict'
import { httpClient } from '../../shared/http/http.ts'
import { approvalApi } from './api.ts'

test('批量审批保留相邻实例编号和审核意见', async (t) => {
  const gid = '9223372036854775806'
  const other = '9223372036854775807'
  const requests: unknown[] = []
  const original = httpClient.defaults.adapter
  t.after(() => { httpClient.defaults.adapter = original })
  httpClient.defaults.adapter = async (config) => {
    assert.equal(config.baseURL, '/api/v1')
    requests.push([config.method, config.url, JSON.parse(config.data)])
    return { config, status: 200, statusText: 'OK', headers: {},
      data: { code: 'OK', data: { succeeded: [{ relUnitGid: gid, processNode: 'COMPLETED' }],
        failed: [{ relUnitGid: other, message: '节点已变化' }] } } }
  }

  const body = { relUnitGids: [gid, other], actionType: 'PASS', reason: '同意' } as const
  const result = await approvalApi.batch(body)
  assert.equal(result.failed[0].relUnitGid, other)
  assert.deepEqual(requests, [['post', '/materials/batch-review', body]])
})
