// @vitest-environment jsdom
// 模型档案中的实时总榜位置。数据为带 fixture 标记的测试夹具；网络层在测试中被替换。
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { mount, flushPromises } from '@vue/test-utils';
import { createMemoryHistory, createRouter } from 'vue-router';
import ModelLiveStanding from '@/components/live/ModelLiveStanding.vue';
import type { LiveBoard } from '@/lib/api/liveRankings';

const modelLiveRankingMock = vi.fn();
vi.mock('@/lib/api/liveRankings', () => ({ modelLiveRanking: (id: string, q: unknown) => modelLiveRankingMock(id, q) }));

const board = (over: Partial<LiveBoard> = {}): LiveBoard => ({
  scope: 'GLOBAL', metric: 'PREFERENCE', track: 'COMMUNITY', minimumSamples: 3, sampleUnit: 'VOTER_ACCOUNTS',
  members: [{ versionId: 'fx-fe', slug: 'fixture-fe', number: '1.0.0', title: '夹具·前端基准', category: 'FRONTEND' }],
  entries: [{ key: 'fixture-model-a', modelIdentityId: 'fx-id-a', model: 'fixture-model-a', modelStatus: 'CONFIRMED', rank: 4, score: 55, status: 'RANKED',
    coveredBenchmarks: 1, totalBenchmarks: 1, parts: [{ versionId: 'fx-fe', status: 'RANKED', score: 55, samples: 3 }],
    domains: [{ category: 'FRONTEND', score: 55, covered: 1, total: 1 }] }],
  ...over,
});

let wrapper: ReturnType<typeof mount> | undefined;
async function start(props: Record<string, unknown>) {
  const router = createRouter({ history: createMemoryHistory(), routes: [
    { path: '/rankings', name: 'rankings', component: { template: '<div />' } },
    { path: '/models/:id', name: 'model-detail', component: { template: '<div />' } },
    { path: '/:rest(.*)*', component: { template: '<div />' } },
  ] });
  await router.push('/models/fx-id-a'); await router.isReady();
  wrapper = mount(ModelLiveStanding, { props, global: { plugins: [router] } });
  await flushPromises();
  return wrapper;
}

beforeEach(() => { modelLiveRankingMock.mockReset(); modelLiveRankingMock.mockImplementation(async () => board()); });
afterEach(() => { wrapper?.unmount(); wrapper = undefined; });

describe('模型档案：实时总榜位置', () => {
  it('模型详情使用总榜调整分并保留已测表现，不将尝试次数称为人数', async () => {
    const b = board({ metric: 'RULE_SCORE', track: 'PLATFORM' });
    b.entries![0] = { ...b.entries![0], score: 76.3, observedScore: 100,
      scoreAdjustment: { applied: true, benchmarkFamilies: 1, participants: 0, startedAttempts: 3,
        independentSamples: 3, sampleUnit: 'STARTED_ATTEMPTS', benchmarkDeduction: 15, sampleDeduction: 8.66 } };
    modelLiveRankingMock.mockResolvedValueOnce(b);
    const w = await start({ modelId: 'fx-id-a', track: 'PLATFORM', metric: 'RULE_SCORE', source: 'ALL' });
    expect(w.find('.ins-num').text()).toContain('总榜分76.30');
    expect(w.find('.ins-adjustment').text()).toContain('已测表现100.00');
    expect(w.find('.ins-adjustment').text()).toContain('3 次已开始的尝试');
    expect(w.find('.ins-adjustment').text()).not.toContain('3 位');
    const mixed = board({ metric: 'RULE_SCORE', track: 'PLATFORM' });
    mixed.entries![0] = { ...b.entries![0], scoreAdjustment: { ...b.entries![0].scoreAdjustment!,
      participants: 3, startedAttempts: 4, independentSamples: 7, sampleUnit: 'ACCOUNTS_AND_STARTED_ATTEMPTS' } };
    modelLiveRankingMock.mockResolvedValueOnce(mixed);
    await w.setProps({ source: 'COMMUNITY' });
    await flushPromises();
    // 规则计分会统一来源为 ALL；换模型触发真实资源重读。
    await w.setProps({ modelId: 'fx-id-mixed' });
    await flushPromises();
    expect(w.find('.ins-adjustment').text()).toContain('3 位独立参评者、4 次已开始的尝试');
  });
  it('读取同一口径下的全站名次与依据，并链接回实时总榜', async () => {
    const w = await start({ modelId: 'fx-id-a', track: 'PLATFORM', metric: 'PREFERENCE', source: 'ANONYMOUS' });
    expect(modelLiveRankingMock).toHaveBeenCalledWith('fx-id-a', { track: 'PLATFORM', metric: 'PREFERENCE', source: 'ANONYMOUS' });
    expect(w.find('article.inspector').exists()).toBe(true);
    expect(w.find('.ins-close').exists()).toBe(false);
    expect(w.text()).toContain('名次为全站实时总榜中的位置');
    expect(w.text()).toContain('第 4 名');
    expect(w.text()).toContain('夹具·前端基准');
    expect(w.findAll('a').map((a) => a.attributes('href'))).toContain('/rankings?track=PLATFORM&source=ANONYMOUS');
    expect(w.text()).not.toContain('查看模型档案');
    const platform = w.find('[role="radiogroup"][aria-label="成绩出处"]').findAll('[role="radio"]').find((b) => b.text().includes('社区提交'))!;
    await platform.trigger('click');
    expect(w.emitted('update:track')?.[0]).toEqual(['COMMUNITY']);
  });

  it('切换口径交给父级（写入 URL）；RULE_SCORE 不显示对比来源且发送 ALL', async () => {
    const w = await start({ modelId: 'fx-id-a', track: 'COMMUNITY', metric: 'PREFERENCE', source: 'ANONYMOUS' });
    const rule = w.find('[role="radiogroup"][aria-label="计分口径"]').findAll('[role="radio"]').find((b) => b.text().includes('规则计分'))!;
    await rule.trigger('click');
    expect(w.emitted('update:metric')?.[0]).toEqual(['RULE_SCORE']);
    await w.setProps({ metric: 'RULE_SCORE' });
    await flushPromises();
    expect(modelLiveRankingMock).toHaveBeenLastCalledWith('fx-id-a', { track: 'COMMUNITY', metric: 'RULE_SCORE', source: 'ALL' });
    expect(w.find('[role="radiogroup"][aria-label="对比来源"]').exists()).toBe(false);
  });

  it('尚未上榜时说明样本线，而不是显示零分', async () => {
    modelLiveRankingMock.mockImplementation(async () => board({ entries: [] }));
    const w = await start({ modelId: 'fx-id-a', track: 'COMMUNITY', metric: 'PREFERENCE', source: 'ALL' });
    expect(w.text()).toContain('尚未进入实时总榜');
    expect(w.text()).toContain('每个模型在每项基准至少 3 位独立投票者');
    expect(w.text()).not.toMatch(/\b0\.0\b/);
  });
});
