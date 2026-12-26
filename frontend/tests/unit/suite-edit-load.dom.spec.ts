// @vitest-environment jsdom
/**
 * 基准集编辑页的读取状态：
 * - 草稿成员版本读取失败时显示可重试的错误版面，而不是把草稿说成「不可编辑」；重试成功后出现表单与相对权重账条。
 * - 已发布版本进入编辑页时才提示「不可编辑」。
 */
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils';
import { createPinia, setActivePinia } from 'pinia';
import { createMemoryHistory, createRouter } from 'vue-router';
import { ApiError } from '@/lib/client';
import SuiteEditView from '@/views/authoring/SuiteEditView.vue';

const suite = (status: string) => ({
  id: 's1', slug: 'qa-suite', title: '测试基准集', number: '1.0.0', status, revision: 2,
  definition: { minimumRuns: 3, members: [{ versionId: 'v1', weight: 3 }, { versionId: 'v2', weight: 2 }] },
});
const getSuiteMock = vi.fn();
const getVersionMock = vi.fn();
vi.mock('@/lib/api/suites', () => ({
  getSuite: (id: string) => getSuiteMock(id),
  createSuite: vi.fn(),
  updateSuite: vi.fn(),
  requestSuiteReview: vi.fn(),
}));
vi.mock('@/lib/api/versions', () => ({ getVersion: (id: string) => getVersionMock(id) }));
vi.mock('@/components/BenchmarkPicker.vue', () => ({ default: { name: 'BenchmarkPicker', template: '<div class="picker-stub" />' } }));

let wrapper: VueWrapper | undefined;
async function mountAt(path: string) {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/suites/:id/edit', component: SuiteEditView },
      { path: '/me/suites', component: { template: '<div />' } },
      { path: '/agent', component: { template: '<div />' } },
      { path: '/b/:slug/v/:number', component: { template: '<div />' } },
    ],
  });
  await router.push(path);
  wrapper = mount(SuiteEditView, { global: { plugins: [router] }, attachTo: document.body });
  await flushPromises();
  return wrapper;
}

beforeEach(() => {
  setActivePinia(createPinia());
  localStorage.clear();
  getSuiteMock.mockReset();
  getVersionMock.mockReset();
});
afterEach(() => { wrapper?.unmount(); wrapper = undefined; document.body.innerHTML = ''; });

describe('SuiteEditView 读取状态', () => {
  it('成员版本读取失败：显示可重试的错误版面，不提示「不可编辑」；重试后恢复表单', async () => {
    getSuiteMock.mockResolvedValue(suite('DRAFT'));
    getVersionMock.mockRejectedValue(new ApiError(500, 'HTTP_500', 'Internal Server Error'));
    const w = await mountAt('/suites/s1/edit');
    expect(w.text()).toContain('基准集读取失败');
    expect(w.text()).not.toContain('不可编辑');
    expect(w.find('form').exists()).toBe(false);

    getVersionMock.mockImplementation(async (id: string) => ({ id, slug: `b-${id}`, number: '1.0.0', benchmarkId: `bm-${id}`, spec: { title: `测试 ${id}` } }));
    const retry = w.findAll('button').find((b) => b.text().includes('再试一次'));
    expect(retry).toBeTruthy();
    await retry!.trigger('click');
    await flushPromises();
    expect(w.find('form').exists()).toBe(true);
    expect(w.text()).not.toContain('基准集读取失败');
    expect(w.findAll('[role="slider"]')).toHaveLength(1);
    expect(w.text()).toContain('60%');
  });

  it('基准集不存在：使用「内容不存在」措辞并提供返回入口', async () => {
    getSuiteMock.mockRejectedValue(new ApiError(404, 'NOT_FOUND', 'Resource not found'));
    const w = await mountAt('/suites/missing/edit');
    expect(w.text()).toContain('内容不存在');
    expect(w.text()).not.toContain('Resource not found');
    expect(w.find('a[href="/me/suites"]').exists()).toBe(true);
  });

  it('已发布版本：表单只读并提示从已发布版本创建新版本', async () => {
    getSuiteMock.mockResolvedValue(suite('PUBLISHED'));
    getVersionMock.mockImplementation(async (id: string) => ({ id, slug: `b-${id}`, number: '1.0.0', benchmarkId: `bm-${id}`, spec: { title: `测试 ${id}` } }));
    const w = await mountAt('/suites/s1/edit');
    expect(w.text()).toContain('当前基准集不可编辑');
    expect(w.find('fieldset').attributes('disabled')).toBeDefined();
  });
});
