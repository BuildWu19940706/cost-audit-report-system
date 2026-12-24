<template>
  <el-dialog
    :model-value="visible"
    title="批量接口取数（按数据块与期间执行）"
    width="760px"
    close-on-press-escape
    @update:model-value="emit('close')"
  >
    <el-alert
      type="warning"
      :closable="false"
      class="dialog-alert"
      title="将按每张资料下各数据块默认规则（绑定取数方案时按方案锁定规则）逐块预检并原子写入，超过 5,000 行自动转后台异步作业，未配置取数规则的块自动跳过。"
    />

    <el-form v-if="hasSplitItems" label-width="135px" size="small" class="dialog-alert">
      <el-form-item label="统一默认取数期间" required>
        <el-select
          v-model="defaultPeriodKey"
          placeholder="请选择按周期分份资料的默认取数期间"
          style="width: 240px"
          @change="applyDefaultPeriodToSplits"
        >
          <el-option
            v-for="p in sharedSplitPeriodOptions"
            :key="p.periodKey"
            :label="p.label"
            :value="p.periodKey"
          />
        </el-select>
        <span class="rpt-secondary period-hint">
          所选资料包含按周期分份（SPLIT）报表，必传取数期间（支持逐项覆盖与请求级兜底）
        </span>
      </el-form-item>
    </el-form>

    <el-table :data="choices" border size="small" max-height="360">
      <el-table-column prop="materialName" label="资料名称" min-width="155" show-overflow-tooltip>
        <template #default="{ row }">
          <span>{{ row.materialName }}</span>
          <el-tag v-if="row.isSplit" size="small" type="warning" effect="plain" class="split-tag">
            分份
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="blockName" label="数据块" width="130" show-overflow-tooltip />
      <el-table-column label="取数期间" width="175">
        <template #default="{ row }">
          <el-select
            v-if="row.isSplit"
            v-model="row.periodKey"
            size="small"
            placeholder="必选期间"
            style="width: 100%"
          >
            <el-option
              v-for="p in row.periodOptions"
              :key="p.periodKey"
              :label="p.label"
              :value="p.periodKey"
            />
          </el-select>
          <span v-else class="rpt-secondary">{{ row.wholePeriodLabel || '整期（末年）' }}</span>
        </template>
      </el-table-column>
      <el-table-column label="执行规则" min-width="180">
        <template #default>
          <span class="rpt-secondary">默认规则（绑定方案时按方案锁定）</span>
        </template>
      </el-table-column>
    </el-table>

    <el-alert
      v-if="missingSplitPeriod"
      type="error"
      :closable="false"
      class="missing-alert"
      title="存在按周期分份资料尚未选择取数期间，请补全后再执行批量取数。"
    />

    <template #footer>
      <el-button @click="emit('close')">取消</el-button>
      <el-button
        type="primary"
        :loading="running"
        :disabled="!choices.length || missingSplitPeriod"
        @click="onConfirm"
      >
        确认执行批量取数
      </el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import type { Gid } from '../../../shared/types'
import {
  isSplitPeriodMaterial,
  type BatchFetchPayload,
  type MaterialListItem,
  type MaterialPeriodOption
} from '../types'

interface BatchFetchChoiceRow {
  relUnitGid: Gid
  materialName: string
  blockKey: string
  blockName: string
  isSplit: boolean
  periodKey: string
  periodOptions: MaterialPeriodOption[]
  wholePeriodLabel: string
}

const props = defineProps<{
  visible: boolean
  selectedRows: readonly MaterialListItem[]
  running: boolean
}>()

const emit = defineEmits<{
  close: []
  confirm: [payload: BatchFetchPayload]
}>()

const choices = ref<BatchFetchChoiceRow[]>([])
const defaultPeriodKey = ref('')

const sharedSplitPeriodOptions = computed<MaterialPeriodOption[]>(() => {
  const seen = new Map<string, MaterialPeriodOption>()
  for (const row of choices.value) {
    if (!row.isSplit) continue
    for (const opt of row.periodOptions) {
      if (!seen.has(opt.periodKey)) {
        seen.set(opt.periodKey, opt)
      }
    }
  }
  return Array.from(seen.values())
})

const hasSplitItems = computed(() => choices.value.some((c) => c.isSplit))
const missingSplitPeriod = computed(() =>
  choices.value.some((c) => c.isSplit && !c.periodKey.trim())
)

function buildChoices(): void {
  const list: BatchFetchChoiceRow[] = []
  let firstSplitDefault = ''

  for (const material of props.selectedRows) {
    const isSplit = isSplitPeriodMaterial(material)
    const periodOptions = material.periods ?? []
    const resolvedDefault =
      material.defaultPeriodKey ||
      periodOptions.find((p) => p.default)?.periodKey ||
      periodOptions[periodOptions.length - 1]?.periodKey ||
      ''
    const wholeLabel =
      periodOptions.find((p) => p.periodKey === resolvedDefault)?.label || resolvedDefault || '整期（末年）'

    if (isSplit && !firstSplitDefault && resolvedDefault) {
      firstSplitDefault = resolvedDefault
    }

    for (const b of material.blocks ?? []) {
      const plans = b.fetchPlans ?? []
      if (!plans.length) continue
      list.push({
        relUnitGid: material.relUnitGid,
        materialName: material.materialName,
        blockKey: b.blockKey,
        blockName: b.blockName,
        isSplit,
        periodKey: resolvedDefault,
        periodOptions,
        wholePeriodLabel: wholeLabel
      })
    }
  }

  choices.value = list
  defaultPeriodKey.value = firstSplitDefault
}

function applyDefaultPeriodToSplits(nextPeriod: string): void {
  for (const row of choices.value) {
    if (!row.isSplit) continue
    if (!row.periodOptions.length || row.periodOptions.some((p) => p.periodKey === nextPeriod)) {
      row.periodKey = nextPeriod
    }
  }
}

function onConfirm(): void {
  if (!choices.value.length || missingSplitPeriod.value) return
  const payload: BatchFetchPayload = {
    periodKey: defaultPeriodKey.value || choices.value[0]?.periodKey || undefined,
    items: choices.value.map((c) => ({
      relUnitGid: c.relUnitGid,
      materialName: c.materialName,
      blockKey: c.blockKey,
      blockName: c.blockName,
      periodKey: c.periodKey || defaultPeriodKey.value || undefined
    }))
  }
  emit('confirm', payload)
}

watch(
  () => [props.visible, props.selectedRows] as const,
  ([visible]) => {
    if (visible) buildChoices()
  },
  { immediate: true }
)
</script>

<style scoped>
.dialog-alert {
  margin-bottom: var(--rpt-space-3);
}
.period-hint {
  margin-left: 10px;
}
.split-tag {
  margin-left: 6px;
}
.missing-alert {
  margin-top: var(--rpt-space-2);
}
</style>
