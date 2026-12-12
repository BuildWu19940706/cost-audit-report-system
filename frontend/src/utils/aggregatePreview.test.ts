import test from 'node:test'
import assert from 'node:assert/strict'
import { aggregatePreviewRows } from './aggregatePreview.ts'

test('合格来源：已声明无相关业务 / 正常数据 / 其余状态未知', () => {
  const preview = {
    eligibleSources: [
      { compId: 'c1', compName: '单位甲', status: 'NO_BUSINESS' },
      { compId: 'c2', compName: '单位乙', status: 'HAS_DATA' },
      { compId: 'c3', compName: '单位丙', status: 'PENDING' }
    ],
    missingSources: []
  }
  assert.deepEqual(aggregatePreviewRows(preview), [
    { compId: 'c1', compName: '单位甲', status: '已声明无相关业务' },
    { compId: 'c2', compName: '单位乙', status: '正常数据' },
    { compId: 'c3', compName: '单位丙', status: '状态未知' }
  ])
})

test('缺失来源：未提报与审核中使用服务端 reason 原文', () => {
  const preview = {
    eligibleSources: [],
    missingSources: [
      { compId: 'c4', compName: '单位丁', reason: '未提报' },
      { compId: 'c5', compName: '单位戊', reason: '审核中' }
    ]
  }
  assert.deepEqual(aggregatePreviewRows(preview), [
    { compId: 'c4', compName: '单位丁', status: '未提报' },
    { compId: 'c5', compName: '单位戊', status: '审核中' }
  ])
})

test('空入参：null / undefined / 空对象返回空数组', () => {
  assert.deepEqual(aggregatePreviewRows(null), [])
  assert.deepEqual(aggregatePreviewRows(undefined), [])
  assert.deepEqual(aggregatePreviewRows({}), [])
})

test('不修改输入对象', () => {
  const preview = {
    eligibleSources: [{ compId: 'c1', compName: '单位甲', status: 'NO_BUSINESS' }],
    missingSources: [{ compId: 'c4', compName: '单位丁', reason: '未提报' }]
  }
  const snapshot = JSON.stringify(preview)
  aggregatePreviewRows(preview)
  assert.equal(JSON.stringify(preview), snapshot)
})
