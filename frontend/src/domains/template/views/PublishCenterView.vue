<template>
  <div class="publish-page">
    <!-- 顶部业务说明与快捷状态概览 -->
    <el-alert
      type="info"
      show-icon
      :closable="false"
      class="publish-notice"
      title="模型发布将草稿固定为不可变版本；已有监审任务的绑定不会自动升级，需在「报送数据设置」中执行影响预检并确认换版。"
    />

    <div class="rpt-kpi-strip" role="group" aria-label="发布台账快速统计与筛选">
      <div class="rpt-kpi-item">
        <span class="rpt-kpi-label">待发布草稿</span>
        <span class="rpt-kpi-value" :class="drafts.length ? 'kpi-warning' : 'rpt-muted'">{{ drafts.length }}</span>
      </div>
      <button
        type="button"
        class="rpt-kpi-item"
        :class="{ 'is-active': pubQuickFilter === 'ALL' }"
        :aria-pressed="pubQuickFilter === 'ALL'"
        @click="pubQuickFilter = 'ALL'"
      >
        <span class="rpt-kpi-label">已发布版本总数</span>
        <span class="rpt-kpi-value">{{ published.length }}</span>
      </button>
      <button
        type="button"
        class="rpt-kpi-item"
        :class="{ 'is-active': pubQuickFilter === 'LATEST' }"
        :aria-pressed="pubQuickFilter === 'LATEST'"
        @click="pubQuickFilter = 'LATEST'"
      >
        <span class="rpt-kpi-label">当前最新版本</span>
        <span class="rpt-kpi-value kpi-approved">{{ latestPublishedCount }}</span>
      </button>
      <button
        type="button"
        class="rpt-kpi-item"
        :class="{ 'is-active': pubQuickFilter === 'ADOPTED' }"
        :aria-pressed="pubQuickFilter === 'ADOPTED'"
        @click="pubQuickFilter = 'ADOPTED'"
      >
        <span class="rpt-kpi-label">任务已采用</span>
        <span class="rpt-kpi-value kpi-normal">{{ adoptedPublishedCount }}</span>
      </button>
    </div>

    <!-- 待发布草稿区 -->
    <el-card shadow="never" class="publish-card publish-draft-card">
      <div class="rpt-toolbar">
        <div class="rpt-toolbar-group">
          <span class="rpt-section-title">待发布草稿</span>
          <span class="rpt-badge" :class="drafts.length ? 'rpt-badge--warning' : 'rpt-badge--normal'">
            {{ drafts.length }} 项
          </span>
        </div>
        <div class="rpt-toolbar-group">
          <el-button size="small" :loading="loadingOverview" @click="loadOverview">刷新</el-button>
          <el-button size="small" type="primary" plain @click="router.push('/bindings')">
            前往报送数据设置 →
          </el-button>
        </div>
      </div>

      <el-table
        v-loading="loadingOverview"
        :data="drafts"
        border
        stripe
        size="small"
        class="rpt-table--compact"
        max-height="260"
      >
        <el-table-column prop="tmplCode" label="模板编码" width="185" show-overflow-tooltip>
          <template #default="{ row }"><span class="rpt-code">{{ row.tmplCode }}</span></template>
        </el-table-column>
        <el-table-column prop="tmplName" label="模板名称" min-width="240" show-overflow-tooltip>
          <template #default="{ row }"><span class="tmpl-name-text">{{ row.tmplName }}</span></template>
        </el-table-column>
        <el-table-column label="草稿版本" width="120" align="center">
          <template #default="{ row }">
            <span class="rpt-badge rpt-badge--warning rpt-num-inline">V{{ row.versionNo }} 草稿</span>
          </template>
        </el-table-column>
        <el-table-column label="当前最新发布" width="120" align="center">
          <template #default="{ row }">
            <span v-if="row.latestVersionNo" class="rpt-badge rpt-badge--approved rpt-num-inline">V{{ row.latestVersionNo }}</span>
            <span v-else class="rpt-muted">尚无</span>
          </template>
        </el-table-column>
        <el-table-column label="块 / 字段 / 项目" width="145" align="right">
          <template #default="{ row }">
            <span class="rpt-num">{{ row.blockCount }} / {{ row.fieldCount }} / {{ row.itemCount }}</span>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="215" align="center" fixed="right">
          <template #default="{ row }">
            <el-button
              link
              type="primary"
              size="small"
              @click="router.push({ path: '/templates', query: { openVersionGid: String(row.tmplVersionGid) } })"
            >
              检查设计
            </el-button>
            <el-button
              link
              type="success"
              size="small"
              :loading="publishingId === String(row.tmplVersionGid)"
              @click="confirmPublish(row)"
            >
              发布不可变版本
            </el-button>
          </template>
        </el-table-column>

        <template #empty>
          <div class="rpt-empty publish-empty-compact">
            <p class="rpt-empty-title">当前没有待发布草稿</p>
            <p class="rpt-empty-desc">如需调整报表结构，可在「报表模板库」中新建模板或基于已发布版本创建调整草稿。</p>
            <div class="rpt-empty-actions">
              <el-button size="small" type="primary" plain @click="router.push('/templates')">前往报表模板库</el-button>
            </div>
          </div>
        </template>
      </el-table>
    </el-card>

    <!-- 已发布模型版本台账区（1920 弹性占满剩余视口） -->
    <el-card shadow="never" class="publish-card">
      <div class="rpt-toolbar">
        <div class="rpt-toolbar-group">
          <span class="rpt-section-title">已发布模型版本台账</span>
          <span class="rpt-secondary">
            共 <strong class="rpt-num-inline">{{ filteredPublished.length }}</strong> 条
            <template v-if="filteredPublished.length !== published.length">
              （筛选自 {{ published.length }} 条）
            </template>
          </span>
        </div>

        <div class="rpt-toolbar-group">
          <el-input
            v-model="pubSearch"
            placeholder="按模板名称或编码过滤"
            aria-label="按模板名称或编码过滤已发布版本"
            clearable
            size="small"
            class="pub-search-input"
          />
          <el-checkbox v-model="onlyLatest" size="small">仅看最新版本</el-checkbox>
          <el-button v-if="hasPubFilter" size="small" link type="info" @click="resetPubFilters">
            清空筛选
          </el-button>
        </div>
      </div>

      <el-table
        v-loading="loadingOverview"
        :data="filteredPublished"
        border
        stripe
        size="small"
        class="rpt-table--compact"
        :max-height="publishedTableMaxHeight"
      >
        <el-table-column prop="tmplCode" label="模板编码" width="185" show-overflow-tooltip>
          <template #default="{ row }"><span class="rpt-code">{{ row.tmplCode }}</span></template>
        </el-table-column>
        <el-table-column prop="tmplName" label="模板名称" min-width="260" show-overflow-tooltip>
          <template #default="{ row }"><span class="tmpl-name-text">{{ row.tmplName }}</span></template>
        </el-table-column>
        <el-table-column label="版本号" width="140" align="center">
          <template #default="{ row }">
            <span
              class="rpt-badge rpt-num-inline"
              :class="row.isLatest ? 'rpt-badge--approved' : 'badge-history'"
            >
              V{{ row.versionNo }}<template v-if="row.isLatest"> · 最新</template>
            </span>
          </template>
        </el-table-column>
        <el-table-column label="任务采用情况" width="145" align="center">
          <template #default="{ row }">
            <span v-if="row.boundCount > 0" class="rpt-badge rpt-badge--normal rpt-num-inline">
              已采用 ({{ row.boundCount }})
            </span>
            <span v-else class="rpt-muted">尚未采用</span>
          </template>
        </el-table-column>
        <el-table-column prop="publishedBy" label="发布人" width="120" show-overflow-tooltip />
        <el-table-column prop="publishedAt" label="发布时间" width="190" align="right">
          <template #default="{ row }"><span class="rpt-num">{{ row.publishedAt || '-' }}</span></template>
        </el-table-column>
        <el-table-column label="操作" width="100" align="center" fixed="right">
          <template #default="{ row }">
            <el-button
              link
              type="primary"
              size="small"
              @click="router.push({ path: '/templates', query: { openVersionGid: String(row.tmplVersionGid) } })"
            >
              查看定义
            </el-button>
          </template>
        </el-table-column>

        <template #empty>
          <div class="rpt-empty">
            <template v-if="hasPubFilter">
              <p class="rpt-empty-title">未找到匹配的已发布版本</p>
              <p class="rpt-empty-desc">
                当前筛选条件{{ pubSearch ? `（关键词“${pubSearch}”）` : '' }}下暂无记录，请调整筛选或清空后查看全部版本。
              </p>
              <div class="rpt-empty-actions">
                <el-button size="small" type="primary" plain @click="resetPubFilters">清空筛选</el-button>
              </div>
            </template>
            <template v-else>
              <p class="rpt-empty-title">暂无已发布模型版本</p>
              <p class="rpt-empty-desc">在上方发布草稿或前往「报表模板库」创建模板后，发布记录将展示在此处。</p>
            </template>
          </div>
        </template>
      </el-table>
    </el-card>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { templateApi as api } from '../api'
