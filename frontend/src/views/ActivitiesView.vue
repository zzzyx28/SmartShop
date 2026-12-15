<script setup>
import { computed, nextTick, onMounted, ref } from 'vue';
import { ArrowDown, ArrowRight, Calendar, Collection, Headset, Location, Mic, Search, Ticket, Trophy, User } from '@element-plus/icons-vue';
import { listActivities } from '@/api/activity';
import HeaderNav from '@/components/common/HeaderNav.vue';
import ActivityDetails from '@/components/activity/ActivityDetails.vue';
import { getActivityState } from '@/utils/activity-state';
import campusCover from '@/assets/campus-fair.webp';

const events = ref([]);
const loading = ref(true);
const failed = ref(false);
const filter = ref('');
const stateFilter = ref('');
const search = ref('');
const selectedActivity = ref(null);
const detailsOpen = ref(false);
const resultsHeading = ref(null);
const brokenPosters = ref(new Set());
const styles = {
  讲座: { color: 'blue', icon: Collection },
  比赛: { color: 'orange', icon: Trophy },
  志愿: { color: 'green', icon: User },
  文艺: { color: 'pink', icon: Mic }
};
const dateParts = new Intl.DateTimeFormat('zh-CN', { year: 'numeric', month: 'long', day: 'numeric' });
const dateTime = new Intl.DateTimeFormat('zh-CN', { weekday: 'short', hour: '2-digit', minute: '2-digit', hour12: false });
const dateFormat = new Intl.DateTimeFormat('zh-CN', { year: 'numeric', month: 'long', day: 'numeric', weekday: 'short' });
const categories = computed(() => [...new Set(events.value.map(item => item.activityType).filter(Boolean))]);
const activityStates = computed(() => [...new Set(events.value.map(item => getActivityState(item).label))]);
const matchingEvents = computed(() => {
  const query = search.value.trim().toLowerCase();
  return events.value.filter(item => (!filter.value || item.activityType === filter.value) &&
    (!stateFilter.value || getActivityState(item).label === stateFilter.value) &&
    [item.title, item.clubName, item.venue, item.activityType].some(value => String(value || '').toLowerCase().includes(query)));
});

function dateValue(value, format) {
  const date = new Date(value);
  return value && Number.isFinite(date.getTime()) ? format.format(date) : '时间待定';
}

function poster(item) {
  if (!item.posterUrl || brokenPosters.value.has(item.posterUrl)) return '';
  try {
    const url = new URL(item.posterUrl, window.location.origin);
    if (['http:', 'https:'].includes(url.protocol) && url.hostname !== 'example.com') return url.href;
  } catch {
    return '';
  }
  return '';
}

async function loadActivities(showLoading = true) {
  if (showLoading) loading.value = true;
  failed.value = false;
  try {
    const response = await listActivities();
    events.value = (response.data || []).slice().sort((a, b) => {
      const next = getActivityState(a).order;
      const other = getActivityState(b).order;
      const byDate = (a.eventStart || '9999').localeCompare(b.eventStart || '9999');
      return next - other || (next === 4 ? -byDate : byDate);
    });
    if (filter.value && !categories.value.includes(filter.value)) filter.value = '';
    if (stateFilter.value && !activityStates.value.includes(stateFilter.value)) stateFilter.value = '';
  } catch {
    if (showLoading) failed.value = true;
  } finally {
    if (showLoading) loading.value = false;
  }
}

const openDetails = (item) => {
  selectedActivity.value = item;
  detailsOpen.value = true;
};

async function goToResults() {
  await nextTick();
  resultsHeading.value?.focus();
  resultsHeading.value?.scrollIntoView({ block: 'start' });
}

onMounted(loadActivities);
</script>

