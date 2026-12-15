<script setup>
import { defineProps } from 'vue';

defineProps({
  title: {
    type: String,
    required: true,
  },
  value: {
    type: [Number, String],
    required: true,
  },
  icon: {
    type: String,
    default: '',
  },
  color: {
    type: String,
    default: '#244bd6',
  },
});
</script>

<template>
  <el-card class="stat-card" shadow="never">
    <div class="stat-content">
      <div class="stat-icon" :style="{ color }">
        <el-icon v-if="icon">
          <component :is="icon" />
        </el-icon>
      </div>
      <div class="stat-info">
        <div class="stat-value">{{ value }}</div>
        <div class="stat-title">{{ title }}</div>
      </div>
    </div>
  </el-card>
</template>

<style scoped>
.stat-card :deep(.el-card__body) { padding: clamp(9px, 1.4vw, 17px); }

.stat-content {
  display: flex;
  align-items: center;
  gap: clamp(7px, 1.2vw, 13px);
}

.stat-icon {
  width: 36px;
  height: 36px;
  border-radius: 8px;
  display: flex;
  justify-content: center;
  align-items: center;
  background: color-mix(in srgb, currentColor 11%, white);
  font-size: 17px;
  flex-shrink: 0;
}

.stat-value {
  font-size: 1.65rem;
  font-weight: 700;
  font-family: var(--sa-font-heading);
  color: var(--cc-ink);
  letter-spacing: -0.02em;
  line-height: 1.1;
}

.stat-title {
  font-size: 0.8rem;
  font-weight: 500;
  color: var(--cc-muted);
  margin-top: 0.25rem;
}
</style>