import type { VersionSummary } from '../types'
import { publishWarnings } from '../composables/draft'
import { confirmAction } from '../../../shared/utils/confirmAction'

const router = useRouter()
const drafts = ref<VersionSummary[]>([])
const published = ref<VersionSummary[]>([])
const loadingOverview = ref(false)
const publishingId = ref('')
const pubSearch = ref('')
const onlyLatest = ref(false)
const pubQuickFilter = ref<'ALL' | 'LATEST' | 'ADOPTED'>('ALL')

const latestPublishedCount = computed(() => published.value.filter((x) => x.isLatest).length)
const adoptedPublishedCount = computed(() => published.value.filter((x) => (x.boundCount || 0) > 0).length)
const hasPubFilter = computed(() => Boolean(pubSearch.value.trim() || onlyLatest.value || pubQuickFilter.value !== 'ALL'))

const filteredPublished = computed(() => {
  let list = published.value
  if (pubQuickFilter.value === 'LATEST' || onlyLatest.value) {
    list = list.filter((x) => x.isLatest)
  } else if (pubQuickFilter.value === 'ADOPTED') {
    list = list.filter((x) => (x.boundCount || 0) > 0)
  }
  const kw = pubSearch.value.trim().toLowerCase()
  if (!kw) return list
  return list.filter(
    (x) => String(x.tmplName || '').toLowerCase().includes(kw) || String(x.tmplCode || '').toLowerCase().includes(kw)
  )
})

