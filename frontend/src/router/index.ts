import { createRouter, createWebHistory, type RouteRecordRaw } from 'vue-router';
import { useAuthStore } from '@/stores/auth';
import { applyRouteHead } from '@/lib/seo';
const BenchmarkDetailView = () => import('@/views/BenchmarkDetailView.vue');
const CollectionDetailView = () => import('@/views/CollectionDetailView.vue');
const ExploreView = () => import('@/views/ExploreView.vue');
const PlaceholderView = () => import('@/views/PlaceholderView.vue');
const ForbiddenView = () => import('@/views/ForbiddenView.vue');
const HarnessesView = () => import('@/views/HarnessesView.vue');
const ModelsView = () => import('@/views/ModelsView.vue');
const PairVoteView = () => import('@/views/PairVoteView.vue');
const CompareView = () => import('@/views/CompareView.vue');
const ReviewWorkbenchView = () => import('@/views/ReviewWorkbenchView.vue');
const SubmissionDetailView = () => import('@/views/SubmissionDetailView.vue');
const SuiteDetailView = () => import('@/views/SuiteDetailView.vue');
const SuitesView = () => import('@/views/SuitesView.vue');
const JobsView = () => import('@/views/me/JobsView.vue');
const ControlledRunsView = () => import('@/views/me/ControlledRunsView.vue');
const ReportsView = () => import('@/views/me/ReportsView.vue');
const AdminHomeView = () => import('@/views/admin/AdminHomeView.vue');
const AdminReviewsView = () => import('@/views/admin/AdminReviewsView.vue');
const AdminReportsView = () => import('@/views/admin/AdminReportsView.vue');
const AdminSecurityView = () => import('@/views/admin/AdminSecurityView.vue');
const AdminUsersView = () => import('@/views/admin/AdminUsersView.vue');
const AdminAssignmentsView = () => import('@/views/admin/AdminAssignmentsView.vue');
const AdminModelsView = () => import('@/views/admin/AdminModelsView.vue');
const AdminHarnessesView = () => import('@/views/admin/AdminHarnessesView.vue');
const AdminWorkersView = () => import('@/views/admin/AdminWorkersView.vue');
const AdminAuditView = () => import('@/views/admin/AdminAuditView.vue');
const AdminControlledRunsView = () => import('@/views/admin/AdminControlledRunsView.vue');
const LoginView = () => import('@/views/LoginView.vue');
const RegisterView = () => import('@/views/RegisterView.vue');
const MeView = () => import('@/views/me/MeView.vue');
const MyVersionsView = () => import('@/views/me/MyVersionsView.vue');
const MySubmissionsView = () => import('@/views/me/MySubmissionsView.vue');
const BookmarksView = () => import('@/views/me/BookmarksView.vue');
const BenchmarkCreateView = () => import('@/views/authoring/BenchmarkCreateView.vue');
const VersionEditView = () => import('@/views/authoring/VersionEditView.vue');
const SubmitView = () => import('@/views/authoring/SubmitView.vue');

/**
 * 全量路由表。已实现的页面替换占位组件即可；meta.title 为占位牌与 <title> 用语。
 * meta.requiresAuth: 需登录；meta.requiresAdmin: 需 ADMIN（隐含登录）。
 */
