<template>
  <div class="version-page">
    <el-alert
      type="info"
      show-icon
      :closable="false"
      class="version-notice"
      title="报表模板由监审任务统一绑定；复制版本完整拷贝当前保存值（含汇总与人工调整），新版本从草稿开始独立审批与获取取数资格。"
    />

    <!-- 紧凑状态概览条（兼作一键筛选） -->
    <div class="rpt-kpi-strip version-kpi-strip" role="group" aria-label="数据版本状态快速筛选">
      <button
        type="button"
        class="rpt-kpi-item"
        :class="{ 'is-active': freezeFilter === 'ALL' }"
        :aria-pressed="freezeFilter === 'ALL'"
        @click="freezeFilter = 'ALL'"
      >
        <span class="rpt-kpi-label">数据版本总数</span>
        <span class="rpt-kpi-value">{{ context.dataVersions.length }}</span>
      </button>
      <button
        type="button"
        class="rpt-kpi-item"
        :class="{ 'is-active': freezeFilter === 'ACTIVE' }"
        :aria-pressed="freezeFilter === 'ACTIVE'"
        @click="freezeFilter = 'ACTIVE'"
      >
        <span class="rpt-kpi-label">活跃未冻结</span>
        <span class="rpt-kpi-value kpi-normal">{{ activeVersionCount }}</span>
      </button>
      <button
        type="button"
        class="rpt-kpi-item"
        :class="{ 'is-active': freezeFilter === 'FROZEN' }"
        :aria-pressed="freezeFilter === 'FROZEN'"
        @click="freezeFilter = 'FROZEN'"
      >
        <span class="rpt-kpi-label">已整版冻结</span>
        <span class="rpt-kpi-value kpi-exceed">{{ frozenVersionCount }}</span>
      </button>
      <div class="rpt-kpi-item">
        <span class="rpt-kpi-label">累计资料实例</span>
        <span class="rpt-kpi-value">{{ totalInstanceCount }}</span>
      </div>
    </div>

    <el-card shadow="never" class="version-card">
      <div class="rpt-toolbar">
        <div class="rpt-toolbar-group">
          <span class="rpt-section-title">监审数据版本台账</span>
          <el-input
            v-model="keyword"
            placeholder="搜索版本编码/名称/说明"
            aria-label="搜索版本编码、名称或说明"
            clearable
            size="small"
            class="version-search-input"
          />
          <el-button v-if="hasFilter" size="small" link type="info" @click="resetFilters">清空筛选</el-button>
        </div>
        <div class="rpt-toolbar-group">
          <el-button size="small" :loading="loadingList" @click="loadList">刷新</el-button>
          <el-button type="primary" size="small" @click="openCopy">+ 复制新增数据版本</el-button>
        </div>
      </div>

      <el-table
        v-loading="loadingList"
        :data="filteredVersions"
        border
        stripe
        size="small"
        class="rpt-table--compact"
        max-height="calc(100vh - 305px)"
      >
        <el-table-column prop="calVersion" label="版本编码" width="110">
          <template #default="{ row }"><span class="rpt-code">{{ row.calVersion }}</span></template>
        </el-table-column>
        <el-table-column prop="versionName" label="数据版本名称" min-width="220" show-overflow-tooltip>
          <template #default="{ row }">
            <span class="version-name-text">{{ row.versionName }}</span>
            <el-tag
              v-if="String(row.dataVersionGid) === context.activeDataVersionGid"
              size="small"
              type="primary"
              effect="plain"
              class="current-ver-tag"
            >
              当前工作版本
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="复制来源" width="180" show-overflow-tooltip>
          <template #default="{ row }">
            <span :class="{ 'rpt-muted': !row.copiedFromVersionName && !row.copiedFromVersionGid }">
              {{ row.copiedFromVersionName || (row.copiedFromVersionGid ? `版本#${row.copiedFromVersionGid}` : '任务基础版本') }}
            </span>
          </template>
        </el-table-column>
        <el-table-column prop="instanceCount" label="实例数量" width="105" align="right">
          <template #default="{ row }"><span class="rpt-num">{{ row.instanceCount ?? 0 }}</span></template>
        </el-table-column>
        <el-table-column label="初始化状态" width="115" align="center">
          <template #default="{ row }">
            <span class="rpt-badge" :class="row.copyState === 'READY' ? 'rpt-badge--normal' : 'rpt-badge--warning'">
              {{ row.copyState === 'READY' ? '可用' : row.copyState }}
            </span>
          </template>
        </el-table-column>
        <el-table-column label="绑定取数方案（强制锁定）" min-width="205">
          <template #default="{ row }">
            <el-select
              :model-value="row.fetchProfileGid ? String(row.fetchProfileGid) : ''"
              size="small"
              clearable
              placeholder="沿用模板默认接口"
              style="width: 100%"
              :loading="bindingProfileId === String(row.dataVersionGid)"
              @change="(val: string) => bindFetchProfile(row, val)"
            >
              <el-option
                v-for="fp in fetchProfiles"
                :key="fp.profileGid"
                :label="`${fp.profileName} (${fp.profileCode})`"
                :value="String(fp.profileGid)"
                :disabled="!fp.enabled"
              />
            </el-select>
          </template>
        </el-table-column>
        <el-table-column label="冻结状态" width="115" align="center">
          <template #default="{ row }">
            <span class="rpt-badge" :class="row.frozen ? 'rpt-badge--exceed' : 'rpt-badge--normal'">
              {{ row.frozen ? '已冻结' : '未冻结' }}
            </span>
          </template>
        </el-table-column>
        <el-table-column prop="detailDesc" label="说明" min-width="200" show-overflow-tooltip>
          <template #default="{ row }">
            <span v-if="row.detailDesc">{{ row.detailDesc }}</span>
            <span v-else class="rpt-muted">-</span>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="150" align="center" fixed="right">
          <template #default="{ row }">
            <el-button
              v-if="!row.frozen"
              link
              type="danger"
              size="small"
              :loading="togglingId === String(row.dataVersionGid)"
              @click="setFreeze(row, true)"
            >
              整版本冻结
            </el-button>
            <el-button
              v-else
              link
              type="success"
              size="small"
              :loading="togglingId === String(row.dataVersionGid)"
              @click="setFreeze(row, false)"
            >
              解除冻结
            </el-button>
          </template>
        </el-table-column>

        <template #empty>
          <div class="rpt-empty">
            <template v-if="hasFilter">
              <p class="rpt-empty-title">未找到匹配的数据版本</p>
              <p class="rpt-empty-desc">当前筛选条件下暂无版本记录，可清空筛选查看全部数据版本。</p>
              <div class="rpt-empty-actions">
                <el-button size="small" type="primary" plain @click="resetFilters">清空筛选</el-button>
              </div>
            </template>
            <template v-else>
              <p class="rpt-empty-title">暂无监审数据版本</p>
              <p class="rpt-empty-desc">可点击右上角「+ 复制新增数据版本」创建新的调整或上报版本。</p>
            </template>
          </div>
        </template>
      </el-table>
    </el-card>

    <el-dialog
      v-model="copyVisible"
      title="复制新增监审数据版本"
      width="500px"
      close-on-press-escape
      @opened="focusCalVersionInput"
      @closed="resetCopyValidation"
    >
      <el-alert
        type="info"
        :closable="false"
        class="dialog-alert"
        title="复制来源版本当前保存值（含已汇总金额及人工调整，新版本填报页支持复核沿用）；新实例从草稿开始，独立审批与获取取数资格。"
      />
      <el-form
        ref="copyFormRef"
        :model="copyForm"
        :rules="copyRules"
        label-width="108px"
        size="small"
        @submit.prevent="doCopy"
      >
        <el-form-item label="复制来源版本" prop="fromVersionGid">
          <el-select v-model="copyForm.fromVersionGid" style="width:100%" placeholder="选择复制来源版本">
            <el-option
              v-for="v in context.dataVersions"
              :key="v.dataVersionGid"
              :label="`${v.calVersion} · ${v.versionName}`"
              :value="String(v.dataVersionGid)"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="新版本编码" prop="calVersion">
          <el-input ref="calVersionInputRef" v-model="copyForm.calVersion" placeholder="例如 D2" />
        </el-form-item>
        <el-form-item label="新版本名称" prop="versionName">
          <el-input v-model="copyForm.versionName" placeholder="例如 D2-正式上报版" />
        </el-form-item>
        <el-form-item label="绑定取数方案">
          <el-select v-model="copyForm.fetchProfileGid" clearable style="width:100%" placeholder="可选：留空沿用模板默认取数接口">
            <el-option
              v-for="fp in fetchProfiles"
              :key="fp.profileGid"
              :label="`${fp.profileName} (${fp.profileCode})`"
              :value="String(fp.profileGid)"
              :disabled="!fp.enabled"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="版本说明">
          <el-input v-model="copyForm.detailDesc" placeholder="可选：记录本次复制背景或调整口径" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="copyVisible = false">取消</el-button>
        <el-button type="primary" :loading="copying" @click="doCopy">确认复制创建</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import type { DataVersionSummary } from '../../../shared/types'
