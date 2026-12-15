<script setup>
import { ref, reactive, onMounted, watch, onUnmounted } from 'vue';
import HeaderNav from '@/components/common/HeaderNav.vue';
import SideMenu from '@/components/common/SideMenu.vue';
import StatCard from '@/components/admin/StatCard.vue';
import ConversationsManagement from '@/components/admin/ConversationsManagement.vue';
import ActivitiesManagement from '@/components/admin/ActivitiesManagement.vue';
import RegistrationsManagement from '@/components/admin/RegistrationsManagement.vue';
import PromptsManagement from '@/components/admin/PromptsManagement.vue';
import KnowledgeManagement from '@/components/admin/KnowledgeManagement.vue';
import AccountsManagement from '@/components/admin/AccountsManagement.vue';
import LogsManagement from '@/components/admin/LogsManagement.vue';
import NotificationManagement from '@/components/admin/NotificationManagement.vue';
import { dashboardApi } from '@/api/dashboard';
import { ElMessage } from 'element-plus';

const activeMenu = ref('dashboard');
const loading = ref(false);

// 图表实例
const activityChartRef = ref(null);
const registrationChartRef = ref(null);
let activityChart = null;
let registrationChart = null;

// 仪表盘数据
const dashboardData = reactive({
  stats: [
    { title: '今日活动', value: 0, icon: 'Location', color: '#244bd6' },
    { title: '今日报名', value: 0, icon: 'Ticket', color: '#21634c' },
    { title: '活跃用户', value: 0, icon: 'User', color: '#825600' },
    { title: '助手工单', value: 0, icon: 'Service', color: '#725095' }
  ],
  dates: [],
  dailyActivities: [],
  dailyRegistrations: []
});

// 加载仪表盘数据
const loadDashboardData = async () => {
  try {
    loading.value = true;
    
    // 调用仪表盘API获取数据
    const response = await dashboardApi.getDashboardOverview();
    
    if (response.code === 200) {
      const data = response.data;
      
      // 更新统计数据
      dashboardData.stats[0].value = data.todayActivities || 0;
      dashboardData.stats[1].value = data.todayRegistrations || 0;
      dashboardData.stats[2].value = data.activeUsers || 0;
      dashboardData.stats[3].value = data.serviceTickets || 0;
      
      dashboardData.dates = data.dates || [];
      dashboardData.dailyActivities = data.dailyActivities || [];
      dashboardData.dailyRegistrations = data.dailyRegistrations || [];
      
      // 初始化图表
      initCharts();
    } else {
      throw new Error(response.message || '获取仪表盘数据失败');
    }
  } catch (error) {
    console.error('加载仪表盘数据失败', error);
    ElMessage.error('加载数据失败: ' + (error.message || '未知错误'));
  } finally {
    loading.value = false;
  }
};

// 初始化图表（懒加载 ECharts 减小首屏包体积）
const initCharts = async () => {
  const echarts = await import('echarts');
  setTimeout(() => {
    if (activityChartRef.value) {
      if (activityChart) {
        activityChart.dispose();
      }
      activityChart = echarts.init(activityChartRef.value);
      const activityOption = {
        tooltip: {
          trigger: 'axis',
          axisPointer: {
            type: 'shadow'
          }
        },
        xAxis: {
          type: 'category',
          data: dashboardData.dates,
          axisLabel: {
            interval: 0,
            rotate: 30
          }
        },
        yAxis: {
          type: 'value',
          name: '活动数量'
        },
        series: [
          {
            name: '活动数量',
            type: 'bar',
            data: dashboardData.dailyActivities,
            itemStyle: {
              color: '#244bd6',
              borderRadius: [6, 6, 0, 0]
            }
          }
        ],
        grid: {
          left: '3%',
          right: '4%',
          bottom: '15%',
          containLabel: true
        }
      };
      activityChart.setOption(activityOption);
    }
    
    if (registrationChartRef.value) {
      if (registrationChart) {
        registrationChart.dispose();
      }
      registrationChart = echarts.init(registrationChartRef.value);
      const registrationOption = {
        tooltip: {
          trigger: 'axis'
        },
        xAxis: {
          type: 'category',
          data: dashboardData.dates,
          axisLabel: {
            interval: 0,
            rotate: 30
          }
        },
        yAxis: {
          type: 'value',
          name: '报名数量'
        },
        series: [
          {
            name: '报名数量',
            type: 'line',
            data: dashboardData.dailyRegistrations,
            smooth: true,
            itemStyle: {
              color: '#21634c'
            },
            areaStyle: {
              color: '#dceee5'
            }
          }
        ],
        grid: {
          left: '3%',
          right: '4%',
          bottom: '15%',
          containLabel: true
        }
      };
      registrationChart.setOption(registrationOption);
    }
  }, 100);
};

// 窗口大小变化时重绘图表
const resizeCharts = () => {
  if (activityChart) {
    activityChart.resize();
  }
  if (registrationChart) {
    registrationChart.resize();
  }
};

// 组件挂载时初始化
onMounted(() => {
  loadDashboardData();
  
  // 监听窗口大小变化
  window.addEventListener('resize', resizeCharts);
});

// 监听菜单切换，当回到仪表盘时重新加载数据
watch(activeMenu, (newValue) => {
  if (newValue === 'dashboard') {
    loadDashboardData();
  }
});

