<template>
  <el-dialog v-model="resourceCatalogVisible" title="系统接口与实体目录" width="min(820px, 95vw)" append-to-body>
    <el-table :data="catalogResources" row-key="resourceGid" border size="small" max-height="440">
      <el-table-column type="expand" width="42">
        <template #default="{ row }">
          <div class="resource-contract">
            <template v-if="['ENTITY', 'ENTITY_CATALOG'].includes(row.resourceKind)">
              <strong>物理字段</strong>
              <el-table :data="row.contract?.columns || []" border size="small" empty-text="暂无登记字段">
                <el-table-column prop="code" label="字段编码" min-width="170" />
                <el-table-column prop="name" label="字段名称" />
                <el-table-column prop="type" label="数据类型" width="110" />
              </el-table>
            </template>
            <el-descriptions v-else :column="1" border size="small">
              <el-descriptions-item label="契约参数">{{ row.contract?.params?.join('、') || '无' }}</el-descriptions-item>
              <el-descriptions-item label="返回字段">{{ row.contract?.returnFields?.join('、') || '无' }}</el-descriptions-item>
            </el-descriptions>
          </div>
        </template>
      </el-table-column>
      <el-table-column prop="resourceCode" label="资源编码" min-width="190" />
      <el-table-column prop="resourceName" label="资源名称" min-width="170" />
      <el-table-column label="类型" width="110">
        <template #default="{ row }">{{ resourceKinds[row.resourceKind] }}</template>
      </el-table-column>
    </el-table>
    <template #footer>
      <el-button type="primary" @click="resourceCatalogVisible = false">关闭</el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import { useMetaStore } from '../../../stores/meta.store'
const meta = useMetaStore()
const resourceCatalogVisible = defineModel<boolean>()
const resourceKinds: Record<string, string> = {
  MID_API: '中台接口', QUERY_API: '查询接口', INNER_API: '内部接口', FETCH_API: '取数接口',
  API: '接口', ENTITY: '物理实体', ENTITY_CATALOG: '物理实体'
}
const catalogResources = computed(() => meta.resources.filter(r => r.resourceKind && resourceKinds[r.resourceKind]))
</script>
<style scoped>
.resource-contract {
  display: grid;
  gap: 6px;
  padding: 8px 16px;
}
</style>