import { fetchApi, type FetchProfile } from '../../fetch'
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, type FormInstance, type FormRules } from 'element-plus'
import { taskApi } from '../api'
import { confirmAction } from '../../../shared/utils/confirmAction'
import { useContextStore } from '../../../stores/context.store'

const context = useContextStore()
const keyword = ref('')
const freezeFilter = ref<'ALL' | 'ACTIVE' | 'FROZEN'>('ALL')
const copyVisible = ref(false)
const copying = ref(false)
const togglingId = ref('')
const copyFormRef = ref<FormInstance>()
const calVersionInputRef = ref<{ focus: () => void } | null>(null)
const fetchProfiles = ref<FetchProfile[]>([])
const bindingProfileId = ref('')
const copyForm = reactive({ fromVersionGid: '', calVersion: '', versionName: '', detailDesc: '', fetchProfileGid: '' })

const copyRules: FormRules = {
  fromVersionGid: [{ required: true, message: '请选择复制来源版本', trigger: 'change' }],
  calVersion: [{ required: true, message: '请输入新版本编码，例如 D2', trigger: 'blur' }],
  versionName: [{ required: true, message: '请输入新版本名称，例如 D2-正式上报版', trigger: 'blur' }]
}

const activeVersionCount = computed(() => context.dataVersions.filter((v) => !v.frozen).length)
const frozenVersionCount = computed(() => context.dataVersions.filter((v) => v.frozen).length)
const totalInstanceCount = computed(() =>
  context.dataVersions.reduce((acc: number, v) => acc + Number(v.instanceCount || 0), 0)
)
const hasFilter = computed(() => Boolean(keyword.value.trim() || freezeFilter.value !== 'ALL'))