<template>
  <HeaderNav />
  <main class="cc-shell calendar-page">
    <section class="calendar-hero" aria-labelledby="calendar-title">
      <div class="hero-content">
        <span class="hero-label"><el-icon><Calendar /></el-icon> 校园活动日历</span>
        <h1 id="calendar-title">去校园，<br />遇见有趣的事。</h1>
        <p>找一场想去的活动。选好票档就能报名，满员也可以排候补。</p>
        <div class="hero-actions">
          <a class="cc-link-button primary" href="#activity-list" @click.prevent="goToResults">浏览活动 <el-icon><ArrowDown /></el-icon></a>
          <RouterLink class="assistant-link" to="/assistant">问校园助手 <el-icon><ArrowRight /></el-icon></RouterLink>
        </div>
      </div>
      <div class="hero-photo"><img :src="campusCover" alt="树荫下的校园社团集市" fetchpriority="high" /></div>
    </section>

    <section id="activity-list" class="calendar-results" aria-labelledby="activity-heading">
      <div class="results-header">
        <div>
          <h2 id="activity-heading" ref="resultsHeading" tabindex="-1">活动列表</h2>
          <p v-if="!loading && !failed" aria-live="polite">{{ matchingEvents.length }} 场活动</p>
        </div>
        <div class="result-controls">
          <el-input v-model="search" clearable placeholder="搜索活动、社团或地点" aria-label="搜索活动、社团或地点" :prefix-icon="Search" size="large" class="search-field" />
          <el-select v-if="activityStates.length" v-model="stateFilter" clearable placeholder="全部状态" aria-label="筛选活动状态" size="large">
            <el-option v-for="state in activityStates" :key="state" :label="state" :value="state" />
          </el-select>
        </div>
      </div>
      <div v-if="categories.length" class="filters" role="group" aria-label="按活动类型筛选">
        <button v-for="category in ['', ...categories]" :key="category" type="button" :aria-pressed="filter === category" @click="filter = category">{{ category || '全部' }}</button>
      </div>
      <div v-if="loading" class="event-grid" role="status" aria-label="正在加载活动">
        <el-skeleton v-for="count in 3" :key="count" class="event-loading" :rows="3" animated />
      </div>
      <div v-else-if="failed" class="cc-empty" role="status">
        <strong>活动列表暂时无法加载</strong><p>请检查连接后重试。</p>
        <el-button @click="loadActivities()">重新加载</el-button>
      </div>
      <div v-else-if="!matchingEvents.length" class="cc-empty" role="status">
        <strong>{{ events.length ? '没有符合条件的活动' : '暂时没有发布活动' }}</strong>
        <el-button v-if="search || filter || stateFilter" @click="search = ''; filter = ''; stateFilter = ''">清除筛选</el-button>
      </div>
      <div v-else class="event-grid">
        <article v-for="item in matchingEvents" :key="item.id" class="event-card">
          <button type="button" class="event-button" @click="openDetails(item)">
            <span class="event-art" :class="styles[item.activityType]?.color || 'blue'">
              <img v-if="poster(item)" :src="poster(item)" alt="" loading="lazy" @error="brokenPosters.add(item.posterUrl)" />
              <template v-else>
                <span class="date-stamp">{{ dateValue(item.eventStart, dateParts) }}</span>
                <el-icon class="event-icon"><component :is="styles[item.activityType]?.icon || Calendar" /></el-icon>
              </template>
            </span>
            <span class="event-content">
              <span class="event-overline"><span>{{ item.activityType || '校园活动' }}</span><span class="event-state" :class="getActivityState(item).tone">{{ getActivityState(item).label }}</span></span>
              <span class="event-title">{{ item.title }}</span>
              <span class="event-meta"><el-icon><Calendar /></el-icon>{{ dateValue(item.eventStart, poster(item) ? dateFormat : dateTime) }}</span>
              <span class="event-meta"><el-icon><Location /></el-icon>{{ item.venue || '地点待定' }}</span>
              <span class="event-footer"><span>{{ item.clubName || '校园社团' }}</span><el-icon><ArrowRight /></el-icon></span>
            </span>
          </button>
        </article>
      </div>
    </section>

    <footer class="calendar-footer">
      <RouterLink :to="{ name: 'profile', query: { tab: 'waitlist' } }"><el-icon><Ticket /></el-icon>查看候补进度</RouterLink>
      <RouterLink to="/assistant"><el-icon><Headset /></el-icon>咨询活动与报名</RouterLink>
    </footer>
  </main>
  <ActivityDetails v-model="detailsOpen" :selected-activity="selectedActivity" @changed="loadActivities(false)" />
</template>

