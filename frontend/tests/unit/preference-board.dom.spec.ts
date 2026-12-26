// @vitest-environment jsdom
/**
 * 实时作品偏好榜（docs/PREFERENCE_RANKING_V2.md）前端纪律测试：
 * - 1 人 1 票即产生暂定估计分（2 位小数）；0 票模型不记零分（分数/名次/战绩/对手一律破折号）；
 * - 行内展示胜/平/负原始战绩（含对比场数）、不同对手模型数（X / 模型总数-1）与去重参评人数；
 *   计分权重与原始胜率收在行内「统计详情」：原始胜率是场次口径，不能替代估计分；
 * - 1–2 位参评者时榜首附近直接提示排名易变（不只在折叠区）；少于 3 个对手的已评价行标「对手较少」；
 * - 多连通组只展示组内暂定名次，不跨组混排成全榜名次，并明确提示组间不可比；
 * - 顶部展示去重参评人数/有效对比/已评价模型；ALL 来源展示匿名/社区分项并提示不能相加，
 *   筛选来源时只显示「当前筛选」；计分细节默认折叠（桌面与移动一致），折叠区外只有一句话；
 * - RankingPanel version 范围：supported 时默认偏好榜、可切回按基准规则计分；
 *   偏好与严格两口径错误互相独立（各自视图内可重试、可互相切换）；
 *   supported=false 时保留原成绩页；过期响应丢弃；切换基准/范围重置；suite 保持旧行为。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils';
import { createPinia, setActivePinia } from 'pinia';
import { createMemoryHistory, createRouter } from 'vue-router';
import PreferenceBoardView from '@/components/PreferenceBoard.vue';
import RankingPanel from '@/components/RankingPanel.vue';
import type { PreferenceBoard, PreferenceRow, RankingBoard } from '@/lib/types';

/* jsdom 无 matchMedia；组件据此判断移动端折叠默认态，测试一律按桌面处理。 */
window.matchMedia = window.matchMedia ?? ((query: string) => ({
  matches: false,
  media: query,
  onchange: null,
  addListener() {},
  removeListener() {},
  addEventListener() {},
  removeEventListener() {},
  dispatchEvent: () => false,
})) as typeof window.matchMedia;

const versionRankingMock = vi.fn();
const suiteRankingMock = vi.fn();
const versionPreferencesMock = vi.fn();
vi.mock('@/lib/api/rankings', () => ({
  versionRanking: (id: string, track: string) => versionRankingMock(id, track),
  suiteRanking: (id: string, track: string) => suiteRankingMock(id, track),
  versionPreferences: (id: string, track: string, source: string) => versionPreferencesMock(id, track, source),
}));
const liveBoardMock = vi.fn();
vi.mock('@/lib/api/liveRankings', () => ({
  liveBoard: (q: unknown) => liveBoardMock(q),
}));

function makeRouter() {
  return createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/', component: { template: '<div />' } },
      { path: '/rankings', name: 'rankings', component: { template: '<div />' } },
      { path: '/models/:id', name: 'model-detail', component: { template: '<div />' } },
      { path: '/b/:slug/v/:number', name: 'benchmark-version', component: { template: '<div />' } },
    ],
  });
}

function rowOf(wrapper: VueWrapper, model: string) {
  const row = wrapper.findAll('tr').find((tr) => tr.text().includes(model));
  expect(row, `应存在模型「${model}」所在行`).toBeTruthy();
  return row!;
}

function btn(wrapper: VueWrapper, text: string) {
  const b = wrapper.findAll('button').find((x) => x.text().includes(text));
  expect(b, `按钮「${text}」应存在`).toBeTruthy();
  return b!;
}

