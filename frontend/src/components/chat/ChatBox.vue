<script setup>
import { nextTick, ref, watch } from 'vue';
import { ArrowRight, ChatLineRound, Headset } from '@element-plus/icons-vue';

const props = defineProps({
  messages: { type: Array, default: () => [] },
  placeholder: { type: String, default: '请输入消息' },
  emptyText: { type: String, default: '暂无消息' },
  userType: { type: String, default: 'user' },
  loading: { type: Boolean, default: false },
  disabled: { type: Boolean, default: false },
  conversationReady: { type: Boolean, default: true },
  transferred: { type: Boolean, default: false },
  suggestions: { type: Array, default: () => [] },
  suggestedMessage: { type: String, default: '' }
});
const emit = defineEmits(['send', 'closeConversation', 'transferToService']);
const draft = ref(props.suggestedMessage);
const history = ref(null);
const composer = ref(null);

watch(() => props.suggestedMessage, value => { if (value) draft.value = value; });
watch(() => props.messages.at(-1)?.content, async () => {
  const log = history.value;
  const shouldScroll = !log || log.scrollHeight - log.scrollTop - log.clientHeight < 130 ||
    ['user', 'service'].includes(props.messages.at(-1)?.type);
  await nextTick();
  if (history.value && shouldScroll) history.value.scrollTop = history.value.scrollHeight;
});

function sendMessage() {
  const message = draft.value.trim();
  if (!message || props.disabled || props.loading) return;
  draft.value = '';
  emit('send', message);
}

async function useSuggestion(text) {
  if (props.disabled || props.loading) return;
  draft.value = text;
  await nextTick();
  composer.value?.focus();
}

function handleEnter(event) {
  if (event.isComposing || event.shiftKey || event.keyCode === 229) return;
  event.preventDefault();
  sendMessage();
}

function ownMessage(msg) {
  return props.userType === 'user' ? msg.type === 'user' : msg.type === 'service';
}
</script>

<template>
  <section class="chat-box" aria-label="咨询会话">
    <div v-if="userType === 'user'" class="chat-header">
      <div class="chat-name"><span class="chat-mark"><el-icon><ChatLineRound /></el-icon></span><strong>{{ transferred ? '人工咨询' : '活动咨询' }}</strong></div>
      <div class="chat-actions">
        <el-button v-if="!transferred" text :icon="Headset" :disabled="!conversationReady || loading" @click="emit('transferToService')">转人工</el-button>
        <el-button text :disabled="!conversationReady || loading" @click="emit('closeConversation')">关闭会话</el-button>
      </div>
    </div>
    <div ref="history" class="chat-messages" role="log" aria-label="会话消息" aria-relevant="additions text">
      <div v-if="!messages.length" class="chat-empty">
        <strong>{{ emptyText }}</strong>
        <el-button v-if="userType === 'service'" @click="useSuggestion('您好，有什么可以帮助您的？')">填写问候</el-button>
      </div>
      <div v-for="(msg, index) in messages" :key="index" class="message" :class="{ own: ownMessage(msg), system: msg.type === 'system' }">
        <div class="message-content">{{ msg.content }}</div>
        <time v-if="msg.time" class="message-time">{{ msg.time }}</time>
      </div>
    </div>
    <div class="compose">
      <slot name="status" />
      <div v-if="suggestions.length && !transferred" class="suggestions" aria-label="示例问题">
        <button v-for="item in suggestions" :key="item.label" type="button" :disabled="disabled || loading" @click="useSuggestion(item.message)">{{ item.label }} <el-icon><ArrowRight /></el-icon></button>
      </div>
      <form class="composer" @submit.prevent="sendMessage">
        <textarea ref="composer" v-model="draft" rows="2" :placeholder="placeholder" aria-label="咨询消息" :disabled="disabled || loading" @keydown.enter="handleEnter"></textarea>
        <el-button native-type="submit" type="primary" :disabled="draft.trim() === '' || disabled" :loading="loading">发送 <el-icon><ArrowRight /></el-icon></el-button>
      </form>
    </div>
  </section>
</template>

<style scoped>
.chat-box { display: flex; flex-direction: column; width: 100%; height: 100%; min-height: 0; border: 1px solid var(--cc-border); border-radius: 14px; background: var(--cc-surface); overflow: hidden; }
.chat-header { display: flex; justify-content: space-between; align-items: center; gap: 4px; padding: 11px 15px; border-bottom: 1px solid var(--cc-border); }
.chat-name { display: flex; align-items: center; gap: 9px; white-space: nowrap; font-size: 15px; }
.chat-mark { display: grid; place-items: center; width: 29px; height: 29px; color: var(--cc-accent); background: var(--cc-accent-soft); border-radius: 7px; }
.chat-actions { display: flex; flex-wrap: wrap; justify-content: end; }
.chat-actions .el-button { margin: 0; padding-inline: 8px; color: var(--cc-muted); }
.chat-messages { display: flex; flex: 1; min-height: 0; flex-direction: column; gap: 12px; overflow-y: auto; padding: 16px; }
.chat-empty { flex: 1; display: grid; place-content: center; justify-items: center; gap: 9px; color: var(--cc-muted); font-size: 14px; }
.message { align-self: flex-start; max-width: min(88%, 44rem); padding: 9px 12px; border-radius: 4px 12px 12px 12px; background: var(--cc-paper-deep); }
.message.own { align-self: flex-end; border-radius: 12px 4px 12px 12px; background: var(--cc-accent-soft); color: #20366f; }
.message.system { align-self: center; text-align: center; border-radius: 8px; color: var(--cc-muted); background: var(--cc-paper); }
.message-content { white-space: pre-wrap; overflow-wrap: anywhere; font-size: 14px; line-height: 1.68; }
.message-time { display: block; text-align: end; margin-top: 4px; color: var(--cc-muted); font-size: 11px; font-variant-numeric: tabular-nums; }
.compose { padding: 12px 14px; border-top: 1px solid var(--cc-border); }
.suggestions { display: flex; flex-wrap: wrap; gap: 6px; margin-bottom: 9px; }
.suggestions button { display: inline-flex; align-items: center; gap: 5px; padding: 4px 8px; border: 1px solid var(--cc-border); border-radius: 6px; background: var(--cc-surface); color: var(--cc-accent); font-size: 12px; cursor: pointer; }
.suggestions button:not(:disabled):hover { background: var(--cc-accent-soft); }
.suggestions button:disabled { color: var(--cc-muted); cursor: default; }
.composer { display: flex; align-items: end; gap: 8px; }
.composer textarea { flex: 1; width: 0; min-height: 40px; max-height: 140px; background: var(--cc-surface); padding: 8px 10px; border: 1px solid var(--cc-border-strong); border-radius: 8px; resize: vertical; color: var(--cc-ink); font-size: 14px; }
.composer textarea:disabled { background: var(--cc-paper); }
.composer .el-button { min-height: 40px; }
.composer .el-icon { margin-left: 5px; }
@media (max-width: 380px) {
  .chat-header { padding-inline: 9px; }
  .chat-actions .el-button { padding-inline: 4px; font-size: 12px; }
}
</style>
