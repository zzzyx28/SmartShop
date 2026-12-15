<script setup>
import { computed, ref, watch } from 'vue';
import { Calendar, Location } from '@element-plus/icons-vue';
import { getActivityById } from '@/api/activity';
import { createRegistration, getRegistrationOperation, joinWaitlist } from '@/api/registration';
import { getCurrentUser } from '@/utils/auth';
import { getActivityPhase, getActivityState } from '@/utils/activity-state';

const open = defineModel({ type: Boolean, default: false });
const props = defineProps({ selectedActivity: { type: Object, default: null } });
const emit = defineEmits(['changed']);
const activity = ref(null);
const selectedTier = ref(null);
const loading = ref(false);
const submitting = ref(false);
const errorText = ref('');
const loadFailed = ref(false);
const outcome = ref(null);
const queueOffered = ref(false);
const uncertain = ref(false);
const pendingKeys = new Map();
const userId = getCurrentUser()?.id;
let detailRequest = 0;

const tier = computed(() => activity.value?.tierList?.find(item => item.id === selectedTier.value));
const phase = computed(() => getActivityPhase(activity.value));
const activityState = computed(() => getActivityState(activity.value));
const canWait = computed(() => queueOffered.value || tier.value?.capacity === 0);
const canSubmit = computed(() => Boolean(tier.value && (phase.value === 'OPEN' || uncertain.value) && !loading.value && !loadFailed.value));
const submitLabel = computed(() => {
  if (uncertain.value) return '重试确认报名';
  if (phase.value !== 'OPEN' || !tier.value) return activityState.value.label;
  return canWait.value ? '加入候补' : '确认报名';
});
const dateFormat = new Intl.DateTimeFormat('zh-CN', { dateStyle: 'medium', timeStyle: 'short', hourCycle: 'h23' });
const priceFormat = new Intl.NumberFormat('zh-CN', { style: 'currency', currency: 'CNY' });

function formatDate(value) {
  const date = new Date(value);
  return value && Number.isFinite(date.getTime()) ? dateFormat.format(date) : '时间待定';
}

function readPendingKey(storageKey) {
  try { return pendingKeys.get(storageKey) || sessionStorage.getItem(storageKey); }
  catch { return pendingKeys.get(storageKey); }
}

function keyName(tierId) {
  return `campusclub:registration:${userId}:${tierId}`;
}

function getPendingKey(tierId) {
  const storageKey = keyName(tierId);
  let key = readPendingKey(storageKey);
  key ||= globalThis.crypto?.randomUUID?.() || `${Date.now()}-${Math.random()}`;
  pendingKeys.set(storageKey, key);
  try { sessionStorage.setItem(storageKey, key); } catch { /* Storage may be disabled. */ }
  return { key, storageKey };
}

function clearPendingKey(storageKey) {
  pendingKeys.delete(storageKey);
  try { sessionStorage.removeItem(storageKey); } catch { /* Storage may be disabled. */ }
}

async function loadDetails() {
  const request = ++detailRequest;
  const id = props.selectedActivity?.id;
  if (!open.value || !id) return;
  loading.value = true;
  loadFailed.value = false;
  errorText.value = '';
  try {
    const response = await getActivityById(id);
    if (request !== detailRequest) return;
    if (!response.data) throw new Error('活动已下架。');
    activity.value = response.data;
    const tiers = activity.value.tierList || [];
    if (!tiers.some(item => item.id === selectedTier.value)) {
      selectedTier.value = (tiers.find(item => item.isDefault === 1) || tiers[0])?.id ?? null;
    }
  } catch (error) {
    if (request !== detailRequest) return;
    loadFailed.value = true;
    errorText.value = error.message || '暂时无法获取活动详情。';
  } finally {
    if (request === detailRequest) loading.value = false;
  }
}

watch(() => [open.value, props.selectedActivity?.id], () => {
  if (!open.value) {
    detailRequest++;
    return;
  }
  activity.value = props.selectedActivity;
  outcome.value = null;
  selectedTier.value = null;
  uncertain.value = false;
  void loadDetails();
});

watch(selectedTier, () => {
  errorText.value = '';
  queueOffered.value = false;
  uncertain.value = Boolean(readPendingKey(keyName(selectedTier.value)));
});

async function submit() {
  if (!canSubmit.value || submitting.value) return;
  const current = tier.value;
  const id = activity.value.id;
  const wait = canWait.value && !uncertain.value;
  submitting.value = true;
  errorText.value = '';
  try {
    if (wait) {
      const response = await joinWaitlist(id, current.id);
      const receipt = response.data;
      if (!receipt) throw new Error('暂时无法获取候补结果，请稍后重试。');
      if (!['WAITING', 'PROMOTED'].includes(receipt.status)) throw new Error('候补状态已变更，请重新查看票档。');
      outcome.value = receipt.status === 'PROMOTED'
        ? { label: '已递补成功', registrationId: receipt.registrationId }
        : { label: '已加入候补', position: receipt.position, waitlist: true };
    } else {
      await submitRegistration(id, current);
    }
    if (outcome.value) emit('changed');
  } catch (error) {
    errorText.value = error.message || '提交失败，请稍后重试。';
    if (!wait && (/名额已满|票档有候补/.test(errorText.value))) queueOffered.value = true;
    const windowChanged = /活动报名尚未开始|活动已开始|活动报名已关闭/.test(errorText.value);
    if (windowChanged || (wait && /有空余名额/.test(errorText.value))) {
      queueOffered.value = false;
      await loadDetails();
      if (!loadFailed.value) errorText.value = error.message;
      if (windowChanged) emit('changed');
    }
  } finally {
    submitting.value = false;
  }
}