const routes: RouteRecordRaw[] = [
  /* ---- 公共 ---- */
  {
    path: '/', name: 'home', component: () => import('@/views/home/HomeView.vue'), meta: { title: '首页', description: 'OpenBenchHub · 衡 — 社区共建的 AI 评测平台：分享基准，记录 AI 表现。' },
    beforeEnter: (to) => {
      /* 兼容旧链接：/ 曾是基准库，带筛选 query 的旧分享链接直接落到新 /explore */
      const legacy = ['category', 'q', 'kind', 'tag', 'page'];
      if (legacy.some((k) => to.query[k] !== undefined)) return { name: 'explore', query: to.query };
      return true;
    },
  },
  { path: '/explore', name: 'explore', component: ExploreView, meta: { title: '基准库', description: '浏览社区共建的 AI 评测基准：固定版本、公开规则、多维评价。' } },
  { path: '/updates', name: 'updates', component: () => import('@/views/UpdatesView.vue'), meta: { title: '更新公告' } },
  { path: '/updates/:version', name: 'update-detail', component: () => import('@/views/UpdatesView.vue'), meta: { title: '更新公告' } },
  { path: '/agent', name: 'agent-guide', component: () => import('@/views/AgentGuideView.vue'), meta: { title: 'Agent 接入' } },
  { path: '/agent/authorize', name: 'agent-authorize', component: () => import('@/views/AgentAuthorizeView.vue'), meta: { title: 'Agent 授权', requiresAuth: true } },
  { path: '/me/agents', name: 'me-agents', component: () => import('@/views/me/AgentGrantsView.vue'), meta: { title: 'Agent 授权管理', requiresAuth: true } },
  { path: '/b/:slug', name: 'benchmark-detail', component: BenchmarkDetailView, meta: { title: '基准详情' } },
  { path: '/b/:slug/v/:number', name: 'benchmark-version', component: BenchmarkDetailView, meta: { title: '指定版本' } },
  { path: '/collections', name: 'collections', redirect: (to) => ({ path: '/suites', query: to.query, hash: to.hash }) },
  { path: '/collections/:id', name: 'collection-detail', component: CollectionDetailView, meta: { title: '基准集' } },
  { path: '/models', name: 'models', component: ModelsView, meta: { title: '模型目录', description: '已登记模型的公开档案与评测足迹。' } },
  { path: '/models/:id', name: 'model-detail', component: () => import('@/views/ModelDetailView.vue'), meta: { title: '模型档案' } },
  { path: '/harnesses', name: 'harnesses', component: HarnessesView, meta: { title: '运行配置', description: '平台登记的运行配置（harness）目录。' } },
  { path: '/rankings', name: 'rankings', component: () => import('@/views/RankingsView.vue'), meta: { title: '全站排行榜', description: '全站模型实时总榜：达到样本线的基准自动收录，覆盖、样本与分数来源公开可查。' } },
  { path: '/new/suite', name: 'new-suite', component: () => import('@/views/authoring/SuiteEditView.vue'), meta: { title: '创建基准集', requiresAuth: true } },
  { path: '/suites/:id/edit', name: 'suite-edit', component: () => import('@/views/authoring/SuiteEditView.vue'), meta: { title: '编辑基准集', requiresAuth: true } },
  { path: '/me/suites', name: 'me-suites', component: () => import('@/views/me/MySuitesView.vue'), meta: { title: '我的基准集', requiresAuth: true } },
  { path: '/admin/rankings', name: 'admin-rankings', component: () => import('@/views/admin/AdminRankingsView.vue'), meta: { title: '总榜管理', requiresAdmin: true } },
  { path: '/admin/suite-reviews', name: 'admin-suite-reviews', component: () => import('@/views/admin/AdminSuiteReviewsView.vue'), meta: { title: '基准集管理', requiresAdmin: true } },
  { path: '/suites', name: 'suites', component: SuitesView, meta: { title: '基准集', description: '按主题整理测试，查看成员题目与综合排行榜。' } },
  { path: '/suites/:id', name: 'suite-detail', component: SuiteDetailView, meta: { title: '排行榜' } },
  { path: '/submissions/:id', name: 'submission-detail', component: SubmissionDetailView, meta: { title: '作品 · 详情' } },
  { path: '/versions/:id/pairs', name: 'pairs', component: PairVoteView, meta: { title: '匿名对比', requiresAuth: true } },
  { path: '/compare/quick', name: 'quick-comparison', component: () => import('@/views/QuickComparisonView.vue'), meta: { title: '参加匿名对比', requiresAuth: true, noindex: true } },
  { path: '/versions/:id/compare', name: 'compare', component: CompareView, meta: { title: '作品对比' } },
  { path: '/login', name: 'login', component: LoginView, meta: { title: '登录', description: '登录 OpenBenchHub：收藏基准、提交作品并参与评测。', noindex: true } },
  { path: '/register', name: 'register', component: RegisterView, meta: { title: '注册', description: '注册 OpenBenchHub 账号，无需邮箱。', noindex: true } },
  { path: '/reset-password', name: 'reset-password', component: () => import('@/views/ResetPasswordView.vue'), meta: { title: '找回密码', noindex: true } },
  { path: '/account/email-confirm', name: 'email-confirm', component: () => import('@/views/EmailConfirmView.vue'), meta: { title: '确认邮箱', noindex: true } },

  /* ---- 用户（需登录） ---- */
  { path: '/me', name: 'me', component: MeView, meta: { title: '个人中心', requiresAuth: true } },
  { path: '/me/versions', name: 'me-versions', component: MyVersionsView, meta: { title: '我的基准', requiresAuth: true } },
  { path: '/me/submissions', name: 'me-submissions', component: MySubmissionsView, meta: { title: '我的作品', requiresAuth: true } },
  { path: '/me/bookmarks', name: 'me-bookmarks', component: BookmarksView, meta: { title: '我的收藏', requiresAuth: true } },
  { path: '/me/collections', name: 'me-collections', redirect: (to) => ({ path: '/me/suites', query: to.query, hash: to.hash }), meta: { requiresAuth: true } },
  { path: '/me/jobs', name: 'me-jobs', component: JobsView, meta: { title: '执行任务', requiresAuth: true } },
  { path: '/me/review-assignments', name: 'me-review-assignments', component: ReviewWorkbenchView, meta: { title: '评审工作台', requiresAuth: true } },
  { path: '/me/controlled-runs', name: 'me-controlled-runs', component: ControlledRunsView, meta: { title: '平台运行', requiresAuth: true } },
  { path: '/me/reports', name: 'me-reports', component: ReportsView, meta: { title: '我的举报', requiresAuth: true } },
  { path: '/me/notifications', name: 'me-notifications', component: () => import('@/views/me/NotificationsView.vue'), meta: { title: '通知', requiresAuth: true } },
  { path: '/me/storage', name: 'me-storage', component: () => import('@/views/me/StorageView.vue'), meta: { title: '存储管理', requiresAuth: true } },
  { path: '/me/email', name: 'me-email', component: () => import('@/views/me/EmailSettingsView.vue'), meta: { title: '邮箱设置', requiresAuth: true } },
  { path: '/new/benchmark', name: 'new-benchmark', component: BenchmarkCreateView, meta: { title: '新建基准', requiresAuth: true } },
  { path: '/versions/:id/edit', name: 'version-edit', component: VersionEditView, meta: { title: '修订草稿', requiresAuth: true } },
  { path: '/versions/:id/submit', name: 'version-submit', component: SubmitView, meta: { title: '提交作品', requiresAuth: true } },

  /* ---- 管理（需 ADMIN） ---- */
  { path: '/admin', name: 'admin', component: AdminHomeView, meta: { title: '管理后台', requiresAdmin: true } },
  { path: '/admin/reviews', name: 'admin-reviews', component: AdminReviewsView, meta: { title: '管理后台 · 待审', requiresAdmin: true } },
  { path: '/admin/submissions', name: 'admin-submissions', component: () => import('@/views/admin/AdminContentView.vue'), props: { kind: 'submissions' }, meta: { title: '管理后台 · 作品管理', requiresAdmin: true } },
  { path: '/admin/collections', name: 'admin-collections', redirect: (to) => ({ path: '/admin/suite-reviews', query: { ...to.query, status: to.query.status ?? 'ALL' } }), meta: { requiresAdmin: true } },
  { path: '/admin/reports', name: 'admin-reports', component: AdminReportsView, meta: { title: '管理后台 · 举报', requiresAdmin: true } },
  { path: '/admin/security', name: 'admin-security', component: AdminSecurityView, meta: { title: '管理后台 · 安全', requiresAdmin: true } },
  { path: '/admin/users', name: 'admin-users', component: AdminUsersView, meta: { title: '管理后台 · 账户', requiresAdmin: true } },
  { path: '/admin/review-assignments', name: 'admin-review-assignments', component: AdminAssignmentsView, meta: { title: '管理后台 · 评审分配', requiresAdmin: true } },
  { path: '/admin/models', name: 'admin-models', component: AdminModelsView, meta: { title: '管理后台 · 模型', requiresAdmin: true } },
  { path: '/admin/model-identities', name: 'admin-model-identities', component: () => import('@/views/admin/AdminModelIdentitiesView.vue'), meta: { title: '管理后台 · 模型身份', requiresAdmin: true } },
  { path: '/admin/harnesses', name: 'admin-harnesses', component: AdminHarnessesView, meta: { title: '管理后台 · 运行配置', requiresAdmin: true } },
  { path: '/admin/suites', name: 'admin-suites', redirect: { path: '/admin/suite-reviews', query: { status: 'ALL' } }, meta: { requiresAdmin: true } },
  { path: '/admin/workers', name: 'admin-workers', component: AdminWorkersView, meta: { title: '管理后台 · 执行节点', requiresAdmin: true } },
  { path: '/admin/audit', name: 'admin-audit', component: AdminAuditView, meta: { title: '管理后台 · 审计', requiresAdmin: true } },
  { path: '/admin/controlled-runs', name: 'admin-controlled-runs', component: AdminControlledRunsView, meta: { title: '管理后台 · 平台运行', requiresAdmin: true } },

  { path: '/403', name: 'forbidden', component: ForbiddenView, meta: { title: '无权访问' } },
  { path: '/:pathMatch(.*)*', name: 'not-found', component: PlaceholderView, meta: { title: '内容不存在' } },
];

export const router = createRouter({
  history: createWebHistory(),
  routes,
  scrollBehavior: (to, _from, savedPosition) => {
    if (to.hash) return { el: to.hash, behavior: 'smooth' };
    if (savedPosition) return savedPosition;
    return { top: 0 };
  },
});

router.beforeEach(async (to) => {
  const auth = useAuthStore();
  // 等待启动会话恢复完成再判断登录态，避免刷新后误跳登录页
  await auth.restore();
  if (to.meta.requiresAdmin && auth.isAuthenticated && !auth.isAdmin) {
    return { name: 'forbidden' };
  }
  if ((to.meta.requiresAuth || to.meta.requiresAdmin) && !auth.isAuthenticated) {
    // 保护重定向目标：仅接受站内相对路径，防开放重定向
    const target = to.fullPath;
    const safe = target.startsWith('/') && !target.startsWith('//') && !target.includes('\\') ? target : '/me';
    return { name: 'login', query: { redirect: safe } };
  }
  return true;
});

router.afterEach((to) => {
  applyRouteHead(to.meta, to.path);
});
