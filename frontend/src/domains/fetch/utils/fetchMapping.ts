/**
 * 取数规则「返回字段映射」与接口契约的纯逻辑。
 * 契约来源：OOS_PC_RPT_RESOURCE.CONTRACT_JSON.returnFields（后端 /api/v1/meta/resources 的 contract 字段）。
 */

export interface FetchMappingRow {
  sourceField?: string
  targetField?: string
  unitMultiplier?: string
  [key: string]: unknown
}

export type MappingSourceIssueType = 'EMPTY' | 'NOT_IN_CONTRACT'

export interface MappingSourceIssue {
  sourceField: string
  targetField: string
  type: MappingSourceIssueType
}

export interface MappingIssue extends MappingSourceIssue {
  blockKey: string
  blockName: string
  planKey: string
  planName: string
}

export interface BlockLike {
  blockKey?: unknown
  blockName?: unknown
  fetchPlans?: unknown
}

export interface ResourceLike {
  resourceGid?: unknown
  contract?: unknown
  contractJson?: unknown
}

function readText(value: unknown): string {
  return value == null ? '' : String(value).trim()
}

/**
 * 解析接口契约中的返回字段清单：兼容对象契约与 JSON 字符串，去空、去重并保持声明顺序。
 * 解析失败或未声明 returnFields 时返回空数组（调用方据此降级为可手填）。
 */
export function resolveContractFields(contract: unknown): string[] {
  let parsed: unknown = contract
  if (typeof contract === 'string') {
    try {
      parsed = JSON.parse(contract)
    } catch {
      return []
    }
  }
  if (!parsed || typeof parsed !== 'object' || !('returnFields' in parsed)) return []
  const raw = parsed.returnFields
  if (!Array.isArray(raw)) return []
  const fields: string[] = []
  const seen = new Set<string>()
  for (const item of raw) {
    if (typeof item !== 'string' && typeof item !== 'number') continue
    const key = readText(item)
    if (!key || seen.has(key)) continue
    seen.add(key)
    fields.push(key)
  }
  return fields
}

export function usedSourceFields(mappings: FetchMappingRow[]): string[] {
  const used: string[] = []
  const seen = new Set<string>()
  for (const row of mappings || []) {
    const key = readText(row?.sourceField)
    if (!key || seen.has(key)) continue
    seen.add(key)
    used.push(key)
  }
  return used
}

/**
 * 判定单行映射的来源字段问题。
 * 只有填了目标字段的行才算“待写入”，因此空目标字段的空行不算问题；
 * 契约缺失（空清单）时不判定 NOT_IN_CONTRACT，由界面提示降级手填。
 */
export function sourceFieldIssue(mapping: FetchMappingRow | null | undefined, contractFields: string[]): MappingSourceIssueType | null {
  const target = readText(mapping?.targetField)
  if (!target) return null
  const source = readText(mapping?.sourceField)
  if (!source) return 'EMPTY'
  if (!contractFields || !contractFields.length) return null
  return contractFields.includes(source) ? null : 'NOT_IN_CONTRACT'
}

/** 契约中尚未被任何映射行引用的字段（保持契约声明顺序）。 */
export function unmappedContractFields(mappings: FetchMappingRow[], contractFields: string[]): string[] {
  const used = new Set(usedSourceFields(mappings || []))
  return (contractFields || []).filter((f) => !used.has(f))
}

/**
 * 生成“同名字段”映射：契约字段与本块字段编码完全一致且尚未被引用时补一行。
 * 只补缺失，不覆盖已有行；同一来源可映射到多个目标，因此不按目标去重。
 */
export function buildSameNameMappings(
  contractFields: string[],
  targetFieldCodes: string[],
  usedSources: string[]
): FetchMappingRow[] {
  const targets = new Set((targetFieldCodes || []).map(readText).filter(Boolean))
  const used = new Set((usedSources || []).map(readText).filter(Boolean))
  const rows: FetchMappingRow[] = []
  for (const field of contractFields || []) {
    if (!targets.has(field) || used.has(field)) continue
    rows.push({ sourceField: field, targetField: field, unitMultiplier: '' })
  }
  return rows
}

export interface RepairResult {
  mappings: FetchMappingRow[]
  repaired: number
}

/** 把“不在契约内”的行按目标字段同名修复（目标字段编码本身在契约内才修）。 */
export function repairSourceFieldsByName(mappings: FetchMappingRow[], contractFields: string[]): RepairResult {
  let repaired = 0
  const next = (mappings || []).map((row) => {
    const cloned = { ...row }
    if (sourceFieldIssue(row, contractFields) !== 'NOT_IN_CONTRACT') return cloned
    const target = readText(row?.targetField)
    if (!(contractFields || []).includes(target)) return cloned
    cloned.sourceField = target
    repaired++
    return cloned
  })
  return { mappings: next, repaired }
}

/** 剔除来源字段为空或不在契约内的行，同时清掉来源与目标都未填的空行。 */
export function removeInvalidMappings(mappings: FetchMappingRow[], contractFields: string[]): FetchMappingRow[] {
  return (mappings || []).filter((row) => {
    if (!readText(row?.sourceField) && !readText(row?.targetField)) return false
    return !sourceFieldIssue(row, contractFields)
  })
}

/**
 * 落库前扫描整份模板：汇总所有数据块、所有取数规则里来源字段为空的映射。
 * 与 sourceFieldIssue 同口径：契约缺失时只统计空来源，不误报契约问题。
 */
export function collectMappingIssues(blocks: BlockLike[], resources: ResourceLike[]): MappingIssue[] {
  const contractByResource = new Map<string, string[]>()
  for (const res of resources || []) {
    const gid = readText(res?.resourceGid)
    if (!gid) continue
    contractByResource.set(gid, resolveContractFields(res?.contract ?? res?.contractJson))
  }

  const issues: MappingIssue[] = []
  for (const block of blocks || []) {
    const plans: unknown[] = Array.isArray(block?.fetchPlans) ? block.fetchPlans : []
    for (const plan of plans) {
      if (!plan || typeof plan !== 'object' || !('mappings' in plan)) continue
      const mappings = Array.isArray(plan?.mappings) ? (plan.mappings as FetchMappingRow[]) : []
      if (!mappings.length) continue
      const contractFields = contractByResource.get(readText('resourceGid' in plan ? plan.resourceGid : '')) || []
      for (const row of mappings) {
        const type = sourceFieldIssue(row, contractFields)
        if (!type) continue
        issues.push({
          blockKey: readText(block?.blockKey),
          blockName: readText(block?.blockName),
          planKey: readText('planKey' in plan ? plan.planKey : ''),
          planName: readText('planName' in plan ? plan.planName : ''),
          sourceField: readText(row?.sourceField),
          targetField: readText(row?.targetField),
          type
        })
      }
    }
  }
  return issues
}
