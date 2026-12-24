import test from 'node:test'
import assert from 'node:assert/strict'
import { httpClient } from '../../shared/http/http.ts'
import { taskApi } from './api.ts'

test('换版预检和采用传递完整的 19 位 GID', async (t) => {
  const gid = '9223372036854775806'
  const other = '9223372036854775807'
  const requests: unknown[] = []
  const original = httpClient.defaults.adapter
  t.after(() => { httpClient.defaults.adapter = original })
  httpClient.defaults.adapter = async (config) => {
    assert.equal(config.baseURL, '/api/v1')
    requests.push([config.method, config.url, JSON.parse(config.data)])
    return { config, status: 200, statusText: 'OK', headers: {},
      data: { code: 'OK', data: { migrationGid: other } } }
  }

  const preview = await taskApi.preview(gid, { targetVersionGid: other })
  await taskApi.adopt(gid, { migrationGid: preview.migrationGid })
  assert.deepEqual(requests, [
    ['post', `/bindings/${gid}/preview`, { targetVersionGid: other }],
    ['post', `/bindings/${gid}/adopt`, { migrationGid: other }]
  ])
})

test('任务版本复制、取数方案绑定与解绑保持 GID 和空值契约', async (t) => {
  const task = '9223372036854775805'
  const version = '9223372036854775806'
  const profile = '9223372036854775807'
  const original = httpClient.defaults.adapter
  t.after(() => { httpClient.defaults.adapter = original })
  const requests: unknown[] = []
  httpClient.defaults.adapter = async (config) => {
    requests.push([config.method, config.url, JSON.parse(config.data)])
    return { config, status: 200, statusText: 'OK', headers: {}, data: { code: 'OK', data: {} } }
  }
  const copy = {
    fromVersionGid: version, fetchProfileGid: profile, calVersion: 'D2', versionName: '复制版', detailDesc: ''
  }
  await taskApi.copy(task, copy)
  await taskApi.setProfile(version, { fetchProfileGid: profile })
  await taskApi.setProfile(version, { fetchProfileGid: null })
  assert.deepEqual(requests, [
    ['post', `/tasks/${task}/data-versions/copy`, copy],
    ['patch', `/data-versions/${version}/fetch-profile`, { fetchProfileGid: profile }],
    ['patch', `/data-versions/${version}/fetch-profile`, { fetchProfileGid: null }]
  ])
})
