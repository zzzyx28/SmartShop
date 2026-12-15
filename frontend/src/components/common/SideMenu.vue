<script setup>
import { defineProps, defineEmits } from 'vue';

defineProps({
  menuItems: {
    type: Array,
    required: true,
  },
  activeMenu: {
    type: String,
    default: '',
  },
});

const emit = defineEmits(['select']);

const handleSelect = (index) => {
  emit('select', index);
};
</script>

<template>
  <div class="side-menu">
    <el-menu :default-active="activeMenu" class="menu" @select="handleSelect">
      <el-menu-item v-for="item in menuItems" :key="item.index" :index="item.index">
        <el-icon v-if="item.icon">
          <component :is="item.icon" />
        </el-icon>
        <span>{{ item.title }}</span>
      </el-menu-item>
    </el-menu>
  </div>
</template>

<style scoped>
.side-menu { background: var(--cc-surface); padding: 13px 11px; }
.menu { border: 0; background: transparent; }
:deep(.el-menu-item) { height: 41px; margin-bottom: 3px; border-radius: 7px; color: var(--cc-ink-soft); }
:deep(.el-menu-item.is-active) { color: var(--cc-accent); background: var(--cc-accent-soft); font-weight: 700; }
:deep(.el-menu-item .el-icon) { margin-right: 7px; }
@media (max-width: 740px) {
  .side-menu { padding: 6px 11px; }
  .menu { display: flex; width: max-content; }
  :deep(.el-menu-item) { height: 36px; margin: 0 4px 0 0; padding-inline: 10px; font-size: 13px; }
}
</style>