<style scoped>
.calendar-page { padding-block: 30px 22px; }
.calendar-hero { display: grid; grid-template-columns: minmax(0, .96fr) minmax(0, 1.04fr); overflow: hidden; min-height: 347px; border: 1px solid #d9e3f8; border-radius: 19px; background: #e7eeff; }
.hero-photo { position: relative; min-height: 0; }
.hero-photo img { position: absolute; inset: 0; width: 100%; height: 100%; object-fit: cover; object-position: center 53%; }
.hero-content { align-self: center; padding: 30px clamp(26px, 4vw, 53px) 34px; }
.hero-label { display: inline-flex; align-items: center; gap: 8px; margin-bottom: 16px; color: #2e4aa5; font-size: 13px; font-weight: 750; }
.hero-content h1 { color: #16284d; font-size: clamp(34px, 4.3vw, 60px); line-height: 1.13; letter-spacing: -.065em; }
.hero-content p { margin-top: 14px; color: #485a7c; font-size: 14px; line-height: 1.7; max-width: 310px; }
.hero-actions { display: flex; flex-wrap: wrap; align-items: center; gap: 9px 19px; margin-top: 23px; }
.assistant-link { display: inline-flex; align-items: center; gap: 7px; color: #2442a0; font-size: 14px; font-weight: 700; min-height: 38px; }
.calendar-results { padding-top: 31px; }
.results-header { display: flex; align-items: center; justify-content: space-between; gap: 14px; margin-bottom: 18px; }
.results-header h2 { font-size: clamp(24px, 3vw, 33px); letter-spacing: -.045em; }
.results-header p { margin-top: 5px; color: var(--cc-muted); font-size: 13px; }
.search-field { width: min(100%, 280px); }
.result-controls { display: flex; align-items: center; gap: 8px; }
.result-controls .el-select { width: 133px; flex-shrink: 0; }
.filters { display: flex; flex-wrap: wrap; gap: 7px; margin-bottom: 17px; }
.filters button { min-height: 36px; border: 1px solid var(--cc-border); border-radius: 7px; padding: 5px 14px; background: var(--cc-surface); color: var(--cc-ink-soft); cursor: pointer; font-size: 13px; }
.filters button:hover, .filters button[aria-pressed='true'] { border-color: #c6d4fb; background: var(--cc-accent-soft); color: var(--cc-accent); }
.filters button[aria-pressed='true'] { font-weight: 750; }
.event-grid { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 15px; }
.event-card, .event-loading { background: var(--cc-surface); border: 1px solid var(--cc-border); border-radius: 12px; min-width: 0; }
.event-loading { padding: 23px; }
.event-button { display: flex; flex-direction: column; text-align: left; width: 100%; height: 100%; border: 0; border-radius: inherit; padding: 0; cursor: pointer; overflow: hidden; color: inherit; background: none; }
.event-card:has(.event-button:hover) { border-color: var(--cc-accent); }
.event-art { position: relative; display: flex; align-items: center; justify-content: space-between; overflow: hidden; width: 100%; height: 92px; padding: 12px 19px; background: #e8eeff; color: #2c499e; }
.event-art.green { background: #e3f2eb; color: #27614b; }
.event-art.orange { background: #faedde; color: #885223; }
.event-art.pink { background: #f7e9f0; color: #854367; }
.event-art img { position: absolute; inset: 0; width: 100%; height: 100%; object-fit: cover; }
.date-stamp { font-size: 23px; font-weight: 750; letter-spacing: -.055em; }
.event-icon { font-size: 49px; opacity: .78; transform: rotate(-10deg); }
.event-content { display: flex; flex: 1; flex-direction: column; width: 100%; gap: 8px; padding: 14px 17px 12px; }
.event-overline, .event-footer { display: flex; align-items: center; justify-content: space-between; gap: 8px; font-size: 12px; color: var(--cc-muted); }
.event-state { color: var(--cc-green); font-weight: 650; white-space: nowrap; }
.event-state.info { color: var(--cc-muted); }
.event-state.warning { color: #825600; }
.event-state.primary { color: var(--cc-accent); }
.event-title { font-size: 17px; font-weight: 750; line-height: 1.4; margin-bottom: 2px; overflow-wrap: anywhere; }
.event-meta { display: flex; align-items: center; gap: 7px; font-size: 13px; color: var(--cc-muted); }
.event-meta .el-icon { flex: none; }
.event-footer { margin-top: auto; padding-top: 11px; border-top: 1px solid var(--cc-border); }
.event-footer .el-icon { color: var(--cc-accent); font-size: 15px; }
.calendar-footer { display: flex; flex-wrap: wrap; gap: 12px 24px; margin-top: 24px; padding-top: 15px; border-top: 1px solid var(--cc-border); }
.calendar-footer a { display: inline-flex; align-items: center; gap: 7px; font-size: 13px; font-weight: 650; }
@media (max-width: 850px) { .event-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); } }
@media (max-width: 620px) {
  .calendar-page { padding-top: 17px; }
  .calendar-hero { grid-template-columns: 1fr; }
  .hero-photo { min-height: 170px; }
  .calendar-results { padding-top: 24px; }
  .results-header { align-items: start; flex-direction: column; }
  .result-controls { width: 100%; }
  .search-field { width: 100%; }
  .event-grid { grid-template-columns: 1fr; }
}
</style>