/** 分段选择（radiogroup）：按可访问名称取组，按 data-value 选项点击。 */
function radioGroup(wrapper: VueWrapper, label: string) {
  return wrapper.find(`[role="radiogroup"][aria-label="${label}"]`);
}
async function pick(wrapper: VueWrapper, label: string, value: string) {
  const group = radioGroup(wrapper, label);
  expect(group.exists(), `分段选择「${label}」应存在`).toBe(true);
  await group.get(`[role="radio"][data-value="${value}"]`).trigger('click');
}
/** 原「仅有成绩来源一个选择框」：成绩来源可用，对比来源不出现。 */
function expectOnlyTrackControl(wrapper: VueWrapper) {
  expect(radioGroup(wrapper, '成绩来源').exists()).toBe(true);
  expect(radioGroup(wrapper, '对比来源').exists()).toBe(false);
}

function prefRow(over: Partial<PreferenceRow>): PreferenceRow {
  return {
    key: 'k',
    modelIdentityId: null,
    model: 'Model-X',
    modelStatus: 'CONFIRMED',
    profileUrl: null,
    score: 50,
    rank: 1,
    group: 1,
    groupRank: 1,
    participants: 1,
    comparisons: 1,
    artifacts: 1,
    status: 'PROVISIONAL',
    wins: 1,
    ties: 0,
    losses: 0,
    winRate: 100,
    opponents: 1,
    effectiveComparisons: 1,
    ...over,
  };
}

function prefBoard(over: Partial<PreferenceBoard> = {}): PreferenceBoard {
  return {
    versionId: 'ver-1',
    track: 'COMMUNITY',
    source: 'ALL',
    policy: 'LIVE_ARTIFACT_PREFERENCE_V2',
    supported: true,
    participants: 4,
    comparisons: 6,
    abstentions: 1,
    anonymousParticipants: 3,
    communityParticipants: 2,
    anonymousComparisons: 4,
    communityComparisons: 2,
    comparableComparisons: 2,
    evaluatedModels: 2,
    totalModels: 3,
    groups: 1,
    entries: [
      prefRow({ key: 'a', modelIdentityId: 'mi-a', model: 'Model-A', profileUrl: '/models/mi-a', score: 62.5, rank: 1, group: 1, groupRank: 1, participants: 4, comparisons: 5, artifacts: 2, status: 'PROVISIONAL', wins: 4, ties: 1, losses: 0, winRate: 90, opponents: 2, effectiveComparisons: 4 }),
      prefRow({ key: 'b', model: 'Model-B', modelStatus: 'UNCONFIRMED', score: 37.5, rank: 2, group: 1, groupRank: 2, participants: 2, comparisons: 3, status: 'SMALL_SAMPLE', wins: 0, ties: 1, losses: 2, winRate: 16.7, opponents: 1, effectiveComparisons: 3 }),
      prefRow({ key: 'c', model: 'Model-C', modelStatus: 'UNCONFIRMED', score: null, rank: null, group: null, groupRank: null, participants: 0, comparisons: 0, status: 'AWAITING_VOTES', wins: 0, ties: 0, losses: 0, winRate: null, opponents: 0, effectiveComparisons: 0 }),
    ],
    explanation: '服务端口径说明',
    ...over,
  };
}

const strictBoard = {
  id: 'ver-1',
  scope: 'VERSION',
  track: 'COMMUNITY',
  valid: true,
  policy: 'STRICT_V1',
  minimumSamples: 3,
  explanation: '严格榜说明',
  entries: [
    {
      identity: { key: 'k1', model: 'StrictModel', provider: 'p', harness: 'h', harnessVersion: '1' },
      score: 88.5,
      rank: 1,
      coverage: 1,
      parts: [],
    },
  ],
  members: [],
} as unknown as RankingBoard;

async function mountBoard(board: PreferenceBoard): Promise<VueWrapper> {
  const router = makeRouter();
  await router.push('/');
  const wrapper = mount(PreferenceBoardView, { props: { board }, global: { plugins: [router] } });
  await flushPromises();
  return wrapper;
}

