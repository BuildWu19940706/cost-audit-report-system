import type { DecimalText } from '../types/index.ts'

export type DecimalDisplayFormat =
  | 'PLAIN'
  | 'NUMBER'
  | 'THOUSAND'
  | 'THOUSANDS'
  | 'CURRENCY'
  | 'PERCENT'
  | (string & {})

const DECIMAL_PATTERN = /^([+-]?)(?:(\d+)(?:\.(\d*))?|\.(\d+))(?:[eE]([+-]?\d+))?$/
const MAX_ABS_EXPONENT = 1000
const MAX_SCALE = 100

/**
 * 纯字符解析带符号十进制整数（用于科学计数法指数位），不经过浮点解析。
 * 超出安全绝对值上限时返回 null，避免后续补零分配巨量内存或抛 RangeError。
 */
function parseSignedInt(raw: string): number | null {
  let sign = 1
  let idx = 0
  if (raw[0] === '-') {
    sign = -1
    idx = 1
  } else if (raw[0] === '+') {
    idx = 1
  }
  let acc = 0
  for (; idx < raw.length; idx++) {
    acc = acc * 10 + (raw.charCodeAt(idx) - 48)
    if (acc > MAX_ABS_EXPONENT) {
      return null
    }
  }
  return sign * acc
}

function normalizeScale(scale?: number | null): number {
  if (scale === undefined || scale === null) return 2
  if (typeof scale !== 'number' || scale !== scale || scale === Infinity || scale === -Infinity) {
    return 2
  }
  if (scale <= 0) return 0
  return Math.min(Math.floor(scale), MAX_SCALE)
}

function stripLeadingZeros(digits: string): string {
  let idx = 0
  while (idx < digits.length - 1 && digits.charCodeAt(idx) === 48) {
    idx++
  }
  return digits.slice(idx) || '0'
}

function isAllZeros(digits: string): boolean {
  for (let i = 0; i < digits.length; i++) {
    if (digits.charCodeAt(i) !== 48) return false
  }
  return true
}

function addOneToDigitString(digits: string): { value: string; carry: boolean } {
  const chars = digits.split('')
  let carry = 1
  for (let i = chars.length - 1; i >= 0 && carry > 0; i--) {
    const next = chars[i].charCodeAt(0) - 48 + carry
    if (next >= 10) {
      chars[i] = '0'
      carry = 1
    } else {
      chars[i] = String.fromCharCode(48 + next)
      carry = 0
    }
  }
  return { value: chars.join(''), carry: carry > 0 }
}

function roundHalfUp(
  intDigits: string,
  fracDigits: string,
  scale: number
): { intPart: string; fracPart: string } {
  if (fracDigits.length <= scale) {
    return {
      intPart: intDigits,
      fracPart: scale > 0 ? fracDigits + '0'.repeat(scale - fracDigits.length) : ''
    }
  }

  const nextDigit = fracDigits.charCodeAt(scale) - 48
  let keptFrac = fracDigits.slice(0, scale)
  let nextInt = intDigits

  if (nextDigit >= 5) {
    if (scale > 0) {
      const fracAdded = addOneToDigitString(keptFrac)
      keptFrac = fracAdded.value
      if (fracAdded.carry) {
        const intAdded = addOneToDigitString(nextInt)
        nextInt = intAdded.carry ? `1${intAdded.value}` : intAdded.value
      }
    } else {
      const intAdded = addOneToDigitString(nextInt)
      nextInt = intAdded.carry ? `1${intAdded.value}` : intAdded.value
    }
  }

  return { intPart: nextInt, fracPart: keptFrac }
}

function groupThousands(intDigits: string): string {
  return intDigits.replace(/\B(?=(\d{3})+(?!\d))/g, ',')
}

/**
 * 纯字符串高精度十进制展示格式化（封堵 P0-06 / G5）。
 *
 * - 严禁经浮点转换，通过正则拆分符号/整数/小数/指数，在纯字符串层面执行
 *   科学计数展开、PERCENT 小数点右移两位、HALF_UP 四舍五入、补零与千分位分组；
 * - 精确区分空值（null / undefined / "" -> ""）与 "0"（"0.00" 等）；
 * - 非数字文本原样返回。
 */
export function formatDecimalString(
  raw: DecimalText | number | null | undefined,
  displayFormat: DecimalDisplayFormat = 'PLAIN',
  scale?: number | null
): string {
  if (raw === null || raw === undefined) return ''
  if (typeof raw === 'number' && (raw !== raw || raw === Infinity || raw === -Infinity)) {
    return String(raw)
  }

  const trimmed = String(raw).trim()
  if (trimmed === '') return ''

  const match = DECIMAL_PATTERN.exec(trimmed)
  if (!match) return trimmed

  const rawSign = match[1]
  const rawInt = match[2] ?? '0'
  const rawFrac = match[3] ?? match[4] ?? ''
  const rawExp = match[5] ?? ''

  const format = String(displayFormat || 'PLAIN').trim().toUpperCase()
  const targetScale = normalizeScale(scale)

  const exp = rawExp ? parseSignedInt(rawExp) : 0
  if (exp === null) return trimmed
  const combinedDigits = rawInt + rawFrac
  let pointPos = rawInt.length + exp
  if (format === 'PERCENT') {
    pointPos += 2
  }

  let intDigits: string
  let fracDigits: string
  if (pointPos <= 0) {
    intDigits = '0'
    fracDigits = '0'.repeat(-pointPos) + combinedDigits
  } else if (pointPos >= combinedDigits.length) {
    intDigits = combinedDigits + '0'.repeat(pointPos - combinedDigits.length)
    fracDigits = ''
  } else {
    intDigits = combinedDigits.slice(0, pointPos)
    fracDigits = combinedDigits.slice(pointPos)
  }

  intDigits = stripLeadingZeros(intDigits)
  const rounded = roundHalfUp(intDigits, fracDigits, targetScale)

  const isZero = rounded.intPart === '0' && isAllZeros(rounded.fracPart)
  const sign = rawSign === '-' && !isZero ? '-' : ''

  const useThousands = format === 'THOUSAND' || format === 'THOUSANDS' || format === 'CURRENCY'
  const formattedInt = useThousands ? groupThousands(rounded.intPart) : rounded.intPart
  const decimalBody = targetScale > 0 ? `${formattedInt}.${rounded.fracPart}` : formattedInt

  if (format === 'CURRENCY') {
    return `${sign}¥${decimalBody}`
  }
  if (format === 'PERCENT') {
    return `${sign}${decimalBody}%`
  }
  return `${sign}${decimalBody}`
}
