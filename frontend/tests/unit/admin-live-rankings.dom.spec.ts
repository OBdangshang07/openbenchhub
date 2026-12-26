// @vitest-environment jsdom
// 总榜管理：自动收录池、排除 / 恢复（必须填写理由）、权限提示。所有基准均为带 fixture 标记的测试夹具；
// 网络层在测试中被替换，不会写入任何真实数据。
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { mount, flushPromises } from '@vue/test-utils';
import { createMemoryHistory, createRouter } from 'vue-router';
import { createPinia } from 'pinia';
import AdminRankingsView from '@/views/admin/AdminRankingsView.vue';
import { ApiError } from '@/lib/client';
import type { LivePoolState } from '@/lib/api/liveRankings';

const livePoolMock = vi.fn();
const setLiveExclusionMock = vi.fn();
vi.mock('@/lib/api/liveRankings', () => ({
  livePool: (q: unknown) => livePoolMock(q),
  setLiveExclusion: (id: string, body: unknown) => setLiveExclusionMock(id, body),
}));

const pool = (): LivePoolState[] => [
  { benchmarkId: 'fx-bench-fe', versionId: 'fx-fe', slug: 'fixture-fe', number: '1.0.0', title: '夹具·前端基准', category: 'FRONTEND', state: 'QUALIFIED', qualifiedModels: 2, artifacts: 6, participants: 4, comparisons: 9, excluded: false },
  { benchmarkId: 'fx-bench-math', versionId: 'fx-math', slug: 'fixture-math', number: '1.0.0', title: '夹具·数学基准', category: 'MATH', state: 'WAITING_SAMPLES', qualifiedModels: 0, artifacts: 1, participants: 1, comparisons: 0, excluded: false },
  { benchmarkId: 'fx-bench-w', versionId: null, slug: 'fixture-writing', number: null, title: '夹具·写作基准', category: 'WRITING', state: 'EXCLUDED', qualifiedModels: 0, artifacts: 3, participants: 2, excluded: true, moderationReason: '夹具理由：题面泄露', updatedAt: '2026-10-05T10:00:00Z' },
];

let wrapper: ReturnType<typeof mount> | undefined;
async function start() {
  const router = createRouter({ history: createMemoryHistory(), routes: [
    { path: '/admin/rankings', name: 'admin-rankings', component: AdminRankingsView },
    { path: '/rankings', name: 'rankings', component: { template: '<div />' } },
    { path: '/:rest(.*)*', component: { template: '<div />' } },
  ] });
  await router.push('/admin/rankings'); await router.isReady();
  wrapper = mount(AdminRankingsView, { attachTo: document.body, global: {
    plugins: [createPinia(), router],
    stubs: { teleport: true, AdminLayout: { template: '<div><slot /></div>' }, AdminHistoricalBatches: { template: '<div data-test="history">历史批次存根</div>' } },
  } });
  await flushPromises();
  return wrapper;
}
const w = () => wrapper!;
const btn = (label: string) => w().findAll('button').find((b) => b.text().trim().startsWith(label))!;
const rowOf = (title: string) => w().findAll('tbody tr').find((r) => r.text().includes(title))!;

beforeEach(() => {
  livePoolMock.mockReset(); setLiveExclusionMock.mockReset();
  livePoolMock.mockImplementation(async () => pool());
});
afterEach(() => { wrapper?.unmount(); wrapper = undefined; });

