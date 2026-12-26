<template>
  <el-dialog
    :model-value="visible"
    :title="`标准 Excel 回导 — ${block?.blockName || ''}`"
    width="580px"
    close-on-press-escape
    @update:model-value="emit('close')"
  >
    <el-alert
      v-if="multiOrgReadOnly"
      type="warning"
      :closable="false"
      class="dialog-alert"
      title="当前为多单位覆盖更新模式（禁止导入新增）：请先导出本块标准Excel（多单位可回导），仅修改需要更新的已有行后上传；未改动行自动跳过，若改动了已提报或已冻结单位的行将被拦截。"
    />
    <el-alert
      v-else-if="excelImportPolicy === 'UPDATE_ONLY'"
      type="warning"
      :closable="false"
      class="dialog-alert"
      title="当前明细块仅允许覆盖更新已有行（禁止导入新增）：请先导出本块标准Excel，仅修改已有行后回导；新增行将被拦截，未出现的已有行保持不变。"
    />
    <el-alert
      v-else
      type="info"
      :closable="false"
      class="dialog-alert"
      title="请先在本数据块点击“导出本块标准Excel”或“下载空白导入模板”，离线编辑后回导至本块（不支持上传整表多块文件或其他块文件）。"
    />

    <el-form label-width="120px" size="small">
      <el-form-item v-if="block?.tableType === 'DETAIL'" label="明细导入模式">
        <el-tag v-if="multiOrgReadOnly || excelImportPolicy === 'UPDATE_ONLY'" type="warning" effect="plain">
          {{
            multiOrgReadOnly
              ? '多单位覆盖更新已有行（按隐藏主键与行指纹匹配，禁止新增）'
              : '仅覆盖更新已有行（按隐藏主键匹配，禁止新增）'
          }}
        </el-tag>
        <el-radio-group v-else v-model="detailImportMode" @change="resetPreview">
          <el-radio value="UPDATE_ONLY">覆盖更新已有行</el-radio>
          <el-radio value="SYNC_KEYS">按主键同步增删改</el-radio>
          <el-radio value="REPLACE_PERIOD">清空当期覆盖</el-radio>
          <el-radio value="APPEND">追加</el-radio>
        </el-radio-group>
      </el-form-item>

      <el-form-item
        v-if="!multiOrgReadOnly && excelImportPolicy === 'FULL' && detailImportMode === 'SYNC_KEYS' && block?.tableType === 'DETAIL'"
        label="业务主键字段"
      >
        <el-select
          v-model="importKeyFields"
          multiple
          clearable
          placeholder="留空按隐藏记录键同步；选择字段按组合业务键精准同步"
          style="width:100%"
          @change="resetPreview"
        >
          <el-option
            v-for="f in block?.fields || []"
            :key="f.fieldCode"
            :label="`${f.fieldName || f.fieldCode} (${f.fieldCode})`"
            :value="f.fieldCode"
          />
        </el-select>
      </el-form-item>

      <el-form-item label="上传标准Excel">
        <label class="file-picker-label">
          <span class="file-picker-btn">选择标准 Excel 文件 (.xlsx)</span>
          <input
            ref="fileInputRef"
            type="file"
            accept=".xlsx"
            aria-label="选择要回导的标准 Excel 文件"
            class="sr-only-input"
            @change="onFileSelect"
          />
        </label>
      </el-form-item>
    </el-form>

    <el-alert v-if="importPreview" type="success" :closable="false" :title="previewSummary" class="dialog-alert" />
    <el-alert
      v-if="importPreview?.clearedFields?.length"
      type="warning"
      :closable="false"
      class="dialog-alert"
      :title="`以下 ${importPreview.clearedFields.length} 列在文件中不存在，本次覆盖将清空其原有值：${clearedFieldNames}`"
    />
    <el-alert
      v-if="importPreview?.ignoredFields?.length"
      type="info"
      :closable="false"
      class="dialog-alert"
      :title="`以下 ${importPreview.ignoredFields.length} 列为只读/公式列，文件中的值将被忽略：${ignoredFieldNames}`"
    />

    <template #footer>
      <el-button @click="emit('close')">关闭</el-button>
      <el-button
        type="primary"
        :loading="committing"
        :disabled="!importPreview"
        @click="onCommit"
      >
        确认回导写入
      </el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { UNSAVED_EXPORT_BLOCK_MESSAGE } from '../../../shared/report-grid/blockDisplayPolicy'
import type { Gid } from '../../../shared/types'
import { confirmAction } from '../../../shared/utils/confirmAction'
import { commitImportExcel, previewImportExcel } from '../api'
import { getErrorMessage } from '../composables/errorMessage'
import type { FillBlockSchema, ImportPreviewResponse } from '../types'

const props = defineProps<{
  visible: boolean
  relUnitGid: Gid
  block: FillBlockSchema | null
  periodKey: string
  multiOrgReadOnly: boolean
  excelImportPolicy: 'FULL' | 'UPDATE_ONLY' | 'DISABLED'
  canImport: boolean
  dirty?: boolean
}>()