const filteredVersions = computed(() => {
  let list = context.dataVersions || []
  if (freezeFilter.value === 'ACTIVE') list = list.filter((v) => !v.frozen)
  else if (freezeFilter.value === 'FROZEN') list = list.filter((v) => v.frozen)
  const kw = keyword.value.trim().toLowerCase()
  if (!kw) return list
  return list.filter(
    (v) =>
      String(v.calVersion || '').toLowerCase().includes(kw) ||
      String(v.versionName || '').toLowerCase().includes(kw) ||
      String(v.detailDesc || '').toLowerCase().includes(kw)
  )
})

function resetFilters() {
  keyword.value = ''
  freezeFilter.value = 'ALL'
}

function focusCalVersionInput() {
  calVersionInputRef.value?.focus()
}
function resetCopyValidation() {
  copyFormRef.value?.clearValidate()
}

function openCopy() {
  const n = context.dataVersions.length + 1
  copyForm.fromVersionGid = context.activeDataVersionGid || String(context.dataVersions[0]?.dataVersionGid || '')
  copyForm.calVersion = `D${n}`
  copyForm.versionName = `D${n}-调整版本`
  copyForm.detailDesc = ''
  copyForm.fetchProfileGid = ''
  copyVisible.value = true
}

const loadingList = ref(false)
async function loadList() {
  loadingList.value = true
  try {
    const [, fpList] = await Promise.all([
      context.loadDataVersions(),
      fetchApi.list().catch((error: unknown) => {
        ElMessage.error(error instanceof Error ? error.message : '取数方案加载失败')
        return []
      })
    ])
    fetchProfiles.value = fpList || []
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '操作失败')
  } finally {
    loadingList.value = false
  }
}

