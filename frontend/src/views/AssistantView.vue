<script setup>
import { computed, onMounted, onUnmounted, ref } from 'vue';
import { useRoute } from 'vue-router';
import { ArrowDown, ArrowRight } from '@element-plus/icons-vue';
import { ElMessage, ElMessageBox } from 'element-plus';
import HeaderNav from '@/components/common/HeaderNav.vue';
import ChatBox from '@/components/chat/ChatBox.vue';
import AgentRunPanel from '@/components/chat/AgentRunPanel.vue';
import { conversationApi, orchestrationApi } from '@/api';
import { getCurrentUser, getToken } from '@/utils/auth';

const route = useRoute();
const user = getCurrentUser();
const messages = ref([]);
const conversationId = ref('');
const closed = ref(false);
const transferred = ref(false);
const loading = ref(true);
const requestError = ref('');
const run = ref(null);
const events = ref([]);
const streamState = ref('idle');
const actionLoading = ref(false);
let connection = null;
let pollTimer = null;
let answerIndex = -1;
let lastSequence = 0;
let finalizedRunId = null;
let disposed = false;

const done = new Set(['COMPLETED', 'PARTIALLY_COMPLETED', 'FAILED', 'CANCELLED', 'WAITING_USER']);
const waitingApproval = computed(() => run.value?.status === 'WAITING_APPROVAL');
const busyRun = computed(() => run.value && !done.has(run.value.status));
const executing = computed(() => busyRun.value && (run.value?.phase === 'EXECUTING' || run.value?.approvedAt));
const ready = computed(() => !!conversationId.value && !closed.value);
const initialPrompt = computed(() => typeof route.query.prompt === 'string' ? route.query.prompt : '');
const quickQuestions = [
  { label: '近一年活动', message: '查询近一年的活动' },
  { label: '活动和取消规则', message: '最近有哪些活动，报名之后怎么取消？' },
  { label: '查询我的报名', message: '帮我查一下我已经报名的活动。' },
  { label: '请助手代报名', message: '帮我报名普通票，先推荐可以报名的活动。' }
];

function message(content, type, timestamp) {
  const time = new Date(timestamp || Date.now()).toLocaleTimeString('zh-CN', { hour: '2-digit', minute: '2-digit', hour12: false });
  return { content, type, time };
}

async function readMessages(id) {
  const response = await conversationApi.getConversationMessages(id);
  return (response.data?.messages || []).map(item => message(item.text, item.speaker === 'user' ? 'user' : 'ai', item.timestamp));
}

async function logMessage(content, speaker) {
  if (!conversationId.value) return;
  try {
    await conversationApi.sendMessage(conversationId.value, { text: content, speaker, timestamp: new Date().toISOString() });
  } catch (error) {
    console.warn('保存会话消息失败', error);
    if (speaker === 'user' && transferred.value) throw error;
  }
}

function stopPolling() {
  clearInterval(pollTimer);
  pollTimer = null;
}

function startPolling(id) {
  stopPolling();
  let requesting = false;
  pollTimer = setInterval(async () => {
    if (requesting || loading.value) return;
    requesting = true;
    try {
      const latest = await readMessages(id);
      if (!disposed && conversationId.value === id && transferred.value && !closed.value && !loading.value) messages.value = latest;
    } catch (error) {
      console.warn('查询人工会话失败', error);
    } finally {
      requesting = false;
    }
  }, 1500);
}

function closeStream() {
  connection?.close();
  connection = null;
  streamState.value = 'idle';
}

function showAnswer(content) {
  if (answerIndex >= 0 && messages.value[answerIndex]) messages.value[answerIndex].content = content;
}

function showApproval() {
  closeStream();
  showAnswer(run.value.draftAnswer || '已生成报名操作草案，请查看并确认。');
}

function finishRun(answer, status) {
  closeStream();
  run.value.status = status;
  const text = answer || '本次运行没有返回可用结果。';
  showAnswer(text);
  if (finalizedRunId !== run.value.id) {
    finalizedRunId = run.value.id;
    void logMessage(text, 'assistant');
  }
}

