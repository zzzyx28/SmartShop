<script setup>
import { computed, onMounted, ref } from 'vue';
import { Refresh } from '@element-plus/icons-vue';
import { get } from '@/utils/request';
import { API_PREFIX } from '@/utils/api-prefix';

const records = ref([]);
const loading = ref(false);
const errorText = ref('');
const statusFilter = ref('');
const statuses = {
  PENDING: ['待发送', 'info'],
  SENDING: ['发送中', 'warning'],
  SENT: ['已发送', 'success'],
  FAILED: ['发送失败', 'danger'],
  UNCERTAIN: ['待核对', 'warning']
};
const availableStatuses = computed(() => [...new Set(records.value.map(item => item.status).filter(Boolean))]);
const filtered = computed(() => statusFilter.value ? records.value.filter(item => item.status === statusFilter.value) : records.value);

async function loadRecords() {
  if (loading.value) return;
  loading.value = true;
  errorText.value = '';
  try {
    const response = await get(`${API_PREFIX}/admin/notifications`);
    records.value = response.data || [];
    if (!availableStatuses.value.includes(statusFilter.value)) statusFilter.value = '';
  } catch (error) {
    errorText.value = error.message || '暂时无法加载通知记录。';
  } finally {
    loading.value = false;
  }
}

function formatUpdated(value) {
  const date = new Date(value);
  return value && Number.isFinite(date.getTime()) ? date.toLocaleString('zh-CN', { hour12: false }) : '—';
}

onMounted(loadRecords);
</script>

<template>
  <section class="notifications" aria-label="通知投递记录">
    <div class="toolbar">
      <p>查看报名、取消和候补递补后产生的异步通知。显示最近 200 条。</p>
      <div class="actions">
        <el-select v-model="statusFilter" clearable placeholder="全部状态" aria-label="按通知状态筛选">
          <el-option v-for="status in availableStatuses" :key="status" :label="statuses[status]?.[0] || status" :value="status" />
        </el-select>
        <el-button :icon="Refresh" :loading="loading" @click="loadRecords">刷新</el-button>
      </div>
    </div>
    <p v-if="errorText" class="load-error" role="alert">{{ errorText }}</p>
    <el-table :data="filtered" row-key="event_id" v-loading="loading" empty-text="暂无通知记录">
      <el-table-column prop="event_id" label="事件编号" min-width="185" show-overflow-tooltip />
      <el-table-column label="投递状态" min-width="100">
        <template #default="{ row }"><el-tag :type="statuses[row.status]?.[1] || 'info'">{{ statuses[row.status]?.[0] || row.status }}</el-tag></template>
      </el-table-column>
      <el-table-column prop="attempts" label="尝试次数" width="95" />
      <el-table-column label="最近更新" min-width="155">
        <template #default="{ row }">{{ formatUpdated(row.updated_at) }}</template>
      </el-table-column>
      <el-table-column prop="trace_id" label="Trace ID" min-width="120" show-overflow-tooltip />
      <el-table-column prop="last_error" label="最近错误" min-width="145" show-overflow-tooltip />
    </el-table>
  </section>
</template>

<style scoped>
.notifications { background: var(--cc-surface); border: 1px solid var(--cc-border); border-radius: 12px; padding: 14px; }
.toolbar { display: flex; align-items: center; justify-content: space-between; flex-wrap: wrap; gap: 9px; margin-bottom: 12px; }
.toolbar p { color: var(--cc-muted); font-size: 13px; }
.actions { display: flex; gap: 8px; }
.actions .el-select { width: 132px; }
.load-error { color: #a12139; margin-bottom: 8px; }
</style>
