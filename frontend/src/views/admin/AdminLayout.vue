<script setup lang="ts">
/**
 * 管理后台共享布局：分组侧栏导航（与个人中心共用 SideNav：滑动笔触指示、窄屏横向导航条）+ 右侧内容。
 */
import { computed } from 'vue';
import { useRoute } from 'vue-router';
import { useAuthStore } from '@/stores/auth';
import SideNav, { type SideGroup } from '@/components/shell/SideNav.vue';

const route = useRoute();
const auth = useAuthStore();

const groups: SideGroup[] = [
  {
    label: '概览',
    links: [{ no: '00', label: '管理概览', sub: '统一待办 · 计数', to: '/admin' }],
  },
  {
    label: '内容管理',
    links: [
      { no: '01', label: '基准审核', sub: '内容查看 · 审核 · 下架', to: '/admin/reviews' },
      { no: '02', label: '作品管理', sub: '检索 · 隐藏 · 恢复', to: '/admin/submissions' },
      { no: '03', label: '基准集管理', sub: '审核 · 发布 · 下架', to: '/admin/suite-reviews' },
      { no: '04', label: '举报管理', sub: '举报处理 · 隐藏', to: '/admin/reports' },
    ],
  },
  {
    label: '用户与评审',
    links: [
      { no: '安', label: '安全管理', sub: '来源记录 · 批量处置 · 选票排除', to: '/admin/security' },
      { no: '05', label: '用户管理', sub: '账户状态 · 管理员任免', to: '/admin/users' },
      { no: '06', label: '评审分配', sub: '评审任务 · 取消', to: '/admin/review-assignments' },
    ],
  },
  {
    label: '评测配置',
    links: [
      { no: '07', label: '模型管理', sub: '模型注册', to: '/admin/models' },
      { no: '08', label: '运行配置', sub: 'Harness 注册', to: '/admin/harnesses' },
      { no: '11', label: '总榜管理', sub: '自动收录 · 排除 · 历史批次', to: '/admin/rankings' },
      { no: '12', label: '模型身份', sub: '归名 · 别名 · 合并 · 回填', to: '/admin/model-identities' },
    ],
  },
  {
    label: '运行与日志',
    links: [
      { no: '13', label: '执行节点', sub: 'Worker 注册 · 撤销', to: '/admin/workers' },
      { no: '14', label: '平台运行', sub: '发起 · 取消', to: '/admin/controlled-runs' },
      { no: '15', label: '审计日志', sub: '操作记录', to: '/admin/audit' },
    ],
  },
];
const active = computed(() => groups.flatMap((g) => g.links).map((l) => l.to).find((to) => route.path === to));
</script>

<template>
  <div class="admin-shell">
    <SideNav :groups="groups" :active="active" label="管理后台导航">
      <template #head>
        <RouterLink to="/admin" class="admin-who">
          <span class="seal-dot" aria-hidden="true">管</span>
          <span class="ws-who-text"><b>管理后台</b><small>{{ auth.user?.displayName || auth.user?.login || '' }} · {{ auth.isSuperAdmin ? '超级管理员' : '管理员' }}</small></span>
        </RouterLink>
      </template>
    </SideNav>
    <section class="admin-body">
      <slot />
    </section>
  </div>
</template>

<style scoped>
.admin-shell { display: grid; grid-template-columns: 272px minmax(0, 1fr); gap: clamp(24px, 3vw, 44px); align-items: start; }
.admin-body { min-width: 0; }
.admin-body :deep(.drawer) { grid-template-columns: repeat(auto-fit, minmax(min(100%, 300px), 1fr)); }
.admin-who { display: flex; align-items: center; gap: 12px; padding: 4px 4px 16px; margin-bottom: 8px; border-bottom: 3px double var(--ink); text-decoration: none; color: var(--ink); }
.seal-dot {
  width: 40px; height: 40px; flex: none; display: grid; place-items: center;
  background: var(--seal); color: var(--seal-on); font-family: var(--serif); font-size: var(--text-emphasis); font-weight: 700;
  border-radius: 3px; transform: rotate(-4deg); box-shadow: inset 0 0 0 2px rgba(246,241,228,.3);
}
@media (max-width: 900px) {
  .admin-shell { grid-template-columns: minmax(0, 1fr); gap: 0; }
  .admin-body { padding-top: 16px; }
}
</style>
