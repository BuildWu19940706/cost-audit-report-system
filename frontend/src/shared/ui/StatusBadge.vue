<template>
  <el-tag :type="resolvedType" :size="size" :effect="effect" class="rpt-status-badge">
    <slot>{{ resolvedLabel }}</slot>
  </el-tag>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import type { TagTone } from '../types'
import {
  actionTypeLabel,
  actionTypeTagType,
  jobStateLabel,
  jobStateTagType,
  nodeLabel,
  nodeTagType,
  roundStateLabel,
  roundStateTagType,
  severityLabel,
  severityTagType,
  versionStateLabel,
  versionStateTagType
} from '../utils/labels'

export type StatusBadgeKind = 'node' | 'round' | 'action' | 'severity' | 'job' | 'version' | 'custom'

const props = withDefaults(
  defineProps<{
    kind?: StatusBadgeKind
    value?: string | null
    label?: string
    type?: TagTone
    size?: 'large' | 'default' | 'small'
    effect?: 'dark' | 'light' | 'plain'
  }>(),
  {
    kind: 'custom',
    value: '',
    label: undefined,
    type: undefined,
    size: 'small',
    effect: 'light'
  }
)

const resolvedLabel = computed<string>(() => {
  if (props.label !== undefined) return props.label
  switch (props.kind) {
    case 'node':
      return nodeLabel(props.value)
    case 'round':
      return roundStateLabel(props.value)
    case 'action':
      return actionTypeLabel(props.value)
    case 'severity':
      return severityLabel(props.value)
    case 'job':
      return jobStateLabel(props.value)
    case 'version':
      return versionStateLabel(props.value)
    default:
      return props.value || '-'
  }
})

const resolvedType = computed<TagTone>(() => {
  if (props.type !== undefined) return props.type
  switch (props.kind) {
    case 'node':
      return nodeTagType(props.value)
    case 'round':
      return roundStateTagType(props.value)
    case 'action':
      return actionTypeTagType(props.value)
    case 'severity':
      return severityTagType(props.value)
    case 'job':
      return jobStateTagType(props.value)
    case 'version':
      return versionStateTagType(props.value)
    default:
      return 'info'
  }
})
</script>

<style scoped>
.rpt-status-badge {
  font-variant-numeric: tabular-nums;
}
</style>
