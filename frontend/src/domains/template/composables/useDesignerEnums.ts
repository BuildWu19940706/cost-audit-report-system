import { computed } from 'vue'
import { useMetaStore } from '../../../stores/meta.store'
import type { EnumDict } from '../../../shared/types'

export function useDesignerEnums() {
  const session = useMetaStore()
  const primaryEnums = computed(() => (session.enums || []).filter((e) => !e.aliasOf))

  function cleanEnumName(name: string) {
    return String(name || '').replace(/^(枚举[-：:\s]*)+/, '').trim() || String(name || '')
  }
  function enumDisplayLabel(en: EnumDict) {
    if (!en) return '枚举'
    return `枚举-${cleanEnumName(en.name)}`
  }
  function resolveCanonicalEnumCode(code: string) {
    if (!code) return ''
    const hit = (session.enums || []).find((e) => e.code === code)
    return hit?.aliasOf || code
  }
  function enumDictOf(code: string) {
    if (!code) return null
    const canonical = resolveCanonicalEnumCode(code)
    return (session.enums || []).find((e) => e.code === canonical)
      || (session.enums || []).find((e) => e.code === code)
      || null
  }
  function enumAliasesOf(code: string) {
    return (session.enums || []).filter((e) => e.aliasOf === code).map((e) => e.code)
  }

  return { primaryEnums, cleanEnumName, enumDisplayLabel, resolveCanonicalEnumCode, enumDictOf, enumAliasesOf }
}