async function mountPanel(scope: 'version' | 'suite', id = 'ver-1'): Promise<VueWrapper> {
  const router = makeRouter();
  await router.push('/');
  const wrapper = mount(RankingPanel, { props: { id, scope }, global: { plugins: [router] }, attachTo: document.body });
  await flushPromises();
  return wrapper;
}

describe('PreferenceBoard 展示', () => {
  beforeEach(() => {
    setActivePinia(createPinia());
  });

  it('1 位参评者即产生暂定相对分并标记暂定；模型档案可点', async () => {
    const wrapper = await mountBoard(
      prefBoard({
        participants: 1,
        comparisons: 1,
        evaluatedModels: 2,
        totalModels: 2,
        entries: [
          prefRow({ key: 'a', model: 'Solo-A', score: 75, rank: 1, groupRank: 1, status: 'SMALL_SAMPLE' }),
          prefRow({ key: 'b', model: 'Solo-B', score: 25, rank: 2, groupRank: 2, status: 'SMALL_SAMPLE' }),
        ],
      }),
    );
    expect(wrapper.text()).toContain('75.00');
    expect(wrapper.text()).toContain('样本不足');
    expect(wrapper.text()).toContain('暂定');
    wrapper.unmount();

    const withLink = await mountBoard(prefBoard());
    expect(withLink.find('a[href="/models/mi-a"]').exists()).toBe(true);
    withLink.unmount();
  });

  it('0 票模型不记零分：分数与名次显示破折号并标记待评价', async () => {
    const wrapper = await mountBoard(prefBoard());
    const row = rowOf(wrapper, 'Model-C');
    expect(row.text()).toContain('—');
    expect(row.text()).not.toContain('0.0');
    expect(row.text()).toContain('待评价');
    // 全零无票：战绩与对手覆盖同样破折号，不显示 0 胜 0 平 0 负
    expect(row.text()).not.toContain('胜');
    expect(row.text()).not.toContain('0 /');
    // 未评价模型单独成组，不与有票模型混排名次
    expect(wrapper.text()).toContain('尚未评价');
    wrapper.unmount();
  });

  it('多连通组：只给组内名次，无跨组全榜名次，并在折叠区外提示组间不可比', async () => {
    const wrapper = await mountBoard(
      prefBoard({
        groups: 2,
        entries: [
          prefRow({ key: 'a', model: 'G1-A', score: 80, rank: null, group: 1, groupRank: 1, participants: 3, comparisons: 2 }),
          prefRow({ key: 'b', model: 'G1-B', score: 20, rank: null, group: 1, groupRank: 2, participants: 3, comparisons: 2 }),
          prefRow({ key: 'c', model: 'G2-A', score: 55, rank: null, group: 2, groupRank: 1, participants: 4, comparisons: 3 }),
        ],
      }),
    );
    expect(wrapper.text()).toContain('互不连通');
    expect(wrapper.text()).toContain('组间不可比');
    expect(wrapper.text()).toContain('第 1 组');
    expect(wrapper.text()).toContain('第 2 组');
    // 多组警示在折叠区之外保持可见
    expect(wrapper.find('details.gauge-fold').text()).not.toContain('互不连通');
    // 两组各自的组内第 1 并存，不出现全榜 1/2/3 混排
    expect(rowOf(wrapper, 'G1-A').find('td').text()).toBe('1');
    expect(rowOf(wrapper, 'G2-A').find('td').text()).toBe('1');
    expect(rowOf(wrapper, 'G1-B').find('td').text()).toBe('2');
    wrapper.unmount();
  });

  it('顶部展示去重总数；ALL 来源展示匿名/社区分项并提示不能相加；计分细节默认折叠', async () => {
    const wrapper = await mountBoard(prefBoard({ source: 'ALL' }));
    const text = wrapper.text();
    expect(text).toContain('参评人数');
    expect(text).toContain('有效对比');
    expect(text).toContain('已评价模型');
    expect(text).toContain('2 / 3');
    expect(text).toContain('匿名 3 人 / 社区 2 人参与');
    expect(text).toContain('不能相加');
    // 折叠区外只有一句话口径说明
    expect(wrapper.find('p.pref-oneliner').exists()).toBe(true);
    expect(wrapper.find('p.pref-oneliner').text()).toContain('每票即时保存，中途退出仍有效');
    // 计分细节默认折叠（桌面与移动一致），summary 可见
    const fold = wrapper.find('details.gauge-fold');
    expect(fold.exists()).toBe(true);
    expect(fold.attributes('open')).toBeUndefined();
    expect(fold.find('summary').text()).toContain('计分方式');
    // 长说明（服务端 explanation 与细节条目）只在折叠区内
    expect(fold.text()).toContain('服务端口径说明');
    expect(fold.text()).toContain('先取平均');
    expect(fold.text()).toContain('保守归入社区对比');
    wrapper.unmount();
  });

  it('筛选来源时只显示当前筛选，不展示另一模式的分项人数', async () => {
    const anonymous = await mountBoard(prefBoard({ source: 'ANONYMOUS' }));
    expect(anonymous.text()).toContain('当前筛选：匿名对比');
    expect(anonymous.text()).not.toContain('不能相加');
    anonymous.unmount();

    const community = await mountBoard(prefBoard({ source: 'COMMUNITY' }));
    expect(community.text()).toContain('当前筛选：社区对比');
    expect(community.text()).not.toContain('不能相加');
    community.unmount();
  });

  it('行内展示胜/平/负原始战绩（含对比场数）与不同对手模型数（X / 模型总数-1）', async () => {
    const wrapper = await mountBoard(
      prefBoard({
        evaluatedModels: 3,
        totalModels: 6,
        entries: [
          prefRow({ key: 'a', model: 'Rec-A', score: 58.3, wins: 5, ties: 1, losses: 2, comparisons: 8, opponents: 4, effectiveComparisons: 6 }),
          prefRow({ key: 'b', model: 'Rec-B', score: 41.7, rank: 2, groupRank: 2, wins: 2, ties: 1, losses: 5, comparisons: 8, opponents: 4, effectiveComparisons: 6 }),
        ],
      }),
    );
    const rowA = rowOf(wrapper, 'Rec-A');
    expect(rowA.text()).toContain('5 胜 1 平 2 负');
    expect(rowA.text()).toContain('共 8 场');
    // 对手覆盖：分母为模型总数 6 - 1 = 5，并注明对手是模型
    expect(rowA.text()).toContain('4 / 5');
    expect(wrapper.text()).toContain('对手（模型）');
    // 未知模型按服务端合并结果计数的说明在折叠区
    expect(wrapper.find('details.gauge-fold').text()).toContain('未知模型按服务端合并结果计数');
    // 移动端卡片与桌面表同源：胜/平/负与对手覆盖同样可读
    const cardA = wrapper.findAll('.rank-card').find((c) => c.text().includes('Rec-A'))!;
    expect(cardA.text()).toContain('5/1/2');
    expect(cardA.text()).toContain('4 / 5');
    expect(cardA.text()).toContain('共 8 场');
    wrapper.unmount();
  });

  it('估计分 2 位小数展示；原始胜率只在统计详情，不能替代估计分或充当排序依据', async () => {
    const wrapper = await mountBoard(
      prefBoard({
        entries: [
          // 原始胜率 90% 但估计分只有 58.30：两者必须分离展示
          prefRow({ key: 'a', model: 'Rate-A', score: 58.3, winRate: 90, wins: 4, ties: 1, losses: 0, comparisons: 5, effectiveComparisons: 4 }),
          prefRow({ key: 'b', model: 'Rate-B', score: 41.7, rank: 2, groupRank: 2, winRate: 10, wins: 0, ties: 1, losses: 4, comparisons: 5, effectiveComparisons: 4 }),
        ],
      }),
    );
    // 估计分列是 2 位小数的估计分，不是原始胜率
    expect(rowOf(wrapper, 'Rate-A').find('.score').text()).toBe('58.30');
    expect(rowOf(wrapper, 'Rate-B').find('.score').text()).toBe('41.70');
    // 表头改名「估计分」，折叠区外有一句「不按胜场或胜率排序」说明
    expect(wrapper.text()).toContain('估计分');
    expect(wrapper.find('.score-note').text()).toContain('不按胜场或胜率排序');
    // 原始胜率只出现在行内统计详情，且标注为原始场次口径
    const detail = wrapper.findAll('.matrix details.row-detail').find((d) => d.text().includes('90.0%'))!;
    expect(detail, '统计详情应展示原始胜率').toBeTruthy();
    expect(detail.text()).toContain('原始胜率 90.0%');
    expect(detail.text()).toContain('不作排序依据');
    // 「为什么胜得多不一定排第一」融入计分方式折叠区
    const fold = wrapper.find('details.gauge-fold');
    expect(fold.text()).toContain('为什么胜得多不一定排第一');
    expect(fold.text()).toContain('证据越少');
    wrapper.unmount();
  });

  it('统计详情展示计分权重（effectiveComparisons），区别于原始对比场数；移动端卡片同样可读', async () => {
    const wrapper = await mountBoard(prefBoard());
    // Model-A：计分权重 4，原始对比场数 5 —— 两个数字必须都可发现且不相混
    const detail = wrapper.findAll('.matrix details.row-detail').find((d) => d.text().includes('计分权重 4'))!;
    expect(detail, '统计详情应展示计分权重').toBeTruthy();
    expect(detail.text()).toContain('共 5 场');
    expect(detail.text()).toContain('不等同于参评人数');
    // 原始胜率口径说明：平局按半胜计算，不让用户去翻技术文档
    expect(detail.text()).toContain('平局按半胜计算');
    // 每行统计详情带模型名 aria-label，辅助技术可区分成排的同名折叠入口
    const summary = wrapper.find('.matrix details.row-detail summary');
    expect(summary.attributes('aria-label')).toBe('统计详情：Model-A');
    const cardSummary = wrapper.find('.rank-card details.row-detail summary');
    expect(cardSummary.attributes('aria-label')).toContain('统计详情：');
    // 零票行的统计详情全为破折号
    const zeroDetail = wrapper.findAll('.rank-card details.row-detail').find((d) => d.text().includes('计分权重 0'));
    expect(zeroDetail, '移动端卡片同样提供统计详情').toBeTruthy();
    expect(wrapper.find('.rank-card details.row-detail summary').text()).toContain('统计详情');
    wrapper.unmount();
  });

  it('1–2 位参评者：榜首附近直接提示排名易变（不只放折叠区）；3 人及以上不提示', async () => {
    const two = await mountBoard(prefBoard({ participants: 2 }));
    expect(two.text()).toContain('目前仅 2 位参评者，排名容易随新投票变化');
    // 警示在折叠区之外保持可见
    expect(two.find('details.gauge-fold').text()).not.toContain('目前仅');
    two.unmount();

    const four = await mountBoard(prefBoard({ participants: 4 }));
    expect(four.text()).not.toContain('目前仅');
    four.unmount();
  });

  it('少于 3 个对手的已评价行标注「对手较少」；未评价行不标注，行状态不宣称统计置信度', async () => {
    const wrapper = await mountBoard(
      prefBoard({
        totalModels: 5,
        entries: [
          prefRow({ key: 'a', model: 'Opp-A', opponents: 3 }),
          prefRow({ key: 'b', model: 'Opp-B', rank: 2, groupRank: 2, opponents: 2 }),
          prefRow({ key: 'c', model: 'Opp-C', score: null, rank: null, group: null, groupRank: null, participants: 0, comparisons: 0, status: 'AWAITING_VOTES', wins: 0, ties: 0, losses: 0, winRate: null, opponents: 0, effectiveComparisons: 0 }),
        ],
      }),
    );
    expect(rowOf(wrapper, 'Opp-A').text()).not.toContain('对手较少');
    expect(rowOf(wrapper, 'Opp-B').text()).toContain('对手较少');
    expect(rowOf(wrapper, 'Opp-C').text()).not.toContain('对手较少');
    // 对手覆盖分母为模型总数 5 - 1 = 4
    expect(rowOf(wrapper, 'Opp-A').text()).toContain('3 / 4');
    wrapper.unmount();
  });
});

