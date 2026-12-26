import test from 'node:test'
import assert from 'node:assert/strict'
import { buildCsvContent, escapeCsvCell } from './csvExport.ts'

test('AT104/AT105: 普通 CSV 遵循 visible 列、UTF-8 BOM、单行中文表头、无编码行、序号与填报单位顺序正确', () => {
  const fields = [
    { fieldCode: 'f1', fieldName: '合同号', headerPath: '基础信息', dataType: 'TEXT', visible: true, exportable: true },
    { fieldCode: 'f2', fieldName: '内部备注', dataType: 'TEXT', visible: true, exportable: false },
    { fieldCode: 'f3', fieldName: '隐藏整表列', dataType: 'TEXT', visible: false, exportable: true },
    { fieldCode: 'f4', fieldName: '是否含税', dataType: 'BOOLEAN', visible: true, exportable: true },
    { fieldCode: 'f5', fieldName: '服务类型', dataType: 'ENUM', enumCode: 'SVC', visible: true, exportable: true },
    { fieldCode: 'f6', fieldName: '金额', dataType: 'NUMBER', visible: true, exportable: true }
  ]
  const enums = [{ code: 'SVC', options: [{ value: 'PIPE', label: '管线代维' }] }]
  const rows = [
    {
      sourceCompName: '华东管道分公司',
      values: { f1: '00123', f2: '含,逗号"引号"\n换行', f3: '不可泄露', f4: '1', f5: 'PIPE', f6: '0' }
    },
    {
      sourceCompName: '华北管道分公司',
      values: { f1: '=SUM(A1:A2)', f2: '-123.45', f3: '不可泄露2', f4: false, f5: 'PIPE', f6: null }
    }
  ]

  const csv = buildCsvContent(fields, rows, {
    showRowNo: true,
    rowNoStart: 41,
    showReportingOrg: true,
    enums
  })

  assert.equal(csv.charCodeAt(0), 0xfeff, '必须带 UTF-8 BOM')
  const body = csv.slice(1)
  assert.ok(!body.includes('__ORG__'), '禁止输出 __ORG__')
  assert.ok(!body.includes('__ROW_NO__'), '禁止输出 __ROW_NO__')
  assert.ok(!body.includes('不可泄露'), '隐藏业务字段不得导出')

  const firstLineEnd = body.indexOf('\r\n')
  const headerLine = body.slice(0, firstLineEnd)
  assert.equal(headerLine, '"序号","填报单位","基础信息/合同号","内部备注","是否含税","服务类型","金额"')
  assert.ok(body.includes('"41","华东管道分公司","00123"'))
  assert.ok(body.includes('"是","管线代维","0"'))
  assert.ok(body.includes('"42","华北管道分公司","\'=SUM(A1:A2)","-123.45","否","管线代维",""'))
})

test('AT105: CSV 公式注入防护转义危险前缀并保留纯负数原值', () => {
  assert.equal(escapeCsvCell('=1+1'), `"'=1+1"`)
  assert.equal(escapeCsvCell('+1+1'), `"'+1+1"`)
  assert.equal(escapeCsvCell('@SUM(A1)'), `"'@SUM(A1)"`)
  assert.equal(escapeCsvCell('-cmd|calc'), `"'-cmd|calc"`)
  assert.equal(escapeCsvCell('-123.45'), '"-123.45"')
})
