<template>
  <el-dialog
    :model-value="visible"
    :title="isNoBusiness ? '取消无相关业务声明' : '声明本期无相关业务'"
    width="480px"
    close-on-press-escape
    @update:model-value="emit('close')"
  >
    <el-alert
      type="warning"
      show-icon
      :closable="false"
      :title="
        isNoBusiness
          ? '确认取消“无相关业务”声明并恢复正常填报状态？'
          : '确认显式声明本期“无相关业务”？声明后可作为受审事实直接提报，且汇总时不会将空金额计为 0。'
      "
    />
    <p class="no-biz-note">
      资料：<strong>{{ materialName }}</strong>（{{ sourceCompName }}）
    </p>
    <template #footer>
      <el-button @click="emit('close')">取消</el-button>
      <el-button
        :type="isNoBusiness ? 'primary' : 'warning'"
        :loading="submitting"
        @click="emit('confirm', isNoBusiness ? 'HAS_DATA' : 'NO_BUSINESS')"
      >
        {{ isNoBusiness ? '确认恢复填报' : '确认声明无业务' }}
      </el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed } from 'vue'

const props = defineProps<{
  visible: boolean
  businessState: string
  materialName: string
  sourceCompName: string
  submitting: boolean
}>()

const emit = defineEmits<{
  close: []
  confirm: [nextState: 'HAS_DATA' | 'NO_BUSINESS']
}>()

const isNoBusiness = computed(() => props.businessState === 'NO_BUSINESS')
</script>

<style scoped>
.no-biz-note {
  margin: var(--rpt-space-3) 0 0;
  font-size: var(--rpt-text-body);
  color: var(--rpt-text-secondary);
}
</style>
