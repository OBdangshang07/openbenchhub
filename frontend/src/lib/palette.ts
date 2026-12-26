/**
 * 全站搜索面板（命令面板）的共享状态与纯逻辑。
 * 页面跳转项是静态索引；基准与模型结果由面板组件调用现有列表接口取得。
 */
import { ref } from 'vue';

export const paletteOpen = ref(false);
/** 打开面板时预填的检索词（例如从页头搜索框带入）。 */
export const paletteSeed = ref('');

export function openPalette(seed = ''): void {
  paletteSeed.value = seed;
  paletteOpen.value = true;
}
export function closePalette(): void {
  paletteOpen.value = false;
}

export type Audience = 'all' | 'guest' | 'user' | 'admin';

export interface PageEntry {
  label: string;
  to: string;
  /** 额外检索词（英文、同义词） */
  keywords: string;
  group: string;
  audience: Audience;
}

export const PAGE_INDEX: readonly PageEntry[] = [
  { label: '首页', to: '/', keywords: 'home index 开卷', group: '浏览', audience: 'all' },
  { label: '基准库', to: '/explore', keywords: 'explore catalog benchmarks 馆藏 目录', group: '浏览', audience: 'all' },
  { label: '全站排行榜', to: '/rankings', keywords: 'rankings leaderboard 总榜 排名', group: '浏览', audience: 'all' },
  { label: '基准集', to: '/suites', keywords: 'suites collections 测试集 专题 合集 榜单', group: '浏览', audience: 'all' },
  { label: '模型目录', to: '/models', keywords: 'models 模型档案', group: '浏览', audience: 'all' },
  { label: '运行配置', to: '/harnesses', keywords: 'harness 驾具', group: '浏览', audience: 'all' },
  { label: 'Agent 接入', to: '/agent', keywords: 'agent cli 指令 接入', group: '浏览', audience: 'all' },
  { label: '新建基准', to: '/new/benchmark', keywords: 'new create benchmark 创建 上传', group: '创作', audience: 'all' },
  { label: '创建基准集', to: '/new/suite', keywords: 'new suite 新建', group: '创作', audience: 'all' },
  { label: '个人中心', to: '/me', keywords: 'me account 账户 设置 密码', group: '我的', audience: 'user' },
  { label: '我的基准', to: '/me/versions', keywords: 'versions drafts 草稿', group: '我的', audience: 'user' },
  { label: '我的作品', to: '/me/submissions', keywords: 'submissions works 提交', group: '我的', audience: 'user' },
  { label: '我的基准集', to: '/me/suites', keywords: 'suites collections 我的合集', group: '我的', audience: 'user' },
  { label: '我的收藏', to: '/me/bookmarks', keywords: 'bookmarks 收藏', group: '我的', audience: 'user' },
  { label: '通知', to: '/me/notifications', keywords: 'notifications 消息', group: '我的', audience: 'user' },
  { label: '执行任务', to: '/me/jobs', keywords: 'jobs 判题 队列', group: '我的', audience: 'user' },
  { label: '平台运行', to: '/me/controlled-runs', keywords: 'controlled runs', group: '我的', audience: 'user' },
  { label: '评审任务', to: '/me/review-assignments', keywords: 'review 评审 工作台', group: '我的', audience: 'user' },
  { label: '我的举报', to: '/me/reports', keywords: 'reports 举报', group: '我的', audience: 'user' },
  { label: 'Agent 授权管理', to: '/me/agents', keywords: 'agent grants 授权', group: '我的', audience: 'user' },
  { label: '存储管理', to: '/me/storage', keywords: 'storage assets 资源', group: '我的', audience: 'user' },
  { label: '邮箱设置', to: '/me/email', keywords: 'email 邮箱', group: '我的', audience: 'user' },
  { label: '管理后台', to: '/admin', keywords: 'admin 管理', group: '管理', audience: 'admin' },
  { label: '登录', to: '/login', keywords: 'login sign in', group: '账户', audience: 'guest' },
  { label: '注册', to: '/register', keywords: 'register sign up', group: '账户', audience: 'guest' },
];

export function visibleTo(entry: PageEntry, auth: { authenticated: boolean; admin: boolean }): boolean {
  switch (entry.audience) {
    case 'guest': return !auth.authenticated;
    case 'user': return auth.authenticated;
    case 'admin': return auth.admin;
    default: return true;
  }
}

/**
 * 页面跳转项检索：名称前缀 > 名称包含 > 检索词包含。空查询返回空数组（面板此时展示常用入口）。
 */
export function matchPages(query: string, entries: readonly PageEntry[], limit = 6): PageEntry[] {
  const q = query.trim().toLowerCase();
  if (!q) return [];
  const scored: { e: PageEntry; s: number; i: number }[] = [];
  entries.forEach((e, i) => {
    const label = e.label.toLowerCase();
    const s = label.startsWith(q) ? 3 : label.includes(q) ? 2 : e.keywords.toLowerCase().includes(q) ? 1 : 0;
    if (s > 0) scored.push({ e, s, i });
  });
  return scored.sort((a, b) => b.s - a.s || a.i - b.i).slice(0, limit).map((x) => x.e);
}

/** 循环移动高亮项；列表为空时返回 -1。 */
export function moveIndex(current: number, delta: number, length: number): number {
  if (length <= 0) return -1;
  if (current < 0) return delta > 0 ? 0 : length - 1;
  return (current + delta + length) % length;
}

/** 键盘事件是否应打开面板：Ctrl/⌘+K 任意处；「/」仅在非输入控件时。 */
export function isPaletteShortcut(e: Pick<KeyboardEvent, 'key' | 'ctrlKey' | 'metaKey' | 'altKey'>, target: EventTarget | null): boolean {
  if ((e.ctrlKey || e.metaKey) && !e.altKey && (e.key === 'k' || e.key === 'K')) return true;
  if (e.key !== '/' || e.ctrlKey || e.metaKey || e.altKey) return false;
  const el = target as HTMLElement | null;
  if (!el || typeof el.closest !== 'function') return true;
  return !el.closest('input, textarea, select, [contenteditable=""], [contenteditable="true"]');
}
