import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { fileURLToPath } from 'node:url'
import { dirname, join } from 'node:path'
import { formatDecimalString } from './decimalFormat.ts'

// 覆盖规则：P0-06 / G5（18 位大金额、进位、负数、科学计数法、百分比右移、千分位、null vs "0"、源码零 Number()/parseFloat()）

test('G5: 18 位大金额与千分位逐字符精确格式化，零浮点精度损失', () => {
  assert.equal(formatDecimalString('1234567890123456.78', 'PLAIN', 2), '1234567890123456.78')
  assert.equal(formatDecimalString('1234567890123456.78', 'NUMBER', 2), '1234567890123456.78')
  assert.equal(formatDecimalString('1234567890123456.78', 'THOUSANDS', 2), '1,234,567,890,123,456.78')
  assert.equal(formatDecimalString('1234567890123456.78', 'THOUSAND', 2), '1,234,567,890,123,456.78')
  assert.equal(formatDecimalString('1234567890123456.78', 'CURRENCY', 2), '¥1,234,567,890,123,456.78')
})

test('G5: 超长整数跨位 HALF_UP 进位与补零', () => {
  assert.equal(formatDecimalString('1234567890123456789.995', 'PLAIN', 2), '1234567890123456790.00')
  assert.equal(formatDecimalString('1234567890123456789.995', 'THOUSANDS', 2), '1,234,567,890,123,456,790.00')
  assert.equal(formatDecimalString('999999999999999999.999', 'PLAIN', 2), '1000000000000000000.00')
  assert.equal(formatDecimalString('1234567890123456789', 'PLAIN', 4), '1234567890123456789.0000')
  assert.equal(formatDecimalString('1234567890123456789.5', 'PLAIN', 0), '1234567890123456790')
})

test('G5: 负数精确格式化与负零归一化', () => {
  assert.equal(formatDecimalString('-9876543210987654.321', 'PLAIN', 2), '-9876543210987654.32')
  assert.equal(formatDecimalString('-9876543210987654.325', 'PLAIN', 2), '-9876543210987654.33')
  assert.equal(formatDecimalString('-9876543210987654.321', 'THOUSANDS', 3), '-9,876,543,210,987,654.321')
  assert.equal(formatDecimalString('-9876543210987654.321', 'CURRENCY', 2), '-¥9,876,543,210,987,654.32')
  assert.equal(formatDecimalString('-0.0001', 'PLAIN', 2), '0.00')
  assert.equal(formatDecimalString('-0', 'PLAIN', 2), '0.00')
})

test('G5: 科学计数法输入纯字符串展开无损格式化', () => {
  assert.equal(formatDecimalString('1.23e-5', 'PLAIN', 7), '0.0000123')
  assert.equal(formatDecimalString('1.23E-4', 'PLAIN', 6), '0.000123')
  assert.equal(formatDecimalString('1.5e+18', 'PLAIN', 2), '1500000000000000000.00')
  assert.equal(formatDecimalString('1.5e+18', 'THOUSANDS', 0), '1,500,000,000,000,000,000')
  assert.equal(formatDecimalString('-2.345e-3', 'PERCENT', 3), '-0.235%')
})

test('G5: PERCENT 小数点精确右移两位且保留超高精度', () => {
  assert.equal(formatDecimalString('0.123456789012345678', 'PERCENT', 16), '12.3456789012345678%')
  assert.equal(formatDecimalString('0.123456789012345678', 'PERCENT', 4), '12.3457%')
  assert.equal(formatDecimalString('0.125', 'PERCENT', 1), '12.5%')
  assert.equal(formatDecimalString('1', 'PERCENT', 2), '100.00%')
  assert.equal(formatDecimalString('0', 'PERCENT', 2), '0.00%')
})

test('G5: null / undefined / 空串 与 "0" 精确区分，非数字原样返回', () => {
  assert.equal(formatDecimalString(null, 'PLAIN', 2), '')
  assert.equal(formatDecimalString(undefined, 'THOUSANDS', 2), '')
  assert.equal(formatDecimalString('', 'PERCENT', 2), '')
  assert.equal(formatDecimalString('   ', 'PLAIN', 2), '')
  assert.equal(formatDecimalString('0', 'PLAIN', 2), '0.00')
  assert.equal(formatDecimalString('0', 'THOUSANDS', 2), '0.00')
  assert.equal(formatDecimalString('0', 'CURRENCY', 2), '¥0.00')
  assert.equal(formatDecimalString('N/A', 'PLAIN', 2), 'N/A')
})

test('G5 边界防护: 超大指数原样安全返回且 scale 上限受控', () => {
  assert.equal(formatDecimalString('1e999999999', 'PLAIN', 2), '1e999999999')
  assert.equal(formatDecimalString('1e-999999999', 'PLAIN', 2), '1e-999999999')
  assert.equal(formatDecimalString('1.5', 'PLAIN', 1000000).length, 102)
})

test('G5 静态守护: decimalFormat.ts 源码严禁调用 Number() 或 parseFloat()', () => {
  const dir = dirname(fileURLToPath(import.meta.url))
  const source = readFileSync(join(dir, 'decimalFormat.ts'), 'utf8')
  assert.equal(/\bNumber\s*\(/.test(source), false, '禁止调用 Number()')
  assert.equal(/\bparseFloat\s*\(/.test(source), false, '禁止调用 parseFloat()')
})
