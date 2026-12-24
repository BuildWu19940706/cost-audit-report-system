<template>
  <el-row :gutter="10">
    <el-col :span="6">
      <el-form-item label="比较关系">
        <el-select :model-value="options.operator" @update:model-value="emit('patch', { operator: $event })" style="width:100%">
          <el-option value="=" label="等于 (=)" />
          <el-option value="!=" label="不等于 (!=)" />
          <el-option value=">" label="大于 (>)" />
          <el-option value=">=" label="大于等于 (>=)" />
          <el-option value="<" label="小于 (<)" />
          <el-option value="<=" label="小于等于 (<=)" />
        </el-select>
      </el-form-item>
    </el-col>
    <el-col :span="6">
      <el-form-item label="允许容差">
        <el-input-number :model-value="options.tolerance" @update:model-value="emit('patch', { tolerance: $event })" :min="0" :step="0.01" :precision="4" style="width:100%" />
      </el-form-item>
    </el-col>
    <el-col :span="6">
      <el-form-item label="校验级别">
        <el-select :model-value="options.severity" @update:model-value="emit('patch', { severity: $event })" style="width:100%">
          <el-option value="ERROR" label="错误 (阻断提报)" />
          <el-option value="WARN" label="警告 (允许提报)" />
        </el-select>
      </el-form-item>
    </el-col>
    <el-col :span="6">
      <el-form-item label="错误提示信息">
        <el-input :model-value="options.message" @update:model-value="emit('patch', { message: $event })" placeholder="例如：资产总计须等于下级明细之和" />
      </el-form-item>
    </el-col>
  </el-row>
</template>

<script setup lang="ts">
import type { ValidationOptions } from '../types'
defineProps<{ options: ValidationOptions }>()
const emit = defineEmits<{ patch: [changes: Partial<ValidationOptions>] }>()
</script>