function applySnapshot(snapshot) {
  if (!snapshot || snapshot.id !== run.value?.id || snapshot.nextEventSequence < lastSequence) return;
  run.value = snapshot;
  if (snapshot.events?.length) {
    const bySequence = new Map([...events.value, ...snapshot.events].map(event => [event.sequence, event]));
    events.value = [...bySequence.values()].sort((a, b) => a.sequence - b.sequence);
    lastSequence = Math.max(lastSequence, events.value.at(-1).sequence);
  }
  if (done.has(snapshot.status)) finishRun(snapshot.finalAnswer, snapshot.status);
  else if (snapshot.status === 'WAITING_APPROVAL') showApproval();
}

async function refreshSnapshot(id) {
  try {
    const response = await orchestrationApi.getRun(id);
    if (!disposed) applySnapshot(response.data);
  } catch (error) {
    console.warn('同步运行状态失败', error);
  }
}

function handleEvent(event) {
  if (event.runId !== run.value?.id || !event.sequence || event.sequence <= lastSequence) return;
  lastSequence = event.sequence;
  events.value.push(event);
  const payload = event.payload || {};
  for (const field of ['modelCalls', 'tokensUsed', 'supervisorRound']) {
    if (payload[field] !== undefined) run.value[field] = payload[field];
  }
  if (event.type === 'SUPERVISOR_THINKING') run.value.supervisorRound = payload.round ?? run.value.supervisorRound;
  if (event.type === 'PLAN_STARTED' || event.type === 'APPROVAL_GRANTED') run.value.status = 'RUNNING';
  if (event.type === 'TASKS_DELEGATED') {
    for (const task of payload.tasks || []) {
      if (!run.value.tasks.some(item => item.taskId === task.taskId)) run.value.tasks.push(task);
    }
  }
  if (payload.task && !run.value.tasks.some(item => item.taskId === payload.task.taskId)) run.value.tasks.push(payload.task);
  const task = run.value.tasks.find(item => item.taskId === event.taskId);
  if (task) {
    Object.assign(task, payload.task);
    if (event.type === 'TASK_STARTED') task.status = 'RUNNING';
    if (payload.status) task.status = payload.status;
  }
  if (event.type === 'APPROVAL_REQUIRED') {
    Object.assign(run.value, { status: 'WAITING_APPROVAL', operation: payload.operation, operationExpiresAt: payload.expiresAt, draftAnswer: payload.draftAnswer, approvalReason: payload.reason });
    showApproval();
  }
  const terminal = { RUN_COMPLETED: 'COMPLETED', RUN_CANCELLED: 'CANCELLED', RUN_FAILED: 'FAILED', RUN_NEEDS_INPUT: 'WAITING_USER' }[event.type];
  if (terminal) {
    finishRun(payload.answer, payload.status || terminal);
    void refreshSnapshot(event.runId);
  }
}

function connectStream(id) {
  closeStream();
  if (disposed) return;
  const params = new URLSearchParams({ after: String(lastSequence) });
  const token = getToken();
  if (token) params.set('token', token);
  const baseApi = (import.meta.env.VITE_APP_BASE_API || '/api').replace(/\/$/, '');
  const source = new EventSource(`${baseApi}/agent-runs/${id}/events?${params}`);
  connection = source;
  streamState.value = 'connecting';
  source.onopen = () => {
    if (connection !== source) return;
    streamState.value = 'live';
    void refreshSnapshot(id);
  };
  source.onmessage = (incoming) => {
    if (connection !== source) return;
    try { handleEvent(JSON.parse(incoming.data)); } catch (error) { console.warn('读取运行事件失败', error); }
  };
  source.onerror = () => {
    if (connection !== source) return;
    streamState.value = 'reconnecting';
    void refreshSnapshot(id);
  };
}

