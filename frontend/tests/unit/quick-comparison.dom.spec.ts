// @vitest-environment jsdom
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { flushPromises, mount } from '@vue/test-utils';
import { createPinia, setActivePinia } from 'pinia';
import { createMemoryHistory, createRouter } from 'vue-router';
import { ApiError } from '@/lib/client';
import { useAuthStore } from '@/stores/auth';
import QuickComparisonView from '@/views/QuickComparisonView.vue';
import { rememberQuickRound, takeQuickRound } from '@/lib/quick-comparison';
import type { RoundView } from '@/lib/types';

const quick = vi.hoisted(() => vi.fn());
vi.mock('@/lib/api/pairs', () => ({ quickStartComparison: quick }));
const ID = '11111111-1111-4111-8111-111111111111';
const ROUND: RoundView = { id: 'r1', versionId: ID, mode: 'ANONYMOUS', status: 'ACTIVE', maxPairs: 5,
  completedPairs: 0, issuedPairs: 1, canContinue: false, results: [], pair: { id: 'p1', versionId: ID,
    left: { textContent: 'Synthetic A', downloadableFileOnly: false }, right: { textContent: 'Synthetic B', downloadableFileOnly: false }, rankingEligible: false } };

async function setup(path = '/compare/quick') {
  const router = createRouter({ history: createMemoryHistory(), routes: [
    { path: '/compare/quick', component: QuickComparisonView },
    { path: '/versions/:id/pairs', name: 'pairs', component: { template: '<div />' } },
    { path: '/login', name: 'login', component: { template: '<div />' } },
    { path: '/explore', component: { template: '<div />' } },
    { path: '/', component: { template: '<div />' } },
  ] });
  await router.push(path);
  const wrapper = mount(QuickComparisonView, { global: { plugins: [router] } });
  await flushPromises(); return { router, wrapper };
}

beforeEach(() => {
  setActivePinia(createPinia()); quick.mockReset();
  useAuthStore().user = { id: 'u1', login: 'u1', role: 'USER' };
  takeQuickRound('', '', -1);
});
afterEach(() => vi.restoreAllMocks());

describe('quick anonymous entry', () => {
  it('allocates once and hands the anonymous round to the actual pair page', async () => {
    quick.mockResolvedValue({ code: 'MATCHED', versionId: ID, round: ROUND });
    const { router, wrapper } = await setup();
    expect(quick).toHaveBeenCalledTimes(1); expect(router.currentRoute.value.fullPath).toBe(`/versions/${ID}/pairs`);
    expect(takeQuickRound(ID, 'u1', useAuthStore().sessionEpoch)).toEqual(ROUND);
    expect(takeQuickRound(ID, 'u1', useAuthStore().sessionEpoch)).toBeNull(); wrapper.unmount();
  });
  it('keeps community an explicit user action and preserves the backend exclusion reason', async () => {
    quick.mockResolvedValue({ code: 'OWN_SUBMISSIONS_EXCLUDED', message: '这 20 份作品均由你上传', communityVersionId: ID });
    const { router, wrapper } = await setup();
    expect(wrapper.text()).toContain('20 份作品均由你上传'); expect(router.currentRoute.value.path).toBe('/compare/quick');
    expect(wrapper.find(`a[href="/versions/${ID}/pairs?mode=COMMUNITY"]`).text()).toBe('参加社区对比');
    expect(quick).toHaveBeenCalledTimes(1); wrapper.unmount();
  });
  it('reports network failure as an error and retries only when requested', async () => {
    quick.mockRejectedValueOnce(new TypeError('Network failed'));
    quick.mockResolvedValueOnce({ code: 'INSUFFICIENT_COMPARABLE_SUBMISSIONS', message: '尚无足够作品' });
    const { wrapper } = await setup(); expect(wrapper.find('[role="alert"]').exists()).toBe(true);
    await wrapper.findAll('button').find(b => b.text() === '重新匹配')!.trigger('click'); await flushPromises();
    expect(wrapper.text()).toContain('尚无足够作品'); expect(wrapper.find('a[href*="mode=COMMUNITY"]').exists()).toBe(false); wrapper.unmount();
  });
  it('an expired login offers a return to this quick entry including the previous version', async () => {
    quick.mockRejectedValue(new ApiError(401, 'UNAUTHENTICATED', '请登录'));
    const { wrapper } = await setup(`/compare/quick?afterVersion=${ID}`);
    expect(quick.mock.calls[0]![0]).toBe(ID);
    const target = wrapper.find('a[href^="/login?"]').attributes('href')!;
    expect(new URL(target, 'https://test.invalid').searchParams.get('redirect')).toBe(`/compare/quick?afterVersion=${ID}`); wrapper.unmount();
  });
  it('late matching must not navigate or hand a round to a different account', async () => {
    let resolve!: (r: unknown) => void;
    quick.mockReturnValue(new Promise(r => { resolve = r; }));
    const { router, wrapper } = await setup();
    useAuthStore().user = { id: 'u2', login: 'u2', role: 'USER' }; useAuthStore().sessionEpoch++;
    resolve({ versionId: ID, round: ROUND }); await flushPromises();
    expect(router.currentRoute.value.path).toBe('/compare/quick'); expect(wrapper.text()).toContain('账号已变化');
    expect(takeQuickRound(ID, 'u2', useAuthStore().sessionEpoch)).toBeNull(); wrapper.unmount();
  });
  it('leaving during matching aborts and discards the response', async () => {
    let resolve!: (r: unknown) => void;
    quick.mockReturnValue(new Promise(r => { resolve = r; }));
    const { router, wrapper } = await setup(); const signal = quick.mock.calls[0]![1] as AbortSignal;
    wrapper.unmount(); const leftAt = router.currentRoute.value.path;
    resolve({ versionId: ID, round: ROUND }); await flushPromises();
    expect(signal.aborted).toBe(true); expect(router.currentRoute.value.path).toBe(leftAt);
    expect(takeQuickRound(ID, 'u1', useAuthStore().sessionEpoch)).toBeNull();
  });
  it('handoff rejects account, session, version, and stale-time mismatches', () => {
    rememberQuickRound(ROUND, 'u1', 1); expect(takeQuickRound(ID, 'u2', 1)).toBeNull();
    rememberQuickRound(ROUND, 'u1', 1); expect(takeQuickRound(ID, 'u1', 2)).toBeNull();
    rememberQuickRound(ROUND, 'u1', 1); expect(takeQuickRound('different', 'u1', 1)).toBeNull();
    rememberQuickRound(ROUND, 'u1', 1); vi.spyOn(Date, 'now').mockReturnValue(Date.now() + 16000);
    expect(takeQuickRound(ID, 'u1', 1)).toBeNull();
  });
});
