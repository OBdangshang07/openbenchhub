// @vitest-environment jsdom
import { afterEach, expect, it, vi } from 'vitest';
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils';
import { createPinia, setActivePinia } from 'pinia';
import { createMemoryHistory, createRouter } from 'vue-router';
import BenchmarkDetailView from '@/views/BenchmarkDetailView.vue';
import { useAuthStore } from '@/stores/auth';

const historyMock = vi.fn(); const versionMock = vi.fn(); const discussionsMock = vi.fn();
vi.mock('@/lib/api/benchmarks', () => ({ versionHistory: (...args: unknown[]) => historyMock(...args) }));
vi.mock('@/lib/api/versions', () => ({ getVersion: (...args: unknown[]) => versionMock(...args) }));
vi.mock('@/lib/api/discussions', () => ({ listDiscussions: (...args: unknown[]) => discussionsMock(...args), postDiscussion: vi.fn(), deleteDiscussion: vi.fn() }));
vi.mock('@/lib/api/submissions', () => ({ listSubmissions: vi.fn(async () => ({ items: [], page: 0, totalElements: 0, totalPages: 0 })) }));
vi.mock('@/lib/api/statistics', () => ({ getStatistics: vi.fn(async () => ({ artifacts: [] })) }));
vi.mock('@/lib/api/pairs', () => ({ getComparisonStatus: vi.fn(async () => ({ supported: false })) }));
vi.mock('@/lib/api/bookmarks', () => ({ listBookmarks: vi.fn(async () => []), bookmark: vi.fn(), unbookmark: vi.fn() }));
let wrapper: VueWrapper | undefined;
afterEach(() => { wrapper?.unmount(); wrapper = undefined; });

it('实际详情页切换讨论/题目页签保留输入，不重新请求基准；相同账号信息刷新也不清输入', async () => {
  const v = { id: 'version-1', slug: 'demo', number: '1.0.0', status: 'PUBLISHED', publishedAt: '2026-10-05T08:00:00Z', uploaderDisplayName: '基准作者',
    spec: { title: '基准讨论测试', summary: '', prompt: '测试任务', category: 'WRITING', kind: 'HOSTED', evaluation: { mode: 'HUMAN_RUBRIC', criteria: [] }, permissions: {}, limits: {}, output: { kind: 'TEXT' } } };
  historyMock.mockReset().mockResolvedValue([v]); versionMock.mockReset().mockResolvedValue(v);
  discussionsMock.mockReset().mockResolvedValue({ items: [], page: 0, totalElements: 0, totalPages: 0 });
  const pinia = createPinia(); setActivePinia(pinia); const auth = useAuthStore();
  auth.user = { id: 'same-user', login: 'account-id', displayName: '当前显示名', role: 'USER' };
  const router = createRouter({ history: createMemoryHistory(), routes: [
    { path: '/b/:slug', name: 'benchmark-detail', component: BenchmarkDetailView },
    { path: '/b/:slug/v/:number', name: 'benchmark-version', component: BenchmarkDetailView },
    { path: '/login', name: 'login', component: { template: '<div />' } },
    { path: '/agent', component: { template: '<div />' } },
    /* 详情页现以真实链接指向这些页面（基准库、提交作品、作品详情、匿名对比、举报） */
    { path: '/explore', name: 'explore', component: { template: '<div />' } },
    { path: '/versions/:id/submit', name: 'version-submit', component: { template: '<div />' } },
    { path: '/versions/:id/pairs', name: 'pairs', component: { template: '<div />' } },
    { path: '/submissions/:id', name: 'submission-detail', component: { template: '<div />' } },
    { path: '/me/reports', component: { template: '<div />' } },
  ] });
  await router.push('/b/demo?tab=discussion'); await router.isReady();
  wrapper = mount(BenchmarkDetailView, { global: { plugins: [pinia, router], stubs: { teleport: true } } }); await flushPromises();
  await wrapper.get('#benchmark-discussion-body').setValue('不要丢掉的评论');
  await router.replace('/b/demo?tab=spec'); await flushPromises();
  await router.replace('/b/demo?tab=discussion'); await flushPromises();
  expect((wrapper.get('#benchmark-discussion-body').element as HTMLTextAreaElement).value).toBe('不要丢掉的评论');
  expect(historyMock).toHaveBeenCalledTimes(1); expect(versionMock).toHaveBeenCalledTimes(1); expect(discussionsMock).toHaveBeenCalledTimes(1);
  auth.user = { ...auth.user!, displayName: '同一账号的新显示名' }; await flushPromises();
  expect((wrapper.get('#benchmark-discussion-body').element as HTMLTextAreaElement).value).toBe('不要丢掉的评论');
});