function trackRun(snapshot, restore = false) {
  run.value = { ...snapshot, tasks: snapshot.tasks || [] };
  events.value = [];
  lastSequence = 0;
  answerIndex = -1;
  if (restore) {
    const lastUserIndex = messages.value.findLastIndex(item => item.type === 'user');
    if (messages.value[lastUserIndex]?.content !== snapshot.query) {
      if (done.has(snapshot.status)) {
        finalizedRunId = snapshot.id;
        applySnapshot(snapshot);
        return;
      }
      messages.value.push(message(snapshot.query, 'user', snapshot.createdAt));
    }
    if (done.has(snapshot.status) && messages.value.slice(lastUserIndex + 1).some(item => item.content === snapshot.finalAnswer)) {
      finalizedRunId = snapshot.id;
      applySnapshot(snapshot);
      return;
    }
  }
  messages.value.push(message('正在整理问题…', 'ai'));
  answerIndex = messages.value.length - 1;
  applySnapshot(snapshot);
  if (busyRun.value && !waitingApproval.value) connectStream(snapshot.id);
}

async function initConversation(fresh = false) {
  loading.value = true;
  requestError.value = '';
  try {
    const response = fresh ? null : await conversationApi.getUserActiveConversation(user.id);
    if (disposed) return;
    let current = response?.data;
    let history;
    if (current) {
      try {
        history = await readMessages(current.conversationUuid);
      } catch (error) {
        if (error.code !== 404 && error.cause?.response?.status !== 404) throw error;
      }
    }
    if (disposed) return;
    if (!history) {
      current = (await conversationApi.createConversation({ userId: user.id, initialMessage: '想找一场活动，还是查一下报名规则？' })).data;
      if (disposed) return;
      history = await readMessages(current.conversationUuid);
    }
    conversationId.value = current.conversationUuid;
    transferred.value = current.status === 2;
    messages.value = history;
    if (disposed) return;
    closed.value = false;
    if (transferred.value) startPolling(conversationId.value);
    else if (current === response?.data) {
      const runs = await orchestrationApi.listRuns().catch(() => null);
      const latest = runs?.data?.find(item => item.conversationId === conversationId.value);
      if (latest && !disposed) trackRun(latest, true);
    }
  } catch (error) {
    requestError.value = error.message || '会话暂时无法打开。';
    conversationId.value = '';
  } finally {
    loading.value = false;
  }
}

async function send(content) {
  if (!ready.value || busyRun.value || loading.value || actionLoading.value) return;
  loading.value = true;
  messages.value.push(message(content, 'user'));
  try {
    await logMessage(content, 'user');
    if (!transferred.value && !disposed) {
      const key = globalThis.crypto?.randomUUID?.() || `${Date.now()}-${Math.random()}`;
      const response = await orchestrationApi.startRun({ message: content, conversationId: conversationId.value }, key);
      if (!disposed) trackRun(response.data);
    }
  } catch (error) {
    ElMessage.error(error.message || '发送失败，请重试。');
  } finally {
    loading.value = false;
  }
}

async function approve(approved) {
  if (!waitingApproval.value || actionLoading.value) return;
  const id = run.value.id;
  actionLoading.value = true;
  try {
    const response = await orchestrationApi.decideApproval(id, approved);
    if (disposed) return;
    applySnapshot(response.data);
    if (busyRun.value && !waitingApproval.value) {
      showAnswer('已确认草案，正在提交业务命令…');
      connectStream(id);
    }
  } catch (error) {
    ElMessage.error(error.message || '无法提交审批决定。');
    await refreshSnapshot(id);
    if (!disposed && busyRun.value && !waitingApproval.value && !connection) connectStream(id);
  } finally {
    actionLoading.value = false;
  }
}

async function cancelRun() {
  if (!busyRun.value) return;
  const response = await orchestrationApi.cancelRun(run.value.id);
  if (!disposed) applySnapshot(response.data);
}

async function stopRun() {
  if (actionLoading.value) return;
  actionLoading.value = true;
  try { await cancelRun(); } catch (error) { ElMessage.error(error.message || '无法停止运行。'); }
  finally { actionLoading.value = false; }
}

