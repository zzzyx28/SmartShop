<script setup>
import { computed } from 'vue';
import { Check, Connection, Loading } from '@element-plus/icons-vue';

const props = defineProps({
  run: { type: Object, default: null },
  events: { type: Array, default: () => [] },
  streamState: { type: String, default: 'idle' },
  actionLoading: { type: Boolean, default: false }
});
const emit = defineEmits(['approve', 'reject', 'cancel']);

const roleNames = {
  SUPERVISOR: '主调度', ACTIVITY_RESEARCHER: '活动检索', REGISTRATION_SPECIALIST: '报名核验',
  POLICY_ANALYST: '政策检索', DATA_ANALYST: '统计查询', CAMPUS_GUIDE: '校园向导',
  TRANSACTION_EXECUTOR: '业务命令执行', QUALITY_REVIEWER: '结果审校'
};
const statusMeta = {
  QUEUED: ['排队中', 'muted'], RUNNING: ['执行中', 'running'], WAITING_APPROVAL: ['待确认', 'warning'],
  WAITING_USER: ['待补充', 'warning'], COMPLETED: ['已完成', 'success'],
  PARTIALLY_COMPLETED: ['部分完成', 'warning'], FAILED: ['失败', 'danger'], CANCELLED: ['已取消', 'muted']
};
const taskStates = { PENDING: '等待', RUNNING: '执行中', COMPLETED: '完成', FAILED: '失败', TIMED_OUT: '超时', SKIPPED: '跳过' };
const tasks = computed(() => props.run?.tasks || []);
const finishedCount = computed(() => tasks.value.filter(task => ['COMPLETED', 'FAILED', 'TIMED_OUT', 'SKIPPED'].includes(task.status)).length);
const recentEvents = computed(() => props.events.slice().reverse());
const runStatus = computed(() => statusMeta[props.run?.status] || [props.run?.status || '待开始', 'muted']);
const citedContext = computed(() => {
  const references = new Set(props.run?.answerSourceRefs || []);
  const currentTaskIds = new Set(tasks.value.map(task => task.taskId));
  const sources = new Map();
  for (const task of props.run?.contextTasks || []) {
    if (currentTaskIds.has(task.taskId)) continue;
    for (const source of task.result?.observations || []) {
      if (references.has(source.sourceRef)) sources.set(source.sourceRef, { ...source, role: task.role });
    }
  }
  return [...sources.values()];
});
const approvalExpiry = computed(() => props.run?.operationExpiresAt
  ? new Date(props.run.operationExpiresAt).toLocaleString('zh-CN', { hour12: false }) : null);
const canCancel = computed(() => ['QUEUED', 'RUNNING'].includes(props.run?.status) && props.run?.phase !== 'EXECUTING' && !props.run?.approvedAt);

const toolLabel = {
  listUpcomingActivities: '活动列表', searchActivities: '活动搜索', getActivityByTicketCode: '票档查询',
  searchActivityHistory: '按日期范围查活动',
  getActivitiesByClub: '社团活动', getRegistrationDetail: '报名详情', getMyRegistrations: '本人报名记录',
  getDashboardOverview: '仪表盘统计', getActivityStats: '活动统计', getCurrentUserProfile: '本人信息',
  searchKnowledge: '知识库检索'
};
</script>