const publishedTableMaxHeight = computed(() => {
  // 待发布草稿较少或为空时，将更多 1920 视口高度让渡给已发布版本台账
  const draftRowsHeight = drafts.value.length ? Math.min(drafts.value.length * 36 + 76, 260) : 148
  return `calc(100vh - ${340 + draftRowsHeight}px)`
})

function resetPubFilters() {
  pubSearch.value = ''
  onlyLatest.value = false
  pubQuickFilter.value = 'ALL'
}

async function loadOverview() {
  loadingOverview.value = true
  try {
    const res = await api.overview()
    drafts.value = res.drafts || []
    published.value = res.published || []
  } finally {
    loadingOverview.value = false
  }
}

async function confirmPublish(row: VersionSummary) {
  publishingId.value = String(row.tmplVersionGid)
  try {
    const issues = await api.check(row.tmplVersionGid)
    const blocked = issues.filter(issue => issue.severity === 'BLOCKING')
    if (blocked.length) {
      ElMessage.error(blocked.map(issue => issue.message).join('；'))
      return
    }
    const ok = await confirmAction(
      `${publishWarnings(issues)}确定发布模板「${row.tmplName}」V${row.versionNo} 吗？发布后版本不可变，已有任务绑定不会自动升级。`,
      `发布不可变版本 V${row.versionNo}`,
      { type: 'info', confirmText: `发布 V${row.versionNo}`, cancelText: '取消' }
    )
    if (!ok) return
    await api.publish(row)
    ElMessage.success(`模板「${row.tmplName}」V${row.versionNo} 已发布`)
    await loadOverview()
  } finally {
    publishingId.value = ''
  }
}

onMounted(loadOverview)
</script>

<style scoped>
.publish-page {
  display: flex;
  flex-direction: column;
  gap: var(--rpt-space-3);
}
.publish-notice {
  margin-bottom: 0;
}
.publish-page .rpt-kpi-strip {
  margin-bottom: 0;
}
.kpi-warning {
  color: var(--rpt-status-warning-text);
}
.kpi-approved {
  color: var(--rpt-status-approved-text);
}
.kpi-normal {
  color: var(--rpt-status-normal-text);
}
.publish-card :deep(.el-card__body) {
  padding: var(--rpt-space-4);
}
.pub-search-input {
  width: 240px;
}
.tmpl-name-text {
  font-weight: 500;
  color: var(--rpt-text-primary);
}
.badge-history {
  color: var(--rpt-text-secondary);
  background-color: var(--rpt-bg-subtle);
  border-color: var(--rpt-border-default);
}
.badge-history::before {
  background-color: var(--rpt-text-muted);
}
.publish-empty-compact {
  padding: var(--rpt-space-4);
}
</style>