async function changeConversation(transfer) {
  if (!ready.value || executing.value || actionLoading.value || loading.value) return;
  const title = transfer ? '转接人工咨询' : '关闭会话';
  const question = transfer ? '转接后将由社团助手继续回复。' : '关闭后可以重新开启一段咨询。';
  try { await ElMessageBox.confirm(question, title, { confirmButtonText: title, cancelButtonText: '返回' }); }
  catch { return; }
  if (!ready.value || executing.value || actionLoading.value || loading.value) return;
  loading.value = true;
  try {
    await cancelRun();
    if (transfer) {
      await conversationApi.transferConversation(conversationId.value, { serviceUserId: null });
      transferred.value = true;
      messages.value.push(message('已转接，请等待社团助手回复。', 'system'));
      await logMessage('用户请求转接人工咨询', 'service');
      if (!disposed) startPolling(conversationId.value);
    } else {
      await conversationApi.closeConversation(conversationId.value);
      closed.value = true;
      stopPolling();
      messages.value.push(message('当前会话已关闭。', 'system'));
    }
  } catch (error) {
    ElMessage.error(error.message || `${title}失败。`);
  } finally {
    loading.value = false;
  }
}

function newConversation() {
  run.value = null;
  events.value = [];
  messages.value = [];
  void initConversation(true);
}

function jumpToTrace() {
  document.getElementById('trace-title')?.focus();
}

onMounted(() => initConversation());
onUnmounted(() => {
  disposed = true;
  stopPolling();
  closeStream();
});
</script>

<template>
  <div class="assistant-page">
    <HeaderNav />
    <main class="cc-shell assistant-main">
      <header class="cc-page-heading assistant-heading">
        <div><h1>校园助手</h1><p>查活动、问规则，或确认一项报名操作。</p></div>
        <RouterLink class="cc-link-button" to="/user">返回活动 <el-icon><ArrowRight /></el-icon></RouterLink>
      </header>
      <div v-if="requestError" class="conversation-error" role="alert">
        <span>{{ requestError }}</span>
        <el-button text size="small" @click="initConversation()">重新连接</el-button>
        <el-button text size="small" @click="newConversation">开启新会话</el-button>
      </div>
      <div class="workspace">
        <ChatBox
          :messages="messages"
          :placeholder="transferred ? '给社团助手留言' : '输入问题，回车发送'"
          :empty-text="loading ? '正在打开会话…' : '输入想咨询的问题'"
          :loading="loading"
          :disabled="!ready || busyRun || actionLoading"
          :conversation-ready="ready && !executing && !actionLoading"
          :transferred="transferred"
          :suggestions="quickQuestions"
          :suggested-message="initialPrompt"
          @send="send"
          @close-conversation="changeConversation(false)"
          @transfer-to-service="changeConversation(true)"
        >
          <template #status>
            <div v-if="waitingApproval" class="compose-notice"><span>有一项报名操作待确认</span><el-button text size="small" @click="jumpToTrace">查看草案 <el-icon><ArrowDown /></el-icon></el-button></div>
            <div v-else-if="closed" class="compose-notice"><span>会话已关闭</span><el-button text size="small" @click="newConversation">开启新会话</el-button></div>
          </template>
        </ChatBox>
        <AgentRunPanel :run="run" :events="events" :stream-state="streamState" :action-loading="actionLoading" @approve="approve(true)" @reject="approve(false)" @cancel="stopRun" />
      </div>
    </main>
  </div>
</template>

<style scoped>
.assistant-page { display: flex; flex-direction: column; min-height: 100%; }
.assistant-main { padding-bottom: 20px; }
.assistant-heading { display: flex; justify-content: space-between; align-items: end; gap: 12px; margin-block: 24px 19px; }
.assistant-heading p { margin-top: 6px; }
.workspace { display: grid; grid-template-columns: minmax(0, 1.65fr) minmax(320px, 1fr); gap: 14px; height: max(470px, calc(100dvh - 205px)); }
.compose-notice { display: flex; justify-content: space-between; align-items: center; gap: 5px; margin-bottom: 8px; padding: 3px 8px; background: #fff8e9; border-radius: 6px; color: #694600; font-size: 13px; }
.conversation-error { display: flex; flex-wrap: wrap; align-items: center; gap: 5px; margin-bottom: 10px; color: #a12139; }
.conversation-error .el-button { margin-left: 0; }
@media (max-width: 780px) {
  .assistant-heading { align-items: start; }
  .assistant-heading .cc-link-button { min-height: 36px; padding: 5px 8px; font-size: 12px; }
  .workspace { grid-template-columns: 1fr; grid-template-rows: clamp(400px, 66dvh, 580px) auto; height: auto; }
}
</style>
