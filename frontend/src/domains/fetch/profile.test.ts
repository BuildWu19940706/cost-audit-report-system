import test from 'node:test'
import assert from 'node:assert/strict'
import { httpClient } from '../../shared/http/http.ts'
import { fetchApi } from './api.ts'

test('取数方案更新保留模板编号与路由参数', async (t) => {
  const gid = '9223372036854775806'
  const other = '9223372036854775807'
  const requests: unknown[] = []
  const original = httpClient.defaults.adapter
  t.after(() => { httpClient.defaults.adapter = original })
  httpClient.defaults.adapter = async (config) => {
    assert.equal(config.baseURL, '/api/v1')
    requests.push([config.method, config.url, JSON.parse(config.data)])
    return { config, status: 200, statusText: 'OK', headers: {},
      data: { code: 'OK', data: { profileGid: gid } } }
  }

  const body = { profileCode: 'P', profileName: '方案', enabled: true, description: '',
    items: [{ tmplGid: other, blockKey: 'B', planKey: 'A', extraParams: { year: '2026' } }] }
  await fetchApi.update(gid, body)
  assert.deepEqual(requests, [['put', `/fetch-profiles/${gid}`, body]])
})