async function submitRegistration(id, current) {
  const { key, storageKey } = getPendingKey(current.id);
  let registration;
  try {
    const response = await createRegistration({ userId, activityId: id, tierName: current.tierName }, key);
    registration = response.data;
  } catch (error) {
    const status = error.cause?.response?.status;
    if (!error.cause || (status && status !== 408 && status < 500)) {
      clearPendingKey(storageKey);
      uncertain.value = false;
      throw error;
    }
    const response = await getRegistrationOperation(key).catch(() => null);
    registration = response?.data?.registration;
    if (!registration) {
      uncertain.value = true;
      throw new Error('暂时无法确认报名结果。重试会沿用本次提交编号。');
    }
  }
  if (!registration) throw new Error('报名回执暂时不可用，请重试。');
  clearPendingKey(storageKey);
  uncertain.value = false;
  outcome.value = { label: '报名成功', registrationId: registration?.id };
}
</script>

<template>
  <el-dialog v-model="open" title="活动详情" width="560" :show-close="!submitting" :close-on-click-modal="false" :close-on-press-escape="!submitting">
    <div v-if="activity" class="activity-detail" :aria-busy="loading || submitting">
      <span class="activity-club">{{ activity.clubName || '校园社团' }}</span>
      <h2>{{ activity.title }}</h2>
      <div class="activity-meta">
        <p><el-icon><Calendar /></el-icon>{{ formatDate(activity.eventStart) }}</p>
        <p><el-icon><Location /></el-icon>{{ activity.venue || '地点待定' }}</p>
        <el-tag :type="activityState.tone" effect="plain">{{ activityState.label }}</el-tag>
      </div>
      <p v-if="activity.description" class="description">{{ activity.description }}</p>
      <div v-if="outcome" class="outcome" role="status">
        <strong>{{ outcome.label }}</strong>
        <p v-if="outcome.position">当前约第 {{ outcome.position }} 位。名额释放后按票档队列顺序递补。</p>
        <p v-if="outcome.registrationId">报名编号 #{{ outcome.registrationId }}</p>
      </div>
      <template v-else>
        <p v-if="loading" role="status">正在查询最新票档…</p>
        <fieldset v-else-if="!loadFailed && activity.tierList?.length" class="tier-list" :disabled="submitting || uncertain || phase !== 'OPEN'">
          <legend>{{ phase === 'OPEN' ? '选择票档' : '票档信息' }}</legend>
          <label v-for="item in activity.tierList" :key="item.id" class="tier-option" :class="{ selected: selectedTier === item.id }">
            <input v-model="selectedTier" type="radio" name="tier" :value="item.id" />
            <span><strong>{{ item.tierName }}</strong><small v-if="item.capacity != null">{{ item.capacity > 0 ? `剩余 ${item.capacity} 个名额` : '名额已满' }}</small></span>
            <span>{{ Number(item.price) > 0 ? priceFormat.format(item.price) : '免费' }}</span>
          </label>
        </fieldset>
        <p v-else-if="!loadFailed">活动暂未设置票档。</p>
        <p v-if="!loading && phase === 'SCHEDULED'" class="helper">{{ formatDate(activity.registrationStart) }} 开始报名。</p>
        <p v-else-if="!loading && phase === 'OPEN' && canWait" class="helper">名额释放后按入队顺序自动递补。</p>
        <p v-if="errorText" class="submit-error" role="alert">{{ errorText }}</p>
      </template>
    </div>
    <template #footer>
      <template v-if="outcome">
        <RouterLink class="cc-link-button primary" :to="{ name: 'profile', query: { tab: outcome.waitlist ? 'waitlist' : 'registrations' } }">{{ outcome.waitlist ? '查看候补' : '查看报名' }}</RouterLink>
      </template>
      <template v-else>
        <el-button :disabled="submitting" @click="open = false">返回</el-button>
        <el-button v-if="loadFailed" type="primary" @click="loadDetails">重新加载</el-button>
        <el-button v-else-if="!loading" type="primary" :loading="submitting" :disabled="!canSubmit" @click="submit">{{ submitLabel }}</el-button>
      </template>
    </template>
  </el-dialog>
</template>

<style scoped>
.activity-detail { display: grid; gap: 13px; }
.activity-club { color: var(--cc-accent); font-weight: 700; }
.activity-detail h2 { color: var(--cc-ink); font-size: 25px; overflow-wrap: anywhere; }
.activity-meta { display: flex; gap: 8px 20px; flex-wrap: wrap; color: var(--cc-muted); }
.activity-meta p { display: inline-flex; align-items: center; gap: 6px; }
.description { white-space: pre-wrap; overflow-wrap: anywhere; }
.tier-list { border: 0; display: grid; gap: 8px; min-width: 0; padding: 0; margin: 3px 0 0; }
.tier-list legend { margin-bottom: 8px; color: var(--cc-ink); font-weight: 700; }
.tier-option { display: grid; grid-template-columns: auto 1fr auto; align-items: center; gap: 10px; border: 1px solid var(--cc-border); border-radius: 8px; padding: 9px 12px; cursor: pointer; }
.tier-option.selected { border-color: #b2c4f7; background: var(--cc-accent-soft); }
.tier-option small { display: block; color: var(--cc-muted); }
.tier-option input { accent-color: var(--cc-accent); }
.outcome { background: var(--cc-green-soft); color: var(--cc-green); padding: 13px; border-radius: 8px; }
.helper { color: var(--cc-muted); }
.submit-error { color: #a12139; }
</style>