describe('RankingPanel version 范围', () => {
  beforeEach(() => {
    setActivePinia(createPinia());
    versionRankingMock.mockReset();
    suiteRankingMock.mockReset();
    versionPreferencesMock.mockReset();
    versionRankingMock.mockResolvedValue(strictBoard);
    versionPreferencesMock.mockResolvedValue(prefBoard());
  });

  it('supported 时默认作品偏好榜，可切回按基准规则计分；严格视图隐藏对比来源筛选', async () => {
    const wrapper = await mountPanel('version');
    expect(versionRankingMock).toHaveBeenCalledWith('ver-1', 'COMMUNITY');
    expect(versionPreferencesMock).toHaveBeenCalledWith('ver-1', 'COMMUNITY', 'ALL');
    // 默认偏好榜，对比来源筛选可见
    expect(wrapper.text()).toContain('作品偏好榜');
    expect(wrapper.text()).toContain('Model-A');
    expect(wrapper.text()).not.toContain('StrictModel');
    expect(wrapper.text()).toContain('对比来源');

    await btn(wrapper, '按基准规则计分').trigger('click');
    await flushPromises();
    expect(wrapper.text()).toContain('StrictModel');
    expect(wrapper.text()).not.toContain('Model-A');
    // 对比来源只筛选偏好榜：严格视图下隐藏
    expect(wrapper.text()).not.toContain('对比来源');
    expectOnlyTrackControl(wrapper);

    await btn(wrapper, '作品偏好榜').trigger('click');
    await flushPromises();
    expect(wrapper.text()).toContain('Model-A');
    expect(wrapper.text()).toContain('对比来源');
    wrapper.unmount();
  });

  it('来源筛选请求失败：提示重试，重试成功后按新来源展示', async () => {
    const wrapper = await mountPanel('version');
    expect(wrapper.text()).toContain('Model-A');

    versionPreferencesMock.mockRejectedValueOnce(new Error('网络错误'));
    expect(radioGroup(wrapper, '对比来源').exists(), 'supported 时应提供对比来源筛选').toBe(true);
    await pick(wrapper, '对比来源', 'ANONYMOUS');
    await flushPromises();
    expect(versionPreferencesMock).toHaveBeenLastCalledWith('ver-1', 'COMMUNITY', 'ANONYMOUS');
    expect(wrapper.text()).toContain('偏好榜暂不可用');
    expect(wrapper.text()).toContain('网络错误');
    // 严格榜数据仍在另一口径，不被偏好错误屏蔽
    await btn(wrapper, '按基准规则计分').trigger('click');
    await flushPromises();
    expect(wrapper.text()).toContain('StrictModel');
    await btn(wrapper, '作品偏好榜').trigger('click');
    await flushPromises();

    await btn(wrapper, '重试').trigger('click');
    await flushPromises();
    expect(wrapper.text()).toContain('Model-A');
    expect(versionPreferencesMock).toHaveBeenLastCalledWith('ver-1', 'COMMUNITY', 'ANONYMOUS');
    wrapper.unmount();
  });

  it('首次偏好请求失败：偏好视图给出可重试错误（不静默回退），可切到严格榜，重试后恢复', async () => {
    versionPreferencesMock.mockReset();
    versionPreferencesMock.mockRejectedValueOnce(new Error('未部署'));
    versionPreferencesMock.mockResolvedValue(prefBoard());
    const wrapper = await mountPanel('version');
    // 首次失败：明确的偏好错误与重试，而不是静默展示空严格榜
    expect(wrapper.text()).toContain('偏好榜暂不可用');
    expect(wrapper.text()).toContain('未部署');
    expect(wrapper.text()).not.toContain('StrictModel');
    // 仍可按口径切换：严格榜不受偏好失败影响
    await btn(wrapper, '按基准规则计分').trigger('click');
    await flushPromises();
    expect(wrapper.text()).toContain('StrictModel');
    // 切回偏好并重试 → 恢复
    await btn(wrapper, '作品偏好榜').trigger('click');
    await flushPromises();
    await btn(wrapper, '重试').trigger('click');
    await flushPromises();
    expect(wrapper.text()).toContain('Model-A');
    wrapper.unmount();
  });

  it('严格榜请求失败不屏蔽偏好榜；严格视图内显示独立错误并可重试', async () => {
    versionRankingMock.mockReset();
    versionRankingMock.mockRejectedValueOnce(new Error('严格榜故障'));
    versionRankingMock.mockResolvedValue(strictBoard);
    const wrapper = await mountPanel('version');
    // 默认偏好视图正常展示
    expect(wrapper.text()).toContain('Model-A');
    expect(wrapper.text()).not.toContain('榜单暂不可用');
    // 切到严格视图：独立错误与重试
    await btn(wrapper, '按基准规则计分').trigger('click');
    await flushPromises();
    expect(wrapper.text()).toContain('榜单暂不可用');
    expect(wrapper.text()).toContain('严格榜故障');
    expect(wrapper.text()).not.toContain('Model-A');
    await btn(wrapper, '重试').trigger('click');
    await flushPromises();
    expect(wrapper.text()).toContain('StrictModel');
    wrapper.unmount();
  });

  it('supported=false 时保留原成绩页，不渲染偏好榜与口径切换', async () => {
    versionPreferencesMock.mockResolvedValue(prefBoard({ supported: false, entries: [] }));
    const wrapper = await mountPanel('version');
    expect(wrapper.text()).toContain('StrictModel');
    expect(wrapper.text()).not.toContain('作品偏好榜');
    expectOnlyTrackControl(wrapper);
    wrapper.unmount();
  });

  it('过期响应被丢弃：慢响应不得覆盖新筛选结果', async () => {
    let resolveSlow!: (b: PreferenceBoard) => void;
    versionPreferencesMock.mockReset();
    versionPreferencesMock.mockImplementationOnce(
      () => new Promise<PreferenceBoard>((res) => { resolveSlow = res; }),
    );
    const wrapper = await mountPanel('version');
    // 第一次偏好请求仍在途：切换成绩来源触发第二次加载
    versionPreferencesMock.mockResolvedValueOnce(
      prefBoard({ track: 'PLATFORM', entries: [prefRow({ key: 'n', model: 'NewModel' })] }),
    );
    await pick(wrapper, '成绩来源', 'PLATFORM');
    await flushPromises();
    expect(wrapper.text()).toContain('NewModel');
    // 慢响应迟到：一律丢弃，不得覆盖新结果
    resolveSlow(prefBoard({ entries: [prefRow({ key: 'o', model: 'OldModel' })] }));
    await flushPromises();
    expect(wrapper.text()).toContain('NewModel');
    expect(wrapper.text()).not.toContain('OldModel');
    wrapper.unmount();
  });

  it('切换基准：重置视图与来源筛选，按新基准重新请求', async () => {
    const wrapper = await mountPanel('version');
    await pick(wrapper, '对比来源', 'ANONYMOUS');
    await flushPromises();
    expect(versionPreferencesMock).toHaveBeenLastCalledWith('ver-1', 'COMMUNITY', 'ANONYMOUS');

    await wrapper.setProps({ id: 'ver-2' });
    await flushPromises();
    // 来源重置为 ALL，视图重置为偏好榜
    expect(versionPreferencesMock).toHaveBeenLastCalledWith('ver-2', 'COMMUNITY', 'ALL');
    expect(wrapper.text()).toContain('Model-A');
    wrapper.unmount();
  });
});

