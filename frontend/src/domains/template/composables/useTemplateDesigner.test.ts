import test from 'node:test'
import assert from 'node:assert/strict'
import type { TemplateVersion } from '../types.ts'
import {
  buildBlock,
  buildField,
  buildItem,
  editDraft,
  hasUnsavedChanges,
  isLocalFormPending,
  loadedDraft,
  publishWarnings,
  previewHeaders,
  saveResult
} from './draft.ts'

function freeze<T>(value: T): T {
  if (value && typeof value === 'object') {
    Object.values(value).forEach(freeze)
    Object.freeze(value)
  }
  return value
}

const version: TemplateVersion = {
  tmplVersionGid: '101', tmplGid: '100', versionNo: 2, versionState: 'DRAFT',
  draftRev: 7, readOnly: false, tmplCode: 'T', tmplName: '成本', scopeType: 'COMMON',
  manifest: { tmplName: '成本' }, blocks: []
}
const initial = freeze(loadedDraft(freeze(version)))
test('维度块默认固定列与新增字段、项目和单元格覆写在深冻结快照间隔离', () => {
  const next = editDraft(initial.version, v => {
    const block = buildBlock({ blockKey: 'B', blockName: '成本' },
      { tableType: 'DIMENSION', typeCode: 'DIMENSION', storageMode: 'DIM_JSON' })
    v.blocks.push(block)
    const field = buildField(3, false)
    field.headerPath = '成本/本期'
    const item = buildItem(1)
    item.cellConfig[field.fieldKey] = { required: true }
    block.fields.push(field)
    block.items.push(item)
  })
  const source = freeze(next.version)
  const key = source.blocks[0].fields[2].fieldKey
  const changed = editDraft(source, v => {
    v.blocks[0].fields[2].headerPath = '预算'
    v.blocks[0].items[0].cellConfig[key].required = false
  })
  assert.deepEqual(initial.version.blocks, [])
  assert.equal(source.blocks[0].items[0].cellConfig[key].required, true)
  assert.equal(changed.version.blocks[0].items[0].cellConfig[key].required, false)
  assert.deepEqual(previewHeaders(source.blocks[0]).map(n => n.label), ['项目编码', '项目名称', '成本'])
  assert.equal(previewHeaders(source.blocks[0])[2].children?.[0].label, '本期')
  assert.equal(previewHeaders(changed.version.blocks[0])[2].label, '预算')
  assert.equal(changed.dirty, true)
  assert.equal(changed.version.draftRev, 7)
})

test('加载旧明细配置时保留禁止导入策略并修复默认分页，不改动响应对象', () => {
  const block = buildBlock({ blockKey: 'D', blockName: '明细' },
    { tableType: 'DETAIL', typeCode: 'DETAIL_JSON', storageMode: 'DTL_JSON' })
  delete block.queryConfig.excelImportPolicy
  block.queryConfig.allowExcelImport = false
  block.queryConfig.defaultPageSize = -1
  const draft = loadedDraft(freeze({ ...version, blocks: [block] }))
  assert.equal(draft.version.blocks[0].queryConfig.excelImportPolicy, 'DISABLED')
  assert.equal(draft.version.blocks[0].queryConfig.defaultPageSize, 20)
  assert.equal(block.queryConfig.defaultPageSize, -1)
  assert.equal(draft.dirty, false)
})

test('面板提交后继续编辑不影响已提交快照，冲突保留内容与修订号', () => {
  const local = structuredClone(initial.version)
  local.manifest.tmplName = '本地修改'
  const edited = freeze(editDraft(local))
  local.manifest.tmplName = '下一次输入'
  const conflict = saveResult(edited, 'REV_CONFLICT')
  assert.equal(conflict, edited)
  assert.equal(conflict.version.manifest.tmplName, '本地修改')
  assert.equal(conflict.dirty, true)
  assert.equal(conflict.version.draftRev, 7)
  const saved = saveResult(edited, { ...edited.version, draftRev: 8 })
  assert.equal(saved.version.draftRev, 8)
  assert.equal(saved.dirty, false)
  assert.equal(edited.version.draftRev, 7)
})

test('D-04/D-05: 新建局部表单不误置 pending，放弃或切换后脏状态可逆恢复干净态', () => {
  // 1. 干净草稿下点击新建规则（表单引用从 null -> 新对象），不应置 pending
  const createdForm = { ruleKey: 'R_NEW', ruleName: '新建计算规则', expressionText: '' }
  assert.equal(isLocalFormPending(createdForm, null), false)

  const pendingBySource: Record<string, boolean> = {}
  pendingBySource.rules = isLocalFormPending(createdForm, null)
  assert.equal(hasUnsavedChanges(false, pendingBySource), false)

  // 2. 用户实际编辑当前表单字段（引用不变，value === previous），触发 pending = true
  createdForm.expressionText = 'colA + colB'
  pendingBySource.rules = isLocalFormPending(createdForm, createdForm)
  assert.equal(pendingBySource.rules, true)
  assert.equal(hasUnsavedChanges(false, pendingBySource), true)

  // 3. 用户点击左侧另一条已有规则放弃未写入编辑（引用切换），pending 复位为 false，顶层脏态可逆恢复干净
  const existingRuleForm = { ruleKey: 'R_OLD', ruleName: '既有规则', expressionText: 'colA' }
  pendingBySource.rules = isLocalFormPending(existingRuleForm, createdForm)
  assert.equal(pendingBySource.rules, false)
  assert.equal(hasUnsavedChanges(false, pendingBySource), false)

  // 4. 若草稿本身已脏，即使局部 pending 复位，顶层仍保持未保存状态
  assert.equal(hasUnsavedChanges(true, pendingBySource), true)

  // 5. 清空表单（null）时 pending 必须为 false
  assert.equal(isLocalFormPending(null, existingRuleForm), false)
})

test('AT98 查询草稿升级分页档位并展示非阻断单位提醒', () => {
  const block = buildBlock({ blockKey: 'Q', blockName: '查询' },
    { tableType: 'QUERY', typeCode: 'QUERY', storageMode: 'QUERY_ONLY' })
  block.queryConfig.pageSizes = [20, 1000]
  block.queryConfig.defaultPageSize = 1000
  block.queryConfig.pagination = false
  const draft = loadedDraft(freeze({ ...version, blocks: [block] }))
  assert.equal(draft.dirty, true)
  assert.equal(loadedDraft({ ...draft.version }).dirty, false)
  assert.equal(loadedDraft({ ...version, readOnly: true, blocks: [block] }).dirty, false)
  assert.deepEqual(draft.version.blocks[0].queryConfig.pageSizes, [20, 500])
  assert.equal(draft.version.blocks[0].queryConfig.defaultPageSize, 500)
  assert.equal(block.queryConfig.defaultPageSize, 1000)
  assert.match(publishWarnings([{ code: 'QUERY_MISSING_VISIBLE_ORG_FIELD', severity: 'WARNING',
    blockKey: 'Q', message: '缺少可见单位列' }]), /【Q】缺少可见单位列/)
  assert.equal(publishWarnings([]), '')
})