describe('总榜管理：自动收录池', () => {
  it('按口径读取；显示状态、排除理由与计数；RULE_SCORE 不发送对比来源', async () => {
    await start();
    expect(livePoolMock).toHaveBeenCalledWith({ track: 'COMMUNITY', metric: 'PREFERENCE', source: 'ALL' });
    expect(btn('已收录').text()).toContain('1');
    expect(btn('已排除').text()).toContain('1');
    expect(rowOf('夹具·写作基准').text()).toContain('理由：夹具理由：题面泄露');
    expect(rowOf('夹具·写作基准').text()).toContain('暂无可采用版本');
    expect(rowOf('夹具·写作基准').find('button').text()).toBe('恢复');
    expect(rowOf('夹具·前端基准').find('a').attributes('href')).toBe('/b/fixture-fe/v/1.0.0');
    await btn('等待样本').trigger('click');
    expect(w().findAll('tbody tr')).toHaveLength(1);
    expect(w().find('tbody').text()).toContain('夹具·数学基准');
    const metric = w().find('[role="radiogroup"][aria-label="计分口径"]').findAll('[role="radio"]').find((b) => b.text().includes('规则计分'))!;
    await metric.trigger('click');
    await flushPromises();
    expect(livePoolMock).toHaveBeenLastCalledWith({ track: 'COMMUNITY', metric: 'RULE_SCORE', source: 'ALL' });
    expect(w().find('[role="radiogroup"][aria-label="对比来源"]').exists()).toBe(false);
  });

  it('排除必须填写理由；提交整基准排除并重新读取', async () => {
    await start();
    await rowOf('夹具·前端基准').find('button').trigger('click');
    const dialog = w().find('[role="dialog"]');
    expect(dialog.text()).toContain('排除作用于整个基准（含其后续版本）');
    expect(dialog.text()).toContain('不会被删除或改写');
    await w().find('form#exclusion-form').trigger('submit');
    expect(setLiveExclusionMock).not.toHaveBeenCalled();
    expect(w().find('textarea').attributes('aria-invalid')).toBe('true');
    expect(w().text()).toContain('请填写理由');
    await w().find('textarea').setValue('   ');
    await w().find('form#exclusion-form').trigger('submit');
    expect(setLiveExclusionMock).not.toHaveBeenCalled();
    setLiveExclusionMock.mockResolvedValue({});
    const after = pool(); after[0] = { ...after[0], state: 'EXCLUDED', excluded: true, moderationReason: '夹具：重复基准' };
    livePoolMock.mockImplementation(async () => after);
    await w().find('textarea').setValue('  夹具：重复基准  ');
    await w().find('form#exclusion-form').trigger('submit');
    await flushPromises();
    expect(setLiveExclusionMock).toHaveBeenCalledWith('fx-bench-fe', { excluded: true, reason: '夹具：重复基准' });
    expect(w().find('[role="dialog"]').exists()).toBe(false);
    expect(w().find('[role="status"]').text()).toContain('已排除「夹具·前端基准」');
    expect(livePoolMock).toHaveBeenCalledTimes(2);
    expect(rowOf('夹具·前端基准').text()).toContain('理由：夹具：重复基准');
    expect(rowOf('夹具·前端基准').find('button').text()).toBe('恢复');
  });

  it('恢复同样需要理由；服务端字段错误与权限错误留在对话框中', async () => {
    await start();
    await rowOf('夹具·写作基准').find('button').trigger('click');
    expect(w().find('[role="dialog"]').text()).toContain('恢复基准');
    setLiveExclusionMock.mockRejectedValueOnce(new ApiError(400, 'VALIDATION', 'bad', undefined, { reason: '理由过于简短' }));
    await w().find('textarea').setValue('夹具恢复');
    await w().find('form#exclusion-form').trigger('submit');
    await flushPromises();
    expect(setLiveExclusionMock).toHaveBeenCalledWith('fx-bench-w', { excluded: false, reason: '夹具恢复' });
    expect(w().text()).toContain('理由过于简短');
    setLiveExclusionMock.mockRejectedValueOnce(new ApiError(403, 'FORBIDDEN', 'no'));
    await w().find('form#exclusion-form').trigger('submit');
    await flushPromises();
    expect(w().find('[role="dialog"]').exists()).toBe(true);
    expect(w().text()).toContain('需要管理员权限才能排除或恢复基准');
    expect(livePoolMock).toHaveBeenCalledTimes(1);
  });

  it('403 显示权限提示，不渲染收录池；历史批次折叠，展开才加载', async () => {
    livePoolMock.mockRejectedValueOnce(new ApiError(403, 'FORBIDDEN', 'no'));
    await start();
    expect(w().text()).toContain('需要管理员权限');
    expect(w().find('table').exists()).toBe(false);
    expect(w().find('[data-test="history"]').exists()).toBe(false);
    const details = w().find('details.hist-fold');
    (details.element as HTMLDetailsElement).open = true;
    await details.trigger('toggle');
    expect(w().find('[data-test="history"]').exists()).toBe(true);
  });
});
