<template>
  <el-select
    v-if="policy.dataType === 'BOOLEAN'"
    ref="editorRef"
    :model-value="normalizeBool(modelValue)"
    size="small"
    automatic-dropdown
    clearable
    placeholder="请选择"
    :aria-label="label"
    :aria-invalid="invalid ? 'true' : undefined"
    style="width: 100%"
    @visible-change="onDropdownVisibleChange"
    @update:model-value="onDirectPatch"
  >
    <el-option label="是" value="true" />
    <el-option label="否" value="false" />
  </el-select>

  <el-select
    v-else-if="policy.dataType === 'ENUM' || Boolean(policy.enumCode)"
    ref="editorRef"
    :model-value="toInputString(modelValue)"
    size="small"
    automatic-dropdown
    clearable
    filterable
    placeholder="请选择"
    :aria-label="label"
    :aria-invalid="invalid ? 'true' : undefined"
    style="width: 100%"
    @visible-change="onDropdownVisibleChange"
    @update:model-value="onDirectPatch"
  >
    <el-option
      v-for="opt in enumOptions"
      :key="opt.value"
      :label="opt.label"
      :value="opt.value"
      :disabled="opt.disabled"
    />
  </el-select>

  <el-date-picker
    v-else-if="policy.dataType === 'DATE'"
    ref="editorRef"
    :model-value="toInputString(modelValue)"
    :type="datePickerType(policy.dateFormat)"
    :value-format="dateValueFormat(policy.dateFormat)"
    size="small"
    placeholder="选择日期"
    :aria-label="label"
    :aria-invalid="invalid ? 'true' : undefined"
    style="width: 100%"
    @visible-change="onDropdownVisibleChange"
    @update:model-value="(val: string | null | undefined) => onDirectPatch(val ?? '')"
  />

  <el-input
    v-else
    ref="editorRef"
    :model-value="draftText"
    size="small"
    :maxlength="policy.maxLength"
    :inputmode="policy.dataType === 'NUMBER' ? 'decimal' : undefined"
    :input-style="numberInputStyle"
    :placeholder="inputPlaceholder(policy)"
    :aria-label="label"
    :aria-invalid="invalid ? 'true' : undefined"
    @update:model-value="onTextInput"
    @compositionstart="onCompositionStart"
    @compositionend="onCompositionEnd"
    @keydown="onInputKeydown"
    @paste="onPaste"
    @blur="emit('finish')"
  >
    <template v-if="policy.displayFormat === 'PERCENT'" #suffix>
      <span class="percent-suffix">小数</span>
    </template>
  </el-input>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import type { EnumOption } from '../types/index.ts'
import type { CellPolicy, GridCellDirection, GridCellValue } from './types.ts'

defineOptions({ name: 'ReportGridCellEditor' })

const props = withDefaults(
  defineProps<{
    modelValue: GridCellValue
    policy: CellPolicy
    enumOptions?: readonly EnumOption[]
    label: string
    invalid?: boolean
  }>(),
  {
    enumOptions: () => [],
    invalid: false
  }
)

const emit = defineEmits<{
  patch: [value: GridCellValue]
  navigate: [direction: GridCellDirection]
  cancel: []
  finish: []
  'paste-text': [text: string, event: ClipboardEvent]
}>()

interface FocusableControl {
  focus?: () => void
}

const editorRef = ref<FocusableControl | null>(null)
const isComposing = ref(false)
const draftText = ref(toInputString(props.modelValue))

watch(
  () => props.modelValue,
  (next) => {
    if (!isComposing.value) {
      draftText.value = toInputString(next)
    }
  }
)

const numberInputStyle = computed(() =>
  props.policy.dataType === 'NUMBER'
    ? { textAlign: 'right' as const, fontVariantNumeric: 'tabular-nums' }
    : {}
)

function toInputString(val: GridCellValue): string {
  if (val === null || val === undefined) return ''
  return String(val)
}

function normalizeBool(val: GridCellValue): string {
  if (val === true || val === 'true' || val === 1 || val === '1' || val === '是') return 'true'
  if (val === false || val === 'false' || val === 0 || val === '0' || val === '否') return 'false'
  return ''
}

function datePickerType(fmt: string): 'year' | 'month' | 'date' {
  if (fmt === 'yyyy') return 'year'
  if (fmt === 'yyyy-MM') return 'month'
  return 'date'
}

function dateValueFormat(fmt: string): string {
  if (fmt === 'yyyy') return 'YYYY'
  if (fmt === 'yyyy-MM') return 'YYYY-MM'
  return 'YYYY-MM-DD'
}

function inputPlaceholder(policy: CellPolicy): string {
  if (policy.displayFormat === 'PERCENT') return '如 0.125'
  if (policy.dataType === 'NUMBER') return '请输入数值'
  return ''
}

function onDropdownVisibleChange(visible: boolean) {
  if (!visible) {
    emit('finish')
  }
}

function onDirectPatch(nextValue: GridCellValue) {
  emit('patch', nextValue)
}

function onCompositionStart() {
  isComposing.value = true
}

function onCompositionEnd(event: CompositionEvent) {
  isComposing.value = false
  const target = event.target as HTMLInputElement | null
  const finalValue = target ? target.value : draftText.value
  draftText.value = finalValue
  emit('patch', finalValue)
}

function onTextInput(nextValue: string) {
  draftText.value = nextValue
  if (!isComposing.value) {
    emit('patch', nextValue)
  }
}

function isImeActive(event: KeyboardEvent): boolean {
  return isComposing.value || event.isComposing || event.keyCode === 229
}

function onInputKeydown(rawEvent: Event) {
  const event = rawEvent as KeyboardEvent
  if (isImeActive(event)) return

  if (event.key === 'Tab') {
    event.preventDefault()
    emit('navigate', event.shiftKey ? 'prev' : 'next')
    return
  }

  if (event.key === 'Enter') {
    event.preventDefault()
    emit('navigate', event.shiftKey ? 'up' : 'down')
    return
  }

  if (event.key === 'Escape') {
    event.preventDefault()
    emit('cancel')
    return
  }

  if (event.key === 'ArrowUp') {
    event.preventDefault()
    emit('navigate', 'up')
    return
  }

  if (event.key === 'ArrowDown') {
    event.preventDefault()
    emit('navigate', 'down')
    return
  }

  if (event.key === 'ArrowLeft' || event.key === 'ArrowRight') {
    const inputEl = event.target as HTMLInputElement | null
    if (!inputEl || typeof inputEl.selectionStart !== 'number' || typeof inputEl.selectionEnd !== 'number') {
      return
    }
    if (event.key === 'ArrowLeft' && inputEl.selectionStart === 0 && inputEl.selectionEnd === 0) {
      event.preventDefault()
      emit('navigate', 'prev')
    } else if (
      event.key === 'ArrowRight' &&
      inputEl.selectionStart === inputEl.value.length &&
      inputEl.selectionEnd === inputEl.value.length
    ) {
      event.preventDefault()
      emit('navigate', 'next')
    }
  }
}

function onPaste(event: ClipboardEvent) {
  const text = event.clipboardData?.getData('text/plain')
  if (text) {
    emit('paste-text', text, event)
  }
}

function focus() {
  editorRef.value?.focus?.()
}

defineExpose({ focus })
</script>

<style scoped>
.percent-suffix {
  font-size: var(--rpt-text-caption);
  color: var(--rpt-text-muted);
}
</style>
