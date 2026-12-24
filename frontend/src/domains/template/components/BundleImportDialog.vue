<template>
  <el-dialog
    v-model="bundleImportVisible"
    title="导入模板配置包（应用至草稿 · 无变动自动跳过）"
    width="780px"
    close-on-press-escape
    @closed="resetBundleImport"
  >
    <el-alert
      type="info"
      :closable="false"
      class="dialog-alert"
      title="上传其他环境导出的模板配置 JSON，系统将自动比对规范指纹：无变动直接跳过；有变动则生成或更新草稿（不自动发布），核验后在发布中心发布即可生效。"
    />
    <div class="upload-bar">
      <el-button type="primary" plain size="small" @click="downloadSampleBundle">1. 下载标准配置样例 JSON</el-button>
      <label class="file-picker-label">
        <span class="file-picker-btn">2. 选择配置包文件 (.json)</span>
        <input
          ref="bundleFileInputRef"
          type="file"
          accept=".json"
          aria-label="选择模板配置包 JSON 文件"
          class="sr-only-input"
          @change="onBundleFileSelect"
        />
      </label>
      <span v-if="bundleFileName" class="rpt-secondary">已选文件：{{ bundleFileName }}</span>
    </div>

    <div v-if="bundlePreview">
      <el-descriptions :column="5" border size="small" class="dialog-alert-sm">
        <el-descriptions-item label="配置包总数"><span class="rpt-num-inline">{{ bundlePreview.total }}</span></el-descriptions-item>
        <el-descriptions-item label="新建模板草稿"><span class="rpt-num-inline">{{ bundlePreview.createdTemplateCount }}</span></el-descriptions-item>
        <el-descriptions-item label="派生新草稿"><span class="rpt-num-inline">{{ bundlePreview.createdDraftCount }}</span></el-descriptions-item>
        <el-descriptions-item label="更新现有草稿"><span class="rpt-num-inline">{{ bundlePreview.updatedDraftCount }}</span></el-descriptions-item>
        <el-descriptions-item label="无变动跳过"><span class="rpt-num-inline">{{ bundlePreview.skippedNoChangeCount }}</span></el-descriptions-item>
      </el-descriptions>
      <el-table :data="bundlePreview.items || []" border size="small" max-height="300">
        <el-table-column prop="tmplCode" label="模板编码" width="165">
          <template #default="{ row }"><span class="rpt-code">{{ row.tmplCode }}</span></template>
        </el-table-column>
        <el-table-column prop="tmplName" label="模板名称" min-width="175" show-overflow-tooltip />
        <el-table-column label="处理动作" width="130" align="center">
          <template #default="{ row }">
            <el-tag size="small" :type="bundleActionTag(row.action)">{{ bundleActionLabel(row.action) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="summary" label="预检说明" min-width="230" show-overflow-tooltip />
      </el-table>
    </div>

    <template #footer>
      <el-button @click="bundleImportVisible = false">关闭</el-button>
      <el-button
        type="primary"
        :loading="applyingBundle"
        :disabled="!bundlePreview || !bundlePreview.canImport"
        @click="confirmImportBundle"
      >
        确认应用至草稿
      </el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { templateApi as api } from '../api'
import { ElMessage } from 'element-plus'
import { useContextStore } from '../../../stores/context.store'
import { ref } from 'vue'
import type { BundlePreview, ConfigBundle } from '../types'

const context = useContextStore()
const bundleImportVisible = defineModel<boolean>()
const emit = defineEmits<{ imported: [] }>()
async function downloadSampleBundle() {
  const sample = await api.sample()
  api.downloadJson('标准模板配置包示例.json', sample)
  ElMessage.success('已下载标准模板配置规范样例 JSON')
}

const bundleFileInputRef = ref<HTMLInputElement | null>(null)
const bundleFileName = ref('')
const parsedBundlePayload = ref<ConfigBundle | null>(null)
const bundlePreview = ref<BundlePreview | null>(null)
const applyingBundle = ref(false)

function resetBundleImport() {
  bundleFileName.value = ''
  parsedBundlePayload.value = null
  bundlePreview.value = null
  if (bundleFileInputRef.value) bundleFileInputRef.value.value = ''
}
async function onBundleFileSelect(ev: Event) {
  const input = ev.target as HTMLInputElement
  const file = input.files?.[0]
  bundlePreview.value = null
  parsedBundlePayload.value = null
  if (!file) return
  bundleFileName.value = file.name
  try {
    const text = await file.text()
    const parsed = JSON.parse(text)
    parsedBundlePayload.value = parsed
    bundlePreview.value = await api.bundle('preview', parsed, context.activeTaskGid)
  } catch (error) {
    if (error instanceof SyntaxError) ElMessage.error('JSON 文件格式无效，请检查文件内容后重新上传')
    else if (error instanceof DOMException) ElMessage.error('配置包读取失败，请重新选择文件')
  } finally {
    input.value = ''
  }
}
async function confirmImportBundle() {
  if (!parsedBundlePayload.value) return
  applyingBundle.value = true
  try {
    const res = await api.bundle('import', parsedBundlePayload.value, context.activeTaskGid)
    ElMessage.success(
      `导入完成：新建 ${res.createdTemplateCount}、派生草稿 ${res.createdDraftCount}、更新草稿 ${res.updatedDraftCount}、无变动跳过 ${res.skippedNoChangeCount}（均未自动发布，请核验后发布）`
    )
    bundleImportVisible.value = false
    emit('imported')
  } finally {
    applyingBundle.value = false
  }
}
function bundleActionLabel(action: string) {
  return ({
    CREATED_TEMPLATE: '新建模板草稿',
    CREATED_DRAFT: '派生新草稿',
    UPDATED_DRAFT: '更新现有草稿',
    SKIPPED_NO_CHANGE: '无变动跳过',
    BLOCKED_MISSING_DEPENDENCY: '依赖缺失已阻塞',
    ERROR: '校验失败'
  })[action] || action
}
function bundleActionTag(action: string) {
  return ({
    CREATED_TEMPLATE: 'success',
    CREATED_DRAFT: 'primary',
    UPDATED_DRAFT: 'warning',
    SKIPPED_NO_CHANGE: 'info',
    BLOCKED_MISSING_DEPENDENCY: 'warning',
    ERROR: 'danger'
  })[action] || 'info'
}
</script>
<style scoped src="./import.css"></style>
