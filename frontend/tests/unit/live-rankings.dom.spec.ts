// @vitest-environment jsdom
// 实时总榜（/rankings 默认视图）。所有模型、基准与分数均为带 fixture 标记的测试夹具，不代表任何真实结果；
// 网络层（@/lib/api/liveRankings）在测试中被替换，生产代码不含任何模拟数据。
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { mount, flushPromises } from '@vue/test-utils';
import { createMemoryHistory, createRouter, type Router } from 'vue-router';
import { createPinia } from 'pinia';
import RankingsView from '@/views/RankingsView.vue';
import type { LiveBoard, LiveBoardQuery } from '@/lib/api/liveRankings';

const liveBoardMock = vi.fn<(q: LiveBoardQuery) => Promise<LiveBoard>>();
vi.mock('@/lib/api/liveRankings', () => ({ liveBoard: (q: LiveBoardQuery) => liveBoardMock(q) }));
vi.mock('@/lib/api/rankings', () => ({ globalRanking: vi.fn(), globalRankingDiagnostics: vi.fn(), rankingSnapshots: vi.fn() }));

const members = [
  { versionId: 'fx-fe', slug: 'fixture-fe', number: '1.0.0', title: '夹具·前端基准', category: 'FRONTEND' },
  { versionId: 'fx-math', slug: 'fixture-math', number: '1.0.0', title: '夹具·数学基准', category: 'MATH' },
];
function fixtureBoard(over: Partial<LiveBoard> = {}): LiveBoard {
  return {
    scope: 'GLOBAL', metric: 'PREFERENCE', track: 'COMMUNITY', source: 'ALL', asOf: '2026-10-06T08:00:00Z',
    minimumSamples: 3, sampleUnit: 'VOTER_ACCOUNTS', availableBenchmarks: 2, qualifiedBenchmarks: 1, excludedBenchmarks: 0,
    explanation: '夹具说明', members,
    entries: [
      { key: 'fixture-model-a', modelIdentityId: 'fx-id-a', model: 'fixture-model-a', modelStatus: 'CONFIRMED', rank: 1, score: 72.4, status: 'RANKED',
        coveredBenchmarks: 1, totalBenchmarks: 2, coveredDomains: 1, totalDomains: 7, participants: 4,
        parts: [{ versionId: 'fx-fe', status: 'RANKED', score: 72.4, samples: 4, sampleUnit: 'VOTER_ACCOUNTS' },
          { versionId: 'fx-math', status: 'INSUFFICIENT_SAMPLES', score: null, samples: 1, sampleUnit: 'VOTER_ACCOUNTS' }],
        domains: [{ category: 'FRONTEND', score: 72.4, covered: 1, total: 1 }, { category: 'MATH', score: null, covered: 0, total: 1 }] },
      { key: 'fixture-model-b', modelIdentityId: 'fx-id-b', model: 'fixture-model-b', modelStatus: 'CONFIRMED', rank: 2, score: 0, status: 'RANKED',
        coveredBenchmarks: 1, totalBenchmarks: 2, coveredDomains: 1, totalDomains: 7, participants: 3,
        parts: [{ versionId: 'fx-fe', status: 'RANKED', score: 0, samples: 3, sampleUnit: 'VOTER_ACCOUNTS' }],
        domains: [{ category: 'FRONTEND', score: 0, covered: 1, total: 1 }] },
      { key: 'fixture-model-c', modelIdentityId: null, model: 'fixture-declared-c', modelStatus: 'PENDING', rank: null, score: null, status: 'CANDIDATE',
        coveredBenchmarks: 0, totalBenchmarks: 2, participants: 1,
        parts: [{ versionId: 'fx-fe', status: 'INSUFFICIENT_SAMPLES', score: null, samples: 1 }] },
    ],
    ...over,
  };
}

let wrapper: ReturnType<typeof mount> | undefined;
let router: Router;
async function start(url = '/rankings') {
  router = createRouter({ history: createMemoryHistory(), routes: [
    { path: '/rankings', name: 'rankings', component: RankingsView },
    { path: '/models/:id', name: 'model-detail', component: { template: '<div />' } },
    { path: '/:rest(.*)*', component: { template: '<div />' } },
  ] });
  await router.push(url); await router.isReady();
  wrapper = mount(RankingsView, { attachTo: document.body, global: { plugins: [createPinia(), router] } });
  await flushPromises();
  return wrapper;
}
const w = () => wrapper!;
const radio = (group: string, label: string) => w().find(`[role="radiogroup"][aria-label="${group}"]`).findAll('[role="radio"]').find((b) => b.text().includes(label))!;
const rowNames = () => w().findAll('ol[aria-label="已上榜模型"] .rw-name').map((n) => n.text());

beforeEach(() => {
  liveBoardMock.mockReset();
  liveBoardMock.mockImplementation(async () => fixtureBoard());
});
afterEach(() => { wrapper?.unmount(); wrapper = undefined; vi.useRealTimers(); });