<template>
  <aside id="run-trace" class="agent-panel" aria-labelledby="trace-title">
    <div class="panel-header">
      <h2 id="trace-title" tabindex="-1"><el-icon><Connection /></el-icon> 运行轨迹</h2>
      <span v-if="run" class="run-status" :class="runStatus[1]" role="status">{{ runStatus[0] }}</span>
    </div>
    <template v-if="run">
      <div v-if="run.status === 'WAITING_APPROVAL'" class="approval-card">
        <strong>确认后提交报名变更</strong>
        <p>{{ run.operation?.displayLabel || run.approvalReason }}</p>
        <dl v-if="run.operation" class="operation-details">
          <div v-if="run.operation.activityCode"><dt>活动编号</dt><dd>{{ run.operation.activityCode }}</dd></div>
          <div v-if="run.operation.tierName"><dt>票档</dt><dd>{{ run.operation.tierName }}</dd></div>
          <div v-if="run.operation.registrationId"><dt>报名编号</dt><dd>#{{ run.operation.registrationId }}</dd></div>
        </dl>
        <p v-if="approvalExpiry" class="expiry">确认截止 {{ approvalExpiry }}</p>
        <div class="approval-actions">
          <el-button size="small" :disabled="actionLoading" @click="emit('reject')">拒绝</el-button>
          <el-button size="small" type="primary" :loading="actionLoading" @click="emit('approve')">确认执行</el-button>
        </div>
      </div>
      <div v-if="streamState !== 'idle'" class="stream-line" role="status">
        <el-icon class="is-loading"><Loading /></el-icon>
        {{ streamState === 'reconnecting' ? '事件流断开，正在重连' : streamState === 'connecting' ? '正在连接事件流' : 'SSE 正在接收事件' }}
      </div>
      <dl class="run-meta">
        <div><dt>调度轮次</dt><dd>{{ run.supervisorRound ?? 0 }}</dd></div>
        <div><dt>任务结束</dt><dd>{{ finishedCount }}/{{ tasks.length }}</dd></div>
        <div><dt>模型调用</dt><dd>{{ run.modelCalls ?? 0 }}</dd></div>
        <div><dt>Tokens</dt><dd>{{ run.tokensUsed ?? 0 }}</dd></div>
      </dl>
      <div v-if="canCancel" class="cancel-row"><el-button size="small" plain :loading="actionLoading" @click="emit('cancel')">停止本次运行</el-button></div>
      <ol v-if="tasks.length" class="task-list" aria-label="专家任务">
        <li v-for="task in tasks" :key="task.taskId" class="task" :class="task.status?.toLowerCase()">
          <span class="task-marker"><el-icon v-if="task.status === 'COMPLETED'"><Check /></el-icon></span>
          <div class="task-content">
            <div class="task-heading"><strong>{{ roleNames[task.role] || task.role }}</strong><small>{{ taskStates[task.status] || task.status }}</small></div>
            <p>{{ task.objective }}</p>
            <small v-if="task.dependsOn?.length || task.latencyMs != null" class="task-caption"><span v-if="task.dependsOn?.length">基于 {{ task.dependsOn.length }} 个上游任务补查</span><span v-if="task.latencyMs != null">{{ task.latencyMs }} ms</span></small>
            <p v-if="task.error" class="task-error">{{ task.error }}</p>
            <details v-if="task.result" class="evidence">
              <summary>查看证据 · {{ task.result.observations?.length || 0 }} 个来源</summary>
              <p v-if="task.result.summary">{{ task.result.summary }}</p>
              <ul v-if="task.result.facts?.length"><li v-for="(fact, index) in task.result.facts" :key="index">{{ fact.claim }}</li></ul>
              <p v-for="gap in task.result.missingInformation" :key="gap" class="task-error">待确认 · {{ gap }}</p>
              <div v-for="source in task.result.observations" :key="source.sourceRef" class="source">
                <strong>{{ toolLabel[source.tool] || source.tool }}</strong><span>{{ source.success ? '成功' : '失败' }}{{ run.answerSourceRefs?.includes(source.sourceRef) ? ' · 答复引用' : '' }}</span>
                <p v-if="source.message">{{ source.message }}</p>
              </div>
            </details>
          </div>
        </li>
      </ol>
      <details v-if="citedContext.length" class="context-evidence">
        <summary>沿用历史证据 · {{ citedContext.length }} 个来源</summary>
        <div v-for="source in citedContext" :key="source.sourceRef" class="source">
          <strong>{{ toolLabel[source.tool] || source.tool }}</strong><span>{{ roleNames[source.role] || source.role }} · 答复引用</span>
          <p v-if="source.message">{{ source.message }}</p>
        </div>
      </details>
      <details v-if="recentEvents.length" class="event-log">
        <summary>审计事件（{{ recentEvents.length }}）</summary>
        <div v-for="event in recentEvents" :key="event.sequence" class="event-row"><code>#{{ event.sequence }}</code><p>{{ event.message || event.type }}</p></div>
      </details>
      <p class="run-id">运行编号 <code>{{ run.id?.slice(0, 8) }}</code></p>
    </template>
    <div v-else class="trace-empty">
      <strong>还没有运行记录</strong>
      <p>发送一个问题，这里会显示专家任务、来源证据和审批状态。</p>
      <ol><li>调度与委派</li><li>查询与核验证据</li><li>答复或提交审批草案</li></ol>
    </div>
  </aside>
</template>

