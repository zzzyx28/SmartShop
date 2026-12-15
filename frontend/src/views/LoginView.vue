<script setup>
import { ref, reactive } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { ArrowRight } from '@element-plus/icons-vue';
import { ElMessage } from 'element-plus';
import { authApi } from '@/api';
import { getCurrentUser, setToken } from '@/utils/auth';
import BrandMark from '@/components/common/BrandMark.vue';
import campusCover from '@/assets/campus-fair.webp';

const route = useRoute();
const router = useRouter();
const loading = ref(false);
const errorText = ref('');
const roles = [
  { label: '学生', value: 'user', home: '/user' },
  { label: '社团助手', value: 'service', home: '/service' },
  { label: '管理员', value: 'admin', home: '/admin' }
];
const showDemoAccounts = import.meta.env.VITE_ENABLE_DEMO_LOGIN === 'true';
const demoAccounts = [
  { label: '小明 · 报名', username: 'demo_student', role: 'user' },
  { label: '小林 · 候补', username: 'demo_student2', role: 'user' },
  { label: '小周 · 社团助手', username: 'demo_helper', role: 'service' },
  { label: '小陈 · 管理员', username: 'demo_admin', role: 'admin' }
];
const redirectPath = typeof route.query.redirect === 'string' && /^\/(?!\/)/.test(route.query.redirect)
  ? router.resolve(route.query.redirect)
  : null;
const loginForm = reactive({ username: '', password: '', role: redirectPath?.meta.role || 'user' });

function fillDemoAccount({ username, role }) {
  Object.assign(loginForm, { username, role, password: 'Campus123' });
  errorText.value = '';
}

async function handleLogin() {
  if (loading.value) return;
  errorText.value = '';
  if (!loginForm.username.trim() || !loginForm.password) {
    errorText.value = '请输入用户名和密码。';
    return;
  }
  try {
    loading.value = true;
    const response = await authApi.login({ ...loginForm, username: loginForm.username.trim() });
    if (!response.data) throw new Error('登录失败，请重试。');
    setToken(response.data);
    const role = getCurrentUser()?.role;
    const home = roles.find(item => item.value === role)?.home;
    if (!home) throw new Error('无法识别当前账号的角色。');
    ElMessage.success('登录成功');
    const canRedirect = redirectPath?.meta.requiresAuth && (!redirectPath.meta.role || redirectPath.meta.role === role);
    await router.push(canRedirect ? redirectPath.fullPath : home);
  } catch (error) {
    errorText.value = error.message || '登录失败，请检查账号信息。';
  } finally {
    loading.value = false;
  }
}
</script>

<template>
  <main class="entry">
    <div class="cc-shell entry-shell">
      <header class="entry-header">
        <RouterLink to="/" aria-label="CampusClub 首页"><BrandMark /></RouterLink>
        <RouterLink class="guide" to="/showcase">项目导览 <el-icon><ArrowRight /></el-icon></RouterLink>
      </header>

      <div class="entry-layout">
        <section class="entry-feature" aria-labelledby="feature-title">
          <img :src="campusCover" alt="树荫下的校园社团集市" fetchpriority="high" />
          <div class="feature-copy">
            <h1 id="feature-title">校园活动，<br />从这里开始。</h1>
            <p>发现社团活动，报名或候补，把感兴趣的场次排进日程。</p>
          </div>
        </section>

        <section class="entry-form" aria-labelledby="login-title">
          <h2 id="login-title">登录 CampusClub</h2>
          <p class="form-note">选择身份，进入对应的工作台。</p>
          <form @submit.prevent="handleLogin">
            <fieldset class="roles">
              <legend class="sr-only">登录身份</legend>
              <label v-for="role in roles" :key="role.value">
                <input v-model="loginForm.role" type="radio" name="role" :value="role.value" :disabled="loading" />
                <span>{{ role.label }}</span>
              </label>
            </fieldset>
            <label class="field" for="login-username">用户名</label>
            <el-input id="login-username" v-model="loginForm.username" autocomplete="username" placeholder="输入用户名" size="large" :disabled="loading" />
            <div class="password-label">
              <label class="field" for="login-password">密码</label>
              <RouterLink to="/forgot-password">忘记密码</RouterLink>
            </div>
            <el-input id="login-password" v-model="loginForm.password" type="password" autocomplete="current-password" placeholder="输入密码" size="large" show-password :disabled="loading" />
            <p v-if="errorText" role="alert" class="form-error">{{ errorText }}</p>
            <el-button class="login-button" type="primary" size="large" native-type="submit" :loading="loading">登录 <el-icon><ArrowRight /></el-icon></el-button>
          </form>
          <div v-if="showDemoAccounts" class="demo-accounts">
            <p id="demo-accounts-label">填入演示账号</p>
            <div class="demo-options" role="group" aria-labelledby="demo-accounts-label">
              <button
                v-for="account in demoAccounts"
                :key="account.username"
                type="button"
                :disabled="loading"
                @click="fillDemoAccount(account)"
              >{{ account.label }}</button>
            </div>
          </div>
          <p class="register-link">还没有账号？<RouterLink to="/register">注册账号</RouterLink></p>
        </section>
      </div>

    </div>
  </main>