describe('实时总榜：部分覆盖与缺失', () => {
  it('总榜使用服务端调整分，原成绩与计分人数可见且核查列出两项调整', async () => {
    const b = fixtureBoard();
    b.entries![0] = { ...b.entries![0], score: 76.3, observedScore: 100,
      scoreAdjustment: { applied: true, benchmarkFamilies: 1, participants: 3, startedAttempts: 0,
        independentSamples: 3, sampleUnit: 'VOTER_ACCOUNTS', benchmarkDeduction: 15, sampleDeduction: 8.660254 } };
    liveBoardMock.mockResolvedValueOnce(b);
    await start();
    const first = w().find('ol[aria-label="已上榜模型"] .reg-row');
    expect(first.find('.rw-num').text()).toBe('76.3');
    expect(first.find('.rw-observed').text()).toBe('已测表现 100.0');
    expect(first.find('.rw-evidence').text()).toContain('3 位独立参评者');
    expect(first.text()).toContain('仅测 1 项');
    expect(first.find('[role="meter"]').attributes('aria-label')).toContain('总榜分');
    await first.find('.rw-toggle').trigger('click');
    expect(w().find('.ins-adjustment').text()).toContain('基准覆盖调整−15.00');
    expect(w().find('.ins-adjustment').text()).toContain('参评证据调整−8.66');
    expect(w().find('.ins-adjustment').text()).toContain('不是统计置信区间');
  });
  it('只有一项基准达标也能上榜；名次与分数原样来自服务端；0 是分数，null 是缺失', async () => {
    await start();
    expect(liveBoardMock).toHaveBeenCalledWith({ scope: 'GLOBAL', track: 'COMMUNITY', metric: 'PREFERENCE', source: 'ALL' });
    expect(rowNames()).toEqual(['fixture-model-a', 'fixture-model-b']);
    const nums = w().findAll('ol[aria-label="已上榜模型"] .rw-num').map((n) => n.text());
    expect(nums).toEqual(['72.4', '0.0']);
    const cand = w().find('ul[aria-label="候选模型"]');
    expect(cand.text()).toContain('fixture-declared-c');
    expect(cand.find('.rw-num').text()).toBe('—');
    expect(cand.text()).toContain('声明');
    expect(w().text()).toContain('1 / 2 项基准');
    const strip = w().find('ol[aria-label="已上榜模型"] [role="img"]');
    expect(strip.attributes('aria-label')).toContain('前端：1 / 1 项计入');
    expect(strip.attributes('aria-label')).toContain('数学：有结果但未计入');
    expect(strip.attributes('aria-label')).toContain('后端：暂无收录基准');
    expect(w().text()).toContain('每个模型在每项基准至少 3 位独立投票者');
    expect(w().text()).not.toMatch(/正确率\s*\d|准确率|综合智力/);
  });

  it('模型链接带上当前口径；没有身份的声明行不生成链接', async () => {
    await start('/rankings?source=ANONYMOUS');
    const link = w().find('ol[aria-label="已上榜模型"] a.rw-name');
    expect(link.attributes('href')).toBe('/models/fx-id-a?track=COMMUNITY&metric=PREFERENCE&source=ANONYMOUS');
    expect(w().find('ul[aria-label="候选模型"] a.rw-name').exists()).toBe(false);
  });

  it('领域与文字筛选只隐藏行，名次不重新编号', async () => {
    await start();
    await w().find('input[type="search"]').setValue('model-b');
    expect(rowNames()).toEqual(['fixture-model-b']);
    expect(w().find('ol[aria-label="已上榜模型"] .rw-rank b').text()).toBe('2');
    expect(w().text()).toContain('名次保持总榜名次');
    await w().find('.linkish').trigger('click');
    const math = w().findAll('.dmap button').find((b) => b.attributes('aria-label')?.startsWith('数学'))!;
    await math.trigger('click');
    expect(math.attributes('aria-pressed')).toBe('true');
    expect(w().text()).toContain('没有符合筛选的模型');
    const backend = w().findAll('.dmap button').find((b) => b.attributes('aria-label')?.startsWith('后端'))!;
    expect(backend.attributes('aria-label')).toBe('后端：未收录基准');
  });

  it('空看板与读取失败有各自的状态', async () => {
    liveBoardMock.mockResolvedValueOnce(fixtureBoard({ members: [], entries: [], qualifiedBenchmarks: 0 }));
    await start();
    expect(w().text()).toContain('还没有基准达到样本线');
    wrapper!.unmount();
    liveBoardMock.mockRejectedValueOnce(new Error('offline'));
    await start();
    expect(w().text()).toContain('实时榜单读取失败');
    await w().findAll('button').find((b) => b.text().includes('再试一次'))!.trigger('click');
    await flushPromises();
    expect(rowNames()).toEqual(['fixture-model-a', 'fixture-model-b']);
  });
});

