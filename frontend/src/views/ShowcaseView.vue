<script setup>
import { computed, ref } from 'vue';
import { ArrowRight, Calendar, Connection, Message, Ticket } from '@element-plus/icons-vue';
import HeaderNav from '@/components/common/HeaderNav.vue';

const stories = [
  {
    id: 'registration', label: '报名与候补', icon: Ticket,
    title: '最后一个名额，怎样只分配一次？',
    intro: 'Ticket 服务在同一个 MySQL 事务里扣减库存、创建报名、保存幂等回执并写入 Outbox。入口收到相同的操作键和参数时，可以返回已有回执。',
    steps: [
      ['用户提交', '附带操作键'], ['Ticket 事务', '校验活动与参与状态，锁定票档'], ['提交回执', '库存、报名与 Outbox 一起提交']
    ],
    detail: '满员时可加入候补。名额释放后，后台按同一票档内的入队顺序递补。活动与用户的组合锁用于约束跨票档重复参加。',
    demo: '先用小林加入「播客录音间体验」的候补，再让小明取消原报名。刷新小林的候补列表，即可查看递补结果。',
    link: { name: 'user' }, action: '打开活动日历'
  },
  {
    id: 'notification', label: '可靠通知', icon: Message,
    title: '报名已经提交，通知怎样送达？',
    intro: 'Ticket 把待发送事件写进 Outbox，后台任务通过 RocketMQ 投递给 User。User 在本地事务内用 Inbox 去重并创建通知任务。',
    steps: [
      ['Ticket Outbox', '与报名同事务写入'], ['RocketMQ', '后台发布，支持重投'], ['User Inbox', '事件去重，创建通知任务']
    ],
    detail: '报名按业务回执确认，通知最终一致。通知供应商结果不确定时保留 UNCERTAIN 状态，核对后可从管理接口补发。',
    demo: '完成一次真实报名后，可在运营管理的「通知记录」查看投递状态。演示环境默认使用本地邮件替身。',
    link: { name: 'user' }, action: '进入报名流程'
  },
  {
    id: 'assistant', label: '助手与审批', icon: Connection,
    title: '助手怎样把一句话变成可确认的操作？',
    intro: 'Supervisor 按问题委派专家查活动、本人报名或政策，必要时根据证据缺口追加查询。前端通过 SSE 显示任务状态、证据和来源。',
    steps: [
      ['Supervisor', '规划、委派和补查'], ['领域专家', '读取业务数据或 RAG 政策'], ['用户确认', '批准冻结的操作草案，Java 提交']
    ],
    detail: '审批草案含具体目标和有效期。用户确认后，Java 执行器提交业务命令并依据回执展示结果。Agent 运行时部署为单实例。',
    demo: '先同时问近期活动和取消规则，再从结果里选一场请助手代报名。默认本地模型替身支持只读查询和 SSE。演示动态规划与生成审批草案时，需要配置真实模型。',
    link: { name: 'assistant', query: { prompt: '最近有哪些活动，报名之后怎么取消？' } }, action: '打开助手并填入示例'
  }
];
const selected = ref(stories[0].id);
const story = computed(() => stories.find(item => item.id === selected.value));
</script>

<template>
  <HeaderNav />
  <main class="cc-shell showcase">
    <section class="project-hero" aria-labelledby="project-title">
      <div class="intro">
        <p class="project-label">CampusClub / 项目导览</p>
        <h1 id="project-title">校园活动背后的<br />三条工程链路</h1>
        <p>从抢到一个名额，到收到通知，再到批准一次助手操作。沿着用户实际会走的路径，看服务怎么协作。</p>
        <a href="#workflows" class="cc-link-button primary">查看工程链路 <el-icon><ArrowRight /></el-icon></a>
      </div>
      <div class="architecture" aria-label="服务边界">
        <h2>服务边界</h2>
        <div class="gateway"><el-icon><Calendar /></el-icon><strong>Spring Cloud Gateway</strong><small>统一入口 · JWT · 共享限流</small></div>
        <div class="services">
          <div><strong>Ticket</strong><span>票档与报名</span></div>
          <div><strong>User</strong><span>账号与通知</span></div>
          <div><strong>AI</strong><span>会话与编排</span></div>
        </div>
        <p>Nacos 服务发现 · 各服务独立数据边界</p>
      </div>
    </section>

    <section id="workflows" class="workflows" aria-labelledby="workflow-title">
      <h2 id="workflow-title">工程链路</h2>
      <div class="selectors" role="group" aria-label="选择要查看的工程链路">
        <button v-for="item in stories" :key="item.id" type="button" :aria-pressed="selected === item.id" @click="selected = item.id"><el-icon><component :is="item.icon" /></el-icon>{{ item.label }}</button>
      </div>
      <article class="story" aria-labelledby="story-title">
        <div class="story-main">
          <h3 id="story-title">{{ story.title }}</h3>
          <p>{{ story.intro }}</p>
          <ol class="steps" aria-label="处理顺序">
            <li v-for="[name, caption] in story.steps" :key="name"><strong>{{ name }}</strong><span>{{ caption }}</span></li>
          </ol>
          <p>{{ story.detail }}</p>
        </div>
        <aside class="demo-note">
          <h3>现场演示</h3>
          <p>{{ story.demo }}</p>
          <RouterLink class="cc-link-button" :to="story.link">{{ story.action }} <el-icon><ArrowRight /></el-icon></RouterLink>
        </aside>
      </article>
    </section>
  </main>