const emit = defineEmits<{
  close: []
  committed: []
}>()

const detailImportMode = ref<'UPDATE_ONLY' | 'SYNC_KEYS' | 'REPLACE_PERIOD' | 'APPEND'>(
  props.multiOrgReadOnly || props.excelImportPolicy === 'UPDATE_ONLY' ? 'UPDATE_ONLY' : 'SYNC_KEYS'
)
const importKeyFields = ref<string[]>([])
const fileInputRef = ref<HTMLInputElement | null>(null)
const importPreview = ref<ImportPreviewResponse | null>(null)
const committing = ref(false)

const previewSummary = computed(() => {
  const p = importPreview.value
  if (!p) return ''
  if (p.multiOrgUpdateOnly) {
    return `预检通过：共解析 ${p.totalRows} 行（涉及 ${p.affectedUnitCount ?? 0} 家单位，拟更新 ${p.updateCount ?? 0} 条，未改动跳过 ${p.unchangedCount ?? 0} 条），点击确认写入。`
  }
  return `预检通过：共解析 ${p.totalRows} 行（拟新增 ${p.insertCount ?? 0} 条 / 更新 ${p.updateCount ?? 0} 条 / 删除 ${p.deleteCount ?? 0} 条），点击确认写入。`
})

const clearedFieldNames = computed(() =>
  (importPreview.value?.clearedFields ?? []).map((f) => f.fieldName).filter(Boolean).join('、')
)

const ignoredFieldNames = computed(() =>
  (importPreview.value?.ignoredFields ?? []).map((f) => f.fieldName).filter(Boolean).join('、')
)

function resetPreview(): void {
  importPreview.value = null
  if (fileInputRef.value) fileInputRef.value.value = ''
}

// @feature excel-io @rule AT71 @rule AT72 @rule AT110
async function onFileSelect(ev: Event): Promise<void> {
  const input = ev.target as HTMLInputElement
  const file = input.files?.[0]
  importPreview.value = null
  if (!file || !props.canImport || !props.block) return
  if (props.dirty) {
    ElMessage.warning(UNSAVED_EXPORT_BLOCK_MESSAGE)
    input.value = ''
    return
  }

  const fd = new FormData()
  fd.append('file', file)
  const qs = new URLSearchParams({
    targetBlockKey: props.block.blockKey,
    detailImportMode: detailImportMode.value
  })
  if (props.periodKey) qs.append('periodKey', props.periodKey)
  if (detailImportMode.value === 'SYNC_KEYS' && importKeyFields.value.length) {
    importKeyFields.value.forEach((kf) => qs.append('keyFields', kf))
  }

  try {
    const preview = await previewImportExcel(props.relUnitGid, qs, fd)
    if (props.visible && input === fileInputRef.value && input.files?.[0] === file) {
      importPreview.value = preview
    }
  } catch (err: unknown) {
    ElMessage.error(getErrorMessage(err, 'Excel 预检失败'))
  }
}

async function onCommit(): Promise<void> {
  if (!props.canImport || !importPreview.value) return
  const cleared = importPreview.value.clearedFields ?? []
  if (detailImportMode.value === 'REPLACE_PERIOD' && cleared.length > 0) {
    const confirmed = await confirmAction(
      `本次“清空当期覆盖”将在删除后重建本块数据，以下 ${cleared.length} 列在文件中不存在，原有值将被清空：${clearedFieldNames.value}。确认继续写入？`,
      '确认清空当期覆盖',
      { type: 'warning', confirmText: '确认写入', cancelText: '取消', danger: true }
    )
    if (!confirmed) return
  }

  committing.value = true
  try {
    await commitImportExcel(importPreview.value.execGid)
    ElMessage.success('标准 Excel 回导提交成功')
    resetPreview()
    emit('committed')
  } catch (err: unknown) {
    ElMessage.error(getErrorMessage(err, '标准 Excel 回导提交失败'))
  } finally {
    committing.value = false
  }
}
</script>

<style scoped>
.dialog-alert {
  margin-bottom: var(--rpt-space-3);
}
.file-picker-label {
  position: relative;
  display: inline-flex;
  align-items: center;
  cursor: pointer;
}
.file-picker-btn {
  display: inline-flex;
  align-items: center;
  height: 24px;
  padding: 0 11px;
  font-size: var(--rpt-text-caption);
  color: var(--rpt-text-primary);
  background: var(--rpt-bg-surface);
  border: 1px solid var(--rpt-border-strong);
  border-radius: var(--rpt-radius-sm);
}
.sr-only-input {
  position: absolute;
  width: 1px;
  height: 1px;
  padding: 0;
  margin: -1px;
  overflow: hidden;
  clip: rect(0, 0, 0, 0);
  white-space: nowrap;
  border: 0;
}
</style>