</template>

<style scoped>
.entry { min-height: 100%; display: flex; align-items: safe center; padding-bottom: 40px; background: var(--cc-paper); }
.entry-header { height: 86px; display: flex; align-items: center; justify-content: space-between; gap: 20px; }
.guide { display: inline-flex; align-items: center; gap: 8px; font-size: 14px; font-weight: 700; }
.entry-layout { display: grid; grid-template-columns: minmax(0, 1.25fr) minmax(0, 1fr); min-height: min(620px, calc(100svh - 156px)); border: 1px solid var(--cc-border); border-radius: 22px; overflow: hidden; background: var(--cc-surface); }
.entry-feature { position: relative; display: flex; align-items: end; min-width: 0; background: #293949; min-height: 500px; isolation: isolate; }
.entry-feature img, .entry-feature::after { position: absolute; inset: 0; width: 100%; height: 100%; }
.entry-feature img { object-fit: cover; object-position: center 49%; z-index: -2; }
.entry-feature::after { content: ''; z-index: -1; background: linear-gradient(0deg, #111e2aee, #111e2a72 35%, transparent 72%); }
.feature-copy { color: white; padding: clamp(27px, 4vw, 54px); }
.feature-copy h1 { font-size: clamp(36px, 5vw, 68px); letter-spacing: -.055em; line-height: 1.12; }
.feature-copy p { color: #f0f4fc; margin-top: 16px; max-width: 300px; font-size: 14px; line-height: 1.75; }
.entry-form { width: min(100%, 470px); align-self: center; justify-self: center; padding: 42px clamp(26px, 4vw, 62px); }
.entry-form h2 { font-size: clamp(25px, 3vw, 35px); letter-spacing: -.045em; }
.form-note { margin-top: 8px; color: var(--cc-muted); font-size: 14px; }
.roles { display: grid; grid-template-columns: repeat(3, 1fr); gap: 4px; margin: 25px 0 21px; padding: 4px; border: 1px solid var(--cc-border); border-radius: 9px; background: var(--cc-paper); }
.roles label { position: relative; cursor: pointer; min-width: 0; }
.sr-only { position: absolute; width: 1px; height: 1px; opacity: 0; overflow: hidden; }
.roles input { position: absolute; inset: 0; width: 100%; height: 100%; margin: 0; opacity: 0; cursor: pointer; }
.roles span { display: block; text-align: center; border: 1px solid transparent; border-radius: 6px; padding: 6px 3px; color: var(--cc-muted); font-size: 13px; font-weight: 650; white-space: nowrap; }
.roles input:checked + span { border-color: var(--cc-border); color: var(--cc-accent); background: var(--cc-surface); box-shadow: var(--sa-shadow-sm); }
.roles input:focus-visible + span { outline: 2px solid var(--cc-accent); }
.field { display: block; font-size: 13px; font-weight: 700; margin-bottom: 7px; }
.password-label { display: flex; align-items: baseline; justify-content: space-between; margin-top: 16px; }
.password-label a, .register-link { font-size: 13px; }
.form-error { margin-top: 9px; font-size: 13px; color: #ab263f; }
.login-button { width: 100%; margin-top: 20px; height: 46px; }
.login-button .el-icon { margin-left: 8px; }
.demo-accounts { margin-top: 18px; padding-top: 12px; border-top: 1px solid var(--cc-border); }
.demo-accounts p { color: var(--cc-muted); font-size: 12px; margin-bottom: 7px; }
.demo-options { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 6px; }
.demo-options button { min-height: 34px; padding: 4px; border: 1px solid var(--cc-border); border-radius: 6px; background: var(--cc-paper); color: var(--cc-ink); cursor: pointer; font-size: 12px; font-weight: 600; }
.demo-options button:not(:disabled):hover { color: var(--cc-accent); border-color: var(--cc-accent); }
.demo-options button:disabled { cursor: default; opacity: .6; }
.register-link { text-align: center; color: var(--cc-muted); margin-top: 20px; }
.register-link a { font-weight: 700; }
@media (max-width: 720px) {
  .entry { align-items: start; padding-bottom: 22px; }
  .entry-header { height: 62px; }
  .entry-layout { grid-template-columns: 1fr; border-radius: 16px; }
  .entry-feature { min-height: 230px; }
  .entry-feature h1 { font-size: clamp(30px, 7vw, 46px); }
  .feature-copy { padding: 23px; }
  .feature-copy p { margin-top: 8px; font-size: 13px; }
  .entry-form { padding: 25px 22px 24px; }
}
</style>