async function bindFetchProfile(row: DataVersionSummary, profileGidStr: string) {
  bindingProfileId.value = String(row.dataVersionGid)
  try {
    await taskApi.setProfile(row.dataVersionGid, {
      fetchProfileGid: profileGidStr || null
    })
    ElMessage.success(profileGidStr ? '已绑定取数方案并生效接口强制锁定' : '已解除取数方案绑定（恢复模板默认）')
    await loadList()
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '更新失败')
    // 失败时刷新列表还原下拉框状态
    await loadList()
  } finally {
    bindingProfileId.value = ''
  }
}

async function setFreeze(row: DataVersionSummary, freeze: boolean) {
  const action = freeze ? '冻结' : '解冻'
  const ok = await confirmAction(
    freeze
      ? `冻结「${row.versionName}」后，该版本下全部编报单位与资料将转为只读，不可编辑或提报（如需编辑单张报表可前往数据编制单独重开）。是否继续？`
      : `解除冻结「${row.versionName}」后，该版本下未单表冻结的资料将恢复物理可操作状态。是否继续？`,
    `整版本${action}「${row.versionName}」`,
    {
      type: 'warning',
      confirmText: freeze ? '整版本冻结' : '解除冻结',
      cancelText: '取消',
      danger: freeze
    }
  )
  if (!ok) return
  togglingId.value = String(row.dataVersionGid)
  try {
    await taskApi.freeze(row.dataVersionGid, freeze)
    ElMessage.success(freeze ? '整套数据版本已冻结（如需编辑单张报表可前往数据编制单独重开）' : '已解除数据版本冻结')
    await loadList()
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '操作失败')
  } finally {
    togglingId.value = ''
  }
}

async function doCopy() {
  if (copyFormRef.value) {
    const valid = await copyFormRef.value.validate().catch(() => false)
    if (!valid) return
  }
  copying.value = true
  try {
    const res = await taskApi.copy(context.activeTaskGid, copyForm)
    ElMessage.success(`复制完成：共复制 ${res.copiedInstances} 份实例、${res.copiedRows} 行数据`)
    copyVisible.value = false
    await loadList()
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '操作失败')
  } finally {
    copying.value = false
  }
}

onMounted(loadList)
</script>

<style scoped>
.version-page {
  display: flex;
  flex-direction: column;
  gap: var(--rpt-space-3);
}
.version-notice {
  margin-bottom: 0;
}
.version-kpi-strip {
  margin-bottom: 0;
}
.kpi-normal {
  color: var(--rpt-status-normal-text);
}
.kpi-exceed {
  color: var(--rpt-status-exceed-text);
}
.version-card :deep(.el-card__body) {
  padding: var(--rpt-space-4);
}
.version-search-input {
  width: 220px;
}
.version-name-text {
  font-weight: 500;
  color: var(--rpt-text-primary);
}
.current-ver-tag {
  margin-left: var(--rpt-space-2);
}
.dialog-alert {
  margin-bottom: var(--rpt-space-3);
}
</style>