// 组件卸载时清理资源
onUnmounted(() => {
  // 移除窗口大小变化监听
  window.removeEventListener('resize', resizeCharts);
  
  // 销毁图表实例
  if (activityChart) {
    activityChart.dispose();
    activityChart = null;
  }
  if (registrationChart) {
    registrationChart.dispose();
    registrationChart = null;
  }
});

// 侧边栏菜单项
const menuItems = [
  { index: 'dashboard', title: '仪表盘', icon: 'DataBoard' },
  { index: 'activities', title: '活动管理', icon: 'Location' },
  { index: 'registrations', title: '报名管理', icon: 'Ticket' },
  { index: 'conversations', title: '会话管理', icon: 'ChatDotRound' },
  { index: 'prompts', title: '提示词管理', icon: 'ChatLineRound' },
  { index: 'knowledge', title: '知识库管理', icon: 'Document' },
  { index: 'accounts', title: '账号管理', icon: 'UserFilled' },
  { index: 'notifications', title: '通知记录', icon: 'Message' },
  { index: 'logs', title: '日志信息', icon: 'List' }
];
</script>

<template>
  <div class="admin-container">
    <!-- 使用通用顶部导航栏组件 -->
    <HeaderNav />
    
    <!-- 主要内容区域 -->
    <main class="main-content">
      <!-- 左侧导航 -->
      <div class="sidebar">
        <!-- 使用通用侧边栏组件 -->
        <SideMenu
          :menu-items="menuItems"
          :active-menu="activeMenu"
          @select="activeMenu = $event"
        />
      </div>
      
      <!-- 内容区域 -->
      <div class="content-area">
        <!-- 仪表盘 -->
        <div v-if="activeMenu === 'dashboard'">
          <h1 class="cc-page-title">运营概览</h1>
          <div v-loading="loading" class="stats-container">
            <!-- 使用统计卡片组件 -->
            <StatCard 
              v-for="(stat, index) in dashboardData.stats" 
              :key="index"
              :title="stat.title"
              :value="stat.value"
              :icon="stat.icon"
              :color="stat.color"
            />
          </div>
          
          <div class="row">
            <el-card class="chart-card">
              <template #header>
                <div class="card-header">
                  <span>活动概览</span>
                </div>
              </template>
              <div ref="activityChartRef" class="chart-container"></div>
            </el-card>
            
            <el-card class="chart-card">
              <template #header>
                <div class="card-header">
                  <span>报名趋势</span>
                </div>
              </template>
              <div ref="registrationChartRef" class="chart-container"></div>
            </el-card>
          </div>
        </div>
        
        <div v-if="activeMenu === 'activities'">
          <h2 class="cc-page-title">活动管理</h2>
          <ActivitiesManagement />
        </div>
        
        <div v-if="activeMenu === 'registrations'">
          <h2 class="cc-page-title">报名管理</h2>
          <RegistrationsManagement />
        </div>
        
        <!-- 会话管理 -->
        <div v-if="activeMenu === 'conversations'">
          <h2 class="cc-page-title">会话管理</h2>
          <ConversationsManagement />
        </div>
        
        <!-- 提示词管理 -->
        <div v-if="activeMenu === 'prompts'">
          <h2 class="cc-page-title">提示词管理</h2>
          <PromptsManagement />
        </div>
        
        <!-- 知识库管理 -->
        <div v-if="activeMenu === 'knowledge'">
          <h2 class="cc-page-title">知识库管理</h2>
          <KnowledgeManagement />
        </div>
        
        <!-- 账号管理 -->
        <div v-if="activeMenu === 'accounts'">
          <h2 class="cc-page-title">账号管理</h2>
          <AccountsManagement />
        </div>
        
        <!-- 日志信息 -->
        <div v-if="activeMenu === 'notifications'">
          <h2 class="cc-page-title">通知记录</h2>
          <NotificationManagement />
        </div>

        <div v-if="activeMenu === 'logs'">
          <h2 class="cc-page-title">日志信息</h2>
          <LogsManagement />
        </div>
      </div>
    </main>
  </div>
</template>

<style scoped>
.admin-container { display: flex; flex-direction: column; }
.main-content { flex: 1; display: grid; grid-template-columns: 214px minmax(0, 1fr); min-height: 0; }
.sidebar { border-right: 1px solid var(--cc-border); background: var(--cc-surface); overflow: auto; }
.content-area { width: 100%; max-width: 1440px; margin-inline: auto; padding: 27px clamp(16px, 3vw, 43px); overflow: auto; }
.stats-container { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 13px; margin-bottom: 17px; }
.row { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 14px; margin-bottom: 14px; }
.chart-card :deep(.el-card__header) { font-weight: 700; padding: 13px 16px; }
.chart-container { height: 290px; width: 100%; }
@media (max-width: 970px) { .stats-container { grid-template-columns: repeat(2, minmax(0, 1fr)); } .row { grid-template-columns: 1fr; } }
@media (max-width: 740px) {
  .main-content { grid-template-columns: 1fr; grid-template-rows: auto minmax(0, 1fr); }
  .sidebar { overflow-x: auto; border-right: 0; border-bottom: 1px solid var(--cc-border); }
  .content-area { padding-top: 18px; }
}
</style>
