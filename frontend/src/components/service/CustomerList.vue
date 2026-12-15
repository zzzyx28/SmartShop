<script setup>
import { defineProps, defineEmits } from 'vue';

defineProps({
  customers: {
    type: Array,
    default: () => []
  },
  currentCustomerId: {
    type: Number,
    default: null
  }
});

const emit = defineEmits(['select']);

// 选择客户
const selectCustomer = (customer) => {
  emit('select', customer);
};
</script>

<template>
  <div class="customer-list">
    <p v-if="!customers.length" class="empty-customers">暂无分配会话</p>
    <button
      v-for="customer in customers"
      :key="customer.id"
      type="button"
      class="customer-item"
      :aria-pressed="currentCustomerId === customer.id"
      :class="{ active: currentCustomerId === customer.id }"
      @click="selectCustomer(customer)"
    >
      <el-avatar :size="40" icon="User" />
      <div class="customer-info">
        <div class="customer-name">{{ customer.name }}</div>
        <div class="customer-message">{{ customer.lastMessage }}</div>
      </div>
      <div class="customer-meta">
        <div class="customer-time">{{ customer.time }}</div>
        <el-badge v-if="customer.unread > 0" :value="customer.unread" class="unread-badge" />
      </div>
    </button>
  </div>
</template>

<style scoped>
.customer-list {
  height: 100%;
  overflow-y: auto;
}

.customer-item {
  display: flex;
  align-items: center;
  width: 100%;
  text-align: left;
  padding: 9px 10px;
  border: 0;
  background: var(--cc-surface);
  border-bottom: 1px solid var(--sa-border, #e2e8f0);
  cursor: pointer;
  transition: background-color 0.2s ease, border-color 0.2s ease;
  border-left: 3px solid transparent;
}

.customer-item:hover {
  background-color: rgba(37, 99, 235, 0.06);
}

.customer-item.active {
  background: var(--cc-accent-soft);
  border-left-color: var(--cc-accent);
}

.customer-info {
  flex: 1;
  margin-left: 10px;
  overflow: hidden;
}

.customer-name {
  font-weight: 600;
  margin-bottom: 5px;
  color: var(--sa-text, #0f172a);
}

.customer-message {
  color: var(--sa-text-muted, #475569);
  font-size: 13px;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.customer-meta {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
}

.customer-time {
  color: var(--sa-text-muted, #475569);
  font-size: 12px;
  margin-bottom: 5px;
}

.unread-badge {
  margin-top: 2px;
}
.empty-customers { padding: 12px; color: var(--cc-muted); font-size: 13px; }
</style>
