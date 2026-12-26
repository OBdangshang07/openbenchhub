/** 全站导航模型：主导航、创作入口、个人中心分组。页头、抽屉、底栏与工作台共用。 */

export interface NavEntry { no: string; label: string; to: string; match: (path: string) => boolean }

export const PRIMARY_NAV: readonly NavEntry[] = [
  { no: '01', label: '首页', to: '/', match: (p) => p === '/' },
  { no: '02', label: '基准库', to: '/explore', match: (p) => p.startsWith('/explore') || p.startsWith('/b/') || p.startsWith('/submissions/') || /^\/versions\/[^/]+\/(pairs|compare)/.test(p) },
  { no: '03', label: '排行榜', to: '/rankings', match: (p) => p.startsWith('/rankings') },
  { no: '04', label: '基准集', to: '/suites', match: (p) => p.startsWith('/suites') || p.startsWith('/collections') || p === '/new/suite' },
  { no: '05', label: '模型目录', to: '/models', match: (p) => p.startsWith('/models') || p.startsWith('/harnesses') },
  { no: '06', label: 'Agent 接入', to: '/agent', match: (p) => p === '/agent' || p.startsWith('/agent/') },
];

export function activePrimary(path: string): NavEntry | undefined {
  return PRIMARY_NAV.find((n) => n.match(path));
}

export interface CreateEntry { label: string; to: string; hint: string }
export const CREATE_NAV: readonly CreateEntry[] = [
  { label: '新建基准', to: '/new/benchmark', hint: '填写题目与评分规则，送审后发布' },
  { label: '创建基准集', to: '/new/suite', hint: '组合多项测试，形成独立排行榜' },
  { label: '让 Agent 创建', to: '/agent#author', hint: '复制指令，由 Agent 整理并上传' },
];

export interface WorkspaceLink { label: string; to: string; badge?: 'unread' }
export interface WorkspaceGroup { label: string; links: WorkspaceLink[] }

export const WORKSPACE_NAV: readonly WorkspaceGroup[] = [
  {
    label: '概览',
    links: [
      { label: '个人中心', to: '/me' },
      { label: '通知', to: '/me/notifications', badge: 'unread' },
    ],
  },
  {
    label: '我的内容',
    links: [
      { label: '我的基准', to: '/me/versions' },
      { label: '我的作品', to: '/me/submissions' },
      { label: '我的基准集', to: '/me/suites' },
      { label: '我的收藏', to: '/me/bookmarks' },
    ],
  },
  {
    label: '评测与运行',
    links: [
      { label: '执行任务', to: '/me/jobs' },
      { label: '平台运行', to: '/me/controlled-runs' },
      { label: '评审任务', to: '/me/review-assignments' },
    ],
  },
  {
    label: '账户与接入',
    links: [
      { label: 'Agent 授权', to: '/me/agents' },
      { label: '存储管理', to: '/me/storage' },
      { label: '邮箱设置', to: '/me/email' },
      { label: '我的举报', to: '/me/reports' },
    ],
  },
];

/** 工作台路由：/me 及其子路径。 */
export function isWorkspacePath(path: string): boolean {
  return path === '/me' || path.startsWith('/me/');
}

/** 当前路径在工作台导航中的匹配项（最长前缀）。 */
export function activeWorkspace(path: string): string | undefined {
  const all = WORKSPACE_NAV.flatMap((g) => g.links.map((l) => l.to));
  return all.filter((to) => path === to || (to !== '/me' && path.startsWith(`${to}/`))).sort((a, b) => b.length - a.length)[0];
}