describe('实时总榜：口径与 URL', () => {
  it('口径写入 URL（默认值省略）；RULE_SCORE 隐藏对比来源并固定发送 ALL', async () => {
    await start();
    await radio('对比来源', '匿名对比').trigger('click');
    await flushPromises();
    expect(router.currentRoute.value.query).toEqual({ source: 'ANONYMOUS' });
    expect(liveBoardMock).toHaveBeenLastCalledWith(expect.objectContaining({ source: 'ANONYMOUS', metric: 'PREFERENCE' }));
    await radio('计分口径', '规则计分').trigger('click');
    await flushPromises();
    expect(router.currentRoute.value.query).toEqual({ source: 'ANONYMOUS', metric: 'RULE_SCORE' });
    expect(w().find('[role="radiogroup"][aria-label="对比来源"]').exists()).toBe(false);
    expect(liveBoardMock).toHaveBeenLastCalledWith({ scope: 'GLOBAL', track: 'COMMUNITY', metric: 'RULE_SCORE', source: 'ALL' });
    await radio('成绩出处', '平台受控运行').trigger('click');
    await flushPromises();
    expect(router.currentRoute.value.query.track).toBe('PLATFORM');
    expect(liveBoardMock).toHaveBeenLastCalledWith(expect.objectContaining({ track: 'PLATFORM', metric: 'RULE_SCORE' }));
    await radio('计分口径', '作品偏好').trigger('click');
    await flushPromises();
    expect(router.currentRoute.value.query.metric).toBeUndefined();
  });

  it('切换口径后，旧口径迟到的响应被丢弃', async () => {
    let releaseOld!: (b: LiveBoard) => void;
    liveBoardMock.mockImplementationOnce(() => new Promise<LiveBoard>((r) => { releaseOld = r; }));
    liveBoardMock.mockImplementationOnce(async () => fixtureBoard({ metric: 'RULE_SCORE', entries: [{ key: 'fixture-rule', model: 'fixture-rule-model', rank: 1, score: 0.5, status: 'RANKED' }] }));
    await start();
    await radio('计分口径', '规则计分').trigger('click');
    await flushPromises();
    releaseOld(fixtureBoard());
    await flushPromises();
    expect(rowNames()).toEqual(['fixture-rule-model']);
    expect(w().find('.reg-head').text()).toContain('总榜分');
  });
});

describe('实时总榜：核查与刷新', () => {
  it('核查面板展示分项与缺失，Esc 关闭并把焦点还给按钮', async () => {
    await start();
    const toggle = w().findAll('.rw-toggle')[0];
    await toggle.trigger('click');
    expect(toggle.attributes('aria-expanded')).toBe('true');
    const ins = w().find('article.inspector');
    expect(ins.attributes('aria-label')).toBe('fixture-model-a 核查');
    expect(ins.text()).toContain('不是正确率');
    expect(ins.text()).toContain('未计入');
    expect(ins.text()).toContain('未收录');
    expect(ins.text()).toContain('样本不足');
    await ins.trigger('keydown', { key: 'Escape' });
    await flushPromises();
    expect(w().find('article.inspector').exists()).toBe(false);
    expect(document.activeElement).toBe(toggle.element);
  });

  it('核查时后台变化先暂存，不打断查看；显示最新后标出较上次读取的名次移动', async () => {
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout', 'setInterval', 'clearInterval', 'Date'] });
    await start();
    await w().findAll('.rw-toggle')[0].trigger('click');
    const swapped = fixtureBoard();
    swapped.entries = [{ ...swapped.entries![1], rank: 1, score: 80 }, { ...swapped.entries![0], rank: 2 }, swapped.entries![2]];
    liveBoardMock.mockImplementation(async () => swapped);
    vi.advanceTimersByTime(60_000);
    await flushPromises();
    expect(liveBoardMock).toHaveBeenCalledTimes(2);
    expect(rowNames()).toEqual(['fixture-model-a', 'fixture-model-b']);
    expect(w().text()).toContain('有新数据，为不打断你的查看暂未替换');
    expect(w().find('article.inspector').exists()).toBe(true);
    await w().findAll('button').find((b) => b.text() === '显示最新')!.trigger('click');
    await flushPromises();
    expect(rowNames()).toEqual(['fixture-model-b', 'fixture-model-a']);
    expect(w().find('[aria-label="较上次读取：上升 1 名"]').text()).toBe('↑1');
    expect(w().find('[aria-label="较上次读取：下降 1 名"]').exists()).toBe(true);
    expect(w().text()).not.toContain('有新数据');
  });

  it('暂停自动刷新后不再定时读取；立即刷新仍可用', async () => {
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout', 'setInterval', 'clearInterval', 'Date'] });
    await start();
    await w().findAll('button').find((b) => b.text().includes('暂停自动刷新'))!.trigger('click');
    expect(w().text()).toContain('已暂停自动刷新');
    vi.advanceTimersByTime(300_000);
    await flushPromises();
    expect(liveBoardMock).toHaveBeenCalledTimes(1);
    await w().findAll('button').find((b) => b.text().includes('立即刷新'))!.trigger('click');
    await flushPromises();
    expect(liveBoardMock).toHaveBeenCalledTimes(2);
  });
});