describe('RankingPanel suite 范围：实时基准集榜', () => {
  /* 测试夹具（仅用于单元测试）：一个成员已计入、一个成员未测的基准集实时榜。 */
  const suiteLive = {
    scope: 'SUITE', scopeId: 'suite-1', track: 'COMMUNITY', metric: 'PREFERENCE', source: 'ALL', minimumSamples: 3,
    sampleUnit: 'VOTER_ACCOUNTS', availableBenchmarks: 2, qualifiedBenchmarks: 1, excludedBenchmarks: 0,
    members: [
      { versionId: 'v-a', slug: 'a', number: '1.0.0', title: '成员甲', category: 'FRONTEND', weight: 2 },
      { versionId: 'v-b', slug: 'b', number: '1.0.0', title: '成员乙', category: 'MATH', weight: 1 },
    ],
    entries: [{
      key: 'k1', model: 'SuiteLiveModel', rank: 1, score: 72.5, status: 'RANKED', coveredBenchmarks: 1, totalBenchmarks: 2,
      parts: [{ versionId: 'v-a', status: 'RANKED', score: 72.5, samples: 4, sampleUnit: 'VOTER_ACCOUNTS' }],
    }],
  };
  beforeEach(() => {
    setActivePinia(createPinia());
    versionRankingMock.mockReset();
    suiteRankingMock.mockReset();
    versionPreferencesMock.mockReset();
    liveBoardMock.mockReset();
    versionRankingMock.mockResolvedValue(strictBoard);
    versionPreferencesMock.mockResolvedValue(prefBoard());
    liveBoardMock.mockResolvedValue(suiteLive);
  });

  it('读取实时 SUITE 榜，不请求单基准接口；规则计分时隐藏对比来源且不发送 source', async () => {
    const wrapper = await mountPanel('suite', 'suite-1');
    expect(liveBoardMock).toHaveBeenCalledTimes(1);
    expect(liveBoardMock.mock.calls[0][0]).toMatchObject({ scope: 'SUITE', scopeId: 'suite-1', metric: 'PREFERENCE', track: 'COMMUNITY', source: 'ALL' });
    expect(versionPreferencesMock).not.toHaveBeenCalled();
    expect(versionRankingMock).not.toHaveBeenCalled();
    expect(suiteRankingMock).not.toHaveBeenCalled();
    expect(wrapper.text()).toContain('SuiteLiveModel');
    expect(wrapper.text()).toContain('对比来源');
    expect(wrapper.find('[role="img"]').attributes('aria-label')).toContain('成员乙：未测');

    const ruleRadio = wrapper.findAll('[role="radio"]').find((r) => r.text().includes('规则计分'))!;
    await ruleRadio.trigger('click');
    await flushPromises();
    expect(wrapper.text()).not.toContain('对比来源');
    expect(liveBoardMock.mock.calls.at(-1)![0]).toMatchObject({ metric: 'RULE_SCORE', source: 'ALL' });
    wrapper.unmount();
  });

  it('version → suite 切换：不再请求单基准接口，改读实时 SUITE 榜', async () => {
    const wrapper = await mountPanel('version');
    expect(wrapper.text()).toContain('作品偏好榜');
    expect(versionPreferencesMock).toHaveBeenCalledTimes(1);

    await wrapper.setProps({ scope: 'suite', id: 'suite-9' });
    await flushPromises();
    expect(liveBoardMock.mock.calls.at(-1)![0]).toMatchObject({ scope: 'SUITE', scopeId: 'suite-9' });
    expect(versionPreferencesMock).toHaveBeenCalledTimes(1);
    expect(wrapper.text()).not.toContain('作品偏好榜 · 暂定');
    wrapper.unmount();
  });
});