</template>

<style scoped>
.showcase { padding-block: 34px 38px; }
.project-hero { display: grid; grid-template-columns: 1fr minmax(0, .95fr); align-items: stretch; gap: clamp(23px, 5vw, 72px); }
.intro { padding: 18px 0; }
.project-label { font-weight: 750; font-size: 13px; color: var(--cc-accent); }
.intro h1 { margin: 12px 0; font-size: clamp(34px, 5vw, 65px); line-height: 1.15; letter-spacing: -.065em; }
.intro > p:not(.project-label) { color: var(--cc-muted); max-width: 420px; line-height: 1.75; }
.intro .cc-link-button { margin-top: 19px; }
.architecture { background: #1b2d52; color: #fff; border-radius: 18px; padding: clamp(18px, 3.3vw, 41px); display: grid; align-content: center; }
.architecture h2 { font-size: 17px; margin-bottom: 21px; }
.gateway { background: #28416d; border: 1px solid #566c93; border-radius: 9px; padding: 12px; text-align: center; display: grid; justify-items: center; gap: 3px; font-size: 15px; }
.gateway .el-icon { color: #c3d5ff; font-size: 18px; }
.gateway small, .services span, .architecture p { color: #c5d4ef; font-size: 12px; }
.services { padding-top: 24px; position: relative; display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 9px; text-align: center; }
.services::before { content: ''; position: absolute; left: 50%; height: 24px; width: 1px; background: #7186aa; top: 0; }
.services div { position: relative; display: grid; border: 1px solid #566c93; border-radius: 8px; padding: 7px 2px; background: #1b2d52; }
.services div::before { content: ''; position: absolute; top: -13px; bottom: 100%; left: 50%; width: 1px; background: #7186aa; }
.services div:first-child::after, .services div:last-child::after { content: ''; position: absolute; top: -13px; background: #7186aa; height: 1px; width: calc(50% + 6px); }
.services div:first-child::after { left: 50%; }
.services div:last-child::after { right: 50%; }
.architecture p { text-align: center; margin-top: 14px; }
.workflows { margin-top: 35px; }
.workflows > h2 { font-size: clamp(24px, 3vw, 33px); letter-spacing: -.045em; }
.selectors { display: flex; gap: 9px; flex-wrap: wrap; margin: 14px 0; }
.selectors button { display: inline-flex; align-items: center; gap: 7px; min-height: 39px; padding: 5px 12px; border: 1px solid var(--cc-border); border-radius: 8px; color: var(--cc-ink-soft); background: var(--cc-surface); font-size: 13px; cursor: pointer; }
.selectors button[aria-pressed='true'], .selectors button:hover { border-color: #baccf7; background: var(--cc-accent-soft); color: var(--cc-accent); }
.selectors button[aria-pressed='true'] { font-weight: 750; }
.story { display: grid; grid-template-columns: minmax(0, 2.1fr) minmax(0, 1fr); background: var(--cc-surface); border: 1px solid var(--cc-border); border-radius: 14px; }
.story-main, .demo-note { padding: clamp(17px, 3vw, 29px); }
.story h3 { margin-bottom: 10px; font-size: 20px; letter-spacing: -.02em; }
.story p { font-size: 14px; color: var(--cc-muted); line-height: 1.75; }
.steps { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 20px; padding: 0; margin: 17px 0; list-style: none; }
.steps li { position: relative; border-top: 2px solid #a4b8ee; padding-block: 8px 5px; display: grid; align-content: start; gap: 2px; font-size: 13px; }
.steps li:not(:last-child)::after { content: '→'; position: absolute; top: 9px; right: -16px; color: var(--cc-accent); }
.steps span { color: var(--cc-muted); font-size: 12px; }
.demo-note { background: #f0f4fe; align-self: stretch; border-radius: 0 13px 13px 0; }
.demo-note h3 { font-size: 16px; }
.demo-note .cc-link-button { margin-top: 15px; white-space: normal; }
@media (max-width: 750px) {
  .showcase { padding-top: 15px; }
  .project-hero, .story { grid-template-columns: 1fr; }
  .project-hero { gap: 10px; }
  .demo-note { border-radius: 0 0 13px 13px; }
}
</style>