<style scoped>
.agent-panel { min-width: 0; min-height: 0; border: 1px solid var(--cc-border); border-radius: 14px; background: var(--cc-surface); padding: 14px 16px; overflow: auto; }
.panel-header { display: flex; justify-content: space-between; align-items: center; gap: 8px; padding-bottom: 13px; border-bottom: 1px solid var(--cc-border); }
.panel-header h2 { display: flex; align-items: center; gap: 7px; font-size: 16px; }
.panel-header .el-icon { color: var(--cc-accent); }
.run-status { color: var(--cc-muted); background: var(--cc-paper); padding: 2px 8px; border-radius: 5px; font-size: 12px; font-weight: 700; white-space: nowrap; }
.run-status.running { background: var(--cc-accent-soft); color: var(--cc-accent); }
.run-status.success { background: var(--cc-green-soft); color: var(--cc-green); }
.run-status.warning { background: #fff1d5; color: #724b0d; }
.run-status.danger { background: #ffedf0; color: #a12139; }
.run-meta { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 6px; margin-block: 13px; }
.run-meta div { padding: 6px; border-radius: 6px; background: var(--cc-paper); }
.run-meta dt { color: var(--cc-muted); font-size: 11px; white-space: nowrap; }
.run-meta dd { color: var(--cc-ink); font-size: 15px; font-weight: 750; font-variant-numeric: tabular-nums; overflow-wrap: anywhere; }
.stream-line { display: flex; align-items: center; gap: 6px; margin-top: 12px; color: var(--cc-accent); font-size: 12px; }
.cancel-row { display: flex; justify-content: flex-end; margin-bottom: 10px; }
.task-list, .trace-empty ol { margin: 11px 0 0; list-style: none; padding: 0; }
.task { position: relative; display: grid; grid-template-columns: 16px minmax(0, 1fr); gap: 9px; }
.task:not(:last-child)::before { content: ''; width: 1px; background: var(--cc-border); position: absolute; top: 17px; bottom: 0; left: 7px; }
.task-marker { display: grid; place-items: center; margin-top: 2px; width: 15px; height: 15px; border-radius: 50%; border: 1px solid var(--cc-border-strong); background: var(--cc-surface); }
.task.running .task-marker { border-color: var(--cc-accent); background: var(--cc-accent-soft); }
.task.completed .task-marker { border-color: #b0dbc8; background: var(--cc-green-soft); color: var(--cc-green); font-size: 11px; }
.task.failed .task-marker, .task.timed_out .task-marker { border-color: #e4b8c2; background: #ffedf0; }
.task-content { padding-bottom: 14px; overflow-wrap: anywhere; }
.task-heading { display: flex; justify-content: space-between; gap: 5px; font-size: 13px; }
.task-heading small, .task-caption, .task-content p, .event-row p, .trace-empty p { color: var(--cc-muted); font-size: 12px; }
.task-content p { margin-top: 2px; }
.task-caption { display: flex; gap: 8px; margin-top: 3px; }
.evidence { font-size: 12px; margin-top: 4px; }
.evidence summary, .event-log summary, .context-evidence summary { cursor: pointer; color: var(--cc-accent); font-weight: 650; }
.evidence ul { padding-left: 17px; margin-block: 5px; }
.source { padding: 4px 6px; background: var(--cc-paper); border-radius: 5px; margin-top: 4px; }
.source span { margin-left: 6px; color: var(--cc-muted); }
.task-content .task-error { color: #8b4b11; }
.approval-card { margin-top: 12px; padding: 10px; border: 1px solid #e9d3a9; border-radius: 8px; background: #fff8e9; color: #694600; overflow-wrap: anywhere; }
.approval-card > p { font-size: 13px; margin-top: 4px; }
.approval-card .expiry { font-size: 11px; }
.operation-details { display: grid; gap: 2px; margin-top: 6px; font-size: 12px; }
.operation-details div { display: grid; grid-template-columns: auto 1fr; gap: 7px; }
.operation-details dd { font-weight: 650; }
.approval-actions { margin-top: 9px; display: flex; justify-content: flex-end; }
.context-evidence { margin-block: 9px; font-size: 12px; }
.event-log { border-top: 1px solid var(--cc-border); padding-top: 9px; font-size: 13px; }
.event-row { display: grid; grid-template-columns: 31px minmax(0, 1fr); gap: 5px; margin-top: 5px; }
.event-row code, .run-id { color: var(--cc-muted); font-size: 11px; }
.run-id { margin-top: 11px; }
.trace-empty { padding-top: 14px; display: grid; gap: 5px; }
.trace-empty strong { font-size: 14px; }
.trace-empty li { color: var(--cc-muted); font-size: 13px; padding: 0 0 12px 13px; border-left: 1px solid var(--cc-border); margin-left: 4px; }
.trace-empty li::before { content: ''; display: inline-block; width: 7px; height: 7px; border-radius: 50%; background: #a8b8dd; margin-left: -17px; margin-right: 10px; }
.trace-empty li:last-child { padding-bottom: 0; }
</style>
