<script setup>
import { computed } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { ArrowDown, ArrowRight, User } from '@element-plus/icons-vue';
import { ElMessageBox } from 'element-plus';
import { getCurrentUser, isLoggedIn, logout } from '@/utils/auth';
import BrandMark from './BrandMark.vue';

const route = useRoute();
const router = useRouter();
const currentUser = isLoggedIn() ? getCurrentUser() : null;
const homes = { user: '/user', service: '/service', admin: '/admin' };
const roleLabels = { service: '社团工作台', admin: '运营管理' };
const home = homes[currentUser?.role] || '/login';
const isStudent = computed(() => currentUser?.role === 'user');
const ticketPage = computed(() => route.name === 'profile' && ['registrations', 'waitlist'].includes(route.query.tab));

async function handleCommand(command) {
  if (command === 'profile') return router.push('/profile');
  try {
    await ElMessageBox.confirm('确定退出当前账号？', '退出登录', { confirmButtonText: '退出', cancelButtonText: '返回' });
  } catch {
    return;
  }
  logout();
  await router.push('/login');
}
</script>

<template>
  <header class="site-header">
    <div class="cc-shell bar">
      <RouterLink :to="home" class="home-link" aria-label="CampusClub 首页"><BrandMark /></RouterLink>
      <nav class="navigation" aria-label="主导航">
        <template v-if="isStudent">
          <RouterLink to="/user">活动日历</RouterLink>
          <RouterLink :to="{ name: 'profile', query: { tab: 'registrations' } }" custom v-slot="{ href, navigate }">
            <a :href="href" :aria-current="ticketPage ? 'page' : null" @click="navigate">我的报名</a>
          </RouterLink>
          <RouterLink to="/assistant">校园助手</RouterLink>
        </template>
        <RouterLink v-else-if="currentUser" :to="home">{{ roleLabels[currentUser.role] }}</RouterLink>
        <RouterLink class="guide-link" to="/showcase">项目导览</RouterLink>
      </nav>
      <el-dropdown v-if="currentUser" trigger="click" @command="handleCommand">
        <button class="account" type="button" aria-label="账号菜单">
          <span class="avatar" aria-hidden="true">{{ currentUser.username[0]?.toUpperCase() }}</span>
          <span class="account-name">{{ currentUser.username }}</span>
          <el-icon class="account-arrow"><ArrowDown /></el-icon>
        </button>
        <template #dropdown>
          <el-dropdown-menu>
            <el-dropdown-item command="profile"><el-icon><User /></el-icon>个人中心</el-dropdown-item>
            <el-dropdown-item divided command="logout">退出登录</el-dropdown-item>
          </el-dropdown-menu>
        </template>
      </el-dropdown>
      <RouterLink v-else class="login-link" to="/login">登录 <el-icon><ArrowRight /></el-icon></RouterLink>
    </div>
  </header>
</template>

<style scoped>
.site-header { flex: none; position: relative; z-index: 10; background: var(--cc-surface); border-bottom: 1px solid var(--cc-border); }
.bar { display: grid; grid-template-columns: 1fr auto 1fr; align-items: center; min-height: var(--cc-header-h); gap: 18px; }
.home-link, .login-link { justify-self: start; display: inline-flex; align-items: center; }
.navigation { display: flex; align-items: stretch; align-self: stretch; gap: clamp(16px, 3vw, 38px); }
.navigation a { position: relative; display: flex; align-items: center; color: var(--cc-muted); font-size: 14px; font-weight: 650; white-space: nowrap; }
.navigation a:hover, .navigation [aria-current='page'] { color: var(--cc-accent); }
.navigation [aria-current='page']::after::after { content: ''; position: absolute; height: 2px; background: var(--cc-accent); inset: auto 0 -1px; }
.bar > :last-child { justify-self: end; }
.account { display: flex; align-items: center; gap: 9px; border: 0; background: none; color: var(--cc-ink); cursor: pointer; padding: 3px 0 3px 3px; }
.avatar { display: grid; place-items: center; width: 32px; height: 32px; border-radius: 50%; color: #233566; background: var(--cc-accent-soft); font-size: 13px; font-weight: 750; }
.account-name { max-width: 108px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-size: 13px; font-weight: 650; }
.account-arrow { color: var(--cc-muted); }
.login-link { gap: 5px; font-size: 14px; font-weight: 700; white-space: nowrap; }
@media (max-width: 740px) {
  .bar { grid-template-columns: 1fr auto; gap: 0 12px; padding-block: 11px 0; }
  .navigation { grid-row: 2; grid-column: 1 / -1; min-height: 45px; justify-content: space-between; gap: 12px; }
  .bar > :last-child { grid-row: 1; grid-column: 2; }
  .navigation a { font-size: 13px; }
  .account-name { display: none; }
}
</style>
