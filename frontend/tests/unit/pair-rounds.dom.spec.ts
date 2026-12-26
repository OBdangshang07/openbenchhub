// @vitest-environment jsdom
/**
 * 匿名/社区对比轮次（docs/ANONYMOUS_ROUNDS.md）前端纪律测试：
 * - 开始/恢复轮次展示当前组与已记录投票；揭晓前绝不出现模型名/作品 ID 链接；
 * - 后端以 ACTIVE 空轮次（pair=null/issuedPairs=0/canContinue=false + message）表达
 *   无可投候选（不抛 NO_UNSEEN_PAIRS）：如实展示服务端消息 + 显式社区入口；
 * - pair=null 且 canContinue=true 的可恢复空档：换组/刷新/结束，已投票数保留；
 * - 第一组未投票即可显式提前结束（两步确认，不产生误投）；
 * - 投票 404（作品下架）/410 经 next 恢复；409 冲突与 ROUND_CLOSED 经只读 getRound 同步；
 * - 路由切换/卸载后，迟到的同步结果一律丢弃，不写回新上下文；
 * - 揭晓后结果卡片含公开预览（仅用响应字段）与模型/作品链接。
 */
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils';
import { createPinia, setActivePinia } from 'pinia';
import { createMemoryHistory, createRouter, type Router } from 'vue-router';
import { ApiError } from '@/lib/client';
import PairVoteView from '@/views/PairVoteView.vue';
import type { RoundView } from '@/lib/types';

const startRoundMock = vi.fn();
const getRoundMock = vi.fn();
const nextRoundMock = vi.fn();
const revealRoundMock = vi.fn();
const votePairMock = vi.fn();
vi.mock('@/lib/api/pairs', () => ({
  startRound: (id: string, mode: string) => startRoundMock(id, mode),
  getRound: (id: string) => getRoundMock(id),
  nextRound: (id: string) => nextRoundMock(id),
  revealRound: (id: string) => revealRoundMock(id),
  votePair: (id: string, body: unknown) => votePairMock(id, body),
  getComparisonStatus: vi.fn(),
}));
vi.mock('@/lib/api/versions', () => ({
  getVersion: vi.fn(async (id: string) => ({
    id,
    slug: 'demo-bench',
    number: '1.0.0',
    spec: { title: '演示基准', evaluation: { instructions: '' } },
  })),
}));

function makeRouter() {
  return createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/versions/:id/pairs', name: 'pairs', component: PairVoteView },
      { path: '/explore', name: 'explore', component: { template: '<div />' } },
      { path: '/b/:slug/v/:number', name: 'benchmark-version', component: { template: '<div />' } },
      { path: '/submissions/:id', name: 'submission-detail', component: { template: '<div />' } },
      { path: '/models/:id', name: 'model-detail', component: { template: '<div />' } },
      { path: '/login', name: 'login', component: { template: '<div />' } },
    ],
  });
}

function roundFixture(over: Partial<RoundView> = {}): RoundView {
  return {
    id: 'round-1',
    versionId: 'ver-1',
    mode: 'ANONYMOUS',
    status: 'ACTIVE',
    maxPairs: 5,
    completedPairs: 0,
    issuedPairs: 1,
    canContinue: true,
    message: undefined,
    pair: {
      id: 'pair-1',
      versionId: 'ver-1',
      expiresAt: '2026-09-26T12:00:00Z',
      left: { textContent: '左侧作品内容', downloadableFileOnly: false },
      right: { textContent: '右侧作品内容', downloadableFileOnly: false },
      rankingEligible: true,
    },
    vote: undefined,
    results: [],
    ...over,
  };
}

function revealedFixture(): RoundView {
  return roundFixture({
    status: 'REVEALED',
    pair: undefined,
    vote: undefined,
    completedPairs: 1,
    issuedPairs: 2,
    results: [
      {
        pairId: 'pair-1',
        choice: 'TIE',
        votedAt: '2026-09-26T01:00:00Z',
        left: { available: true, submissionId: 'sub-l', model: 'Model-L', modelIdentityId: 'mi-l', previewUrl: '/api/v1/assets/a/preview', textContent: null },
        right: { available: true, submissionId: 'sub-r', model: 'Model-R', modelIdentityId: 'mi-r', previewUrl: null, textContent: '右侧揭晓文本' },
      },
      {
        pairId: 'pair-0',
        choice: null,
        votedAt: null,
        left: { available: false, submissionId: null, model: null, modelIdentityId: null, previewUrl: null, textContent: null },
        right: { available: true, submissionId: 'sub-x', model: 'Model-X', modelIdentityId: null, previewUrl: null, textContent: null },
      },
    ],
  });
}

async function mountView(router: Router): Promise<VueWrapper> {
  await router.push('/versions/ver-1/pairs');
  const wrapper = mount(PairVoteView, { global: { plugins: [router] }, attachTo: document.body });
  await flushPromises();
  return wrapper;
}

function btn(wrapper: VueWrapper, text: string) {
  const b = wrapper.findAll('button').find((x) => x.text().includes(text));
  expect(b, `按钮「${text}」应存在`).toBeTruthy();
  return b!;
}

/** 两步确认完成揭晓。 */
async function confirmFinish(wrapper: VueWrapper) {
  await btn(wrapper, '结束本轮并查看模型').trigger('click');
  await flushPromises();
  await btn(wrapper, '确认结束并查看模型').trigger('click');
  await flushPromises();
}

describe('PairVoteView 轮次流程', () => {
  beforeEach(() => {
    setActivePinia(createPinia());
    for (const m of [startRoundMock, getRoundMock, nextRoundMock, revealRoundMock, votePairMock]) m.mockReset();
  });
  afterEach(() => {
    document.body.innerHTML = '';
  });

  it('恢复进行中轮次：展示 A/B 与进度，无任何身份信息', async () => {
    startRoundMock.mockResolvedValue(roundFixture());
    const wrapper = await mountView(makeRouter());

    expect(startRoundMock).toHaveBeenCalledWith('ver-1', 'ANONYMOUS');
    expect(wrapper.text()).toContain('第 1 / 5 组');
    expect(wrapper.text()).toContain('左侧作品');
    expect(wrapper.text()).toContain('右侧作品');
    expect(wrapper.text()).toContain('左侧更好');
    // 揭晓前不得出现模型/作品详情链接
    expect(wrapper.find('a[href^="/submissions/"]').exists()).toBe(false);
    expect(wrapper.find('a[href^="/models/"]').exists()).toBe(false);
    wrapper.unmount();
  });

  it('恢复已投票的当前组：直接显示「投票已记录」与推进/结束入口', async () => {
    startRoundMock.mockResolvedValue(
      roundFixture({ completedPairs: 1, vote: { pairId: 'pair-1', choice: 'LEFT', votedAt: '2026-09-26T01:00:00Z', roundId: 'round-1' } }),
    );
    const wrapper = await mountView(makeRouter());

    expect(wrapper.text()).toContain('投票已记录');
    expect(wrapper.text()).toContain('左侧更好');
    expect(wrapper.text()).toContain('下一组');
    expect(wrapper.text()).toContain('结束本轮并查看模型');
    wrapper.unmount();
  });

  it('投票 → 下一组 → 换到新配对，投票状态清空', async () => {
    startRoundMock.mockResolvedValue(roundFixture());
    votePairMock.mockResolvedValue({ pairId: 'pair-1', choice: 'RIGHT', votedAt: '2026-09-26T01:00:00Z', roundId: 'round-1' });
    nextRoundMock.mockResolvedValue(
      roundFixture({
        completedPairs: 1,
        issuedPairs: 2,
        pair: { id: 'pair-2', versionId: 'ver-1', expiresAt: '2026-09-26T12:30:00Z', left: { textContent: '新左', downloadableFileOnly: false }, right: { textContent: '新右', downloadableFileOnly: false }, rankingEligible: true },
      }),
    );
    const wrapper = await mountView(makeRouter());

    await btn(wrapper, '右侧更好').trigger('click');
    await flushPromises();
    expect(votePairMock).toHaveBeenCalledWith('pair-1', { choice: 'RIGHT' });
    expect(wrapper.text()).toContain('投票已记录');

    await btn(wrapper, '下一组').trigger('click');
    await flushPromises();
    expect(nextRoundMock).toHaveBeenCalledWith('round-1');
    expect(wrapper.text()).toContain('第 2 / 5 组');
    expect(wrapper.text()).not.toContain('投票已记录');
    wrapper.unmount();
  });

  it('显式揭晓：展示模型/作品链接、公开预览与「未投票」标注', async () => {
    startRoundMock.mockResolvedValue(
      roundFixture({ completedPairs: 1, vote: { pairId: 'pair-1', choice: 'TIE', votedAt: '2026-09-26T01:00:00Z', roundId: 'round-1' } }),
    );
    revealRoundMock.mockResolvedValue(revealedFixture());
    const wrapper = await mountView(makeRouter());

    await confirmFinish(wrapper);
    expect(revealRoundMock).toHaveBeenCalledWith('round-1');

    expect(wrapper.find('a[href="/models/mi-l"]').exists()).toBe(true);
    expect(wrapper.find('a[href="/submissions/sub-r"]').exists()).toBe(true);
    expect(wrapper.text()).toContain('Model-L');
    expect(wrapper.text()).toContain('未投票');
    expect(wrapper.text()).toContain('作品不可用或已隐藏');
    // 揭晓后公开预览：仅使用响应字段（iframe sandbox 保持）
    const frame = wrapper.find('iframe');
    expect(frame.exists()).toBe(true);
    expect(frame.attributes('src')).toBe('/api/v1/assets/a/preview');
    expect(frame.attributes('sandbox')).toBe('allow-scripts');
    expect(wrapper.text()).toContain('右侧揭晓文本');
    expect(wrapper.text()).toContain('再来一轮');
    wrapper.unmount();
  });

  it('后端返回 ACTIVE 空轮次（无 unseen 候选，不抛错）：如实空状态 + 显式社区入口', async () => {
    startRoundMock.mockResolvedValue(
      roundFixture({ pair: undefined, issuedPairs: 0, canContinue: false, message: '没有更多未看过的匿名候选作品。' }),
    );
    const wrapper = await mountView(makeRouter());

    // 不得误报「本轮配对已完成」
    expect(wrapper.text()).not.toContain('本轮配对已完成');
    expect(wrapper.text()).toContain('暂无可投的匿名候选');
    expect(wrapper.text()).toContain('没有更多未看过的匿名候选作品。');
    // 空轮次无已投票数，不提供揭晓；提供显式社区切换/重检/返回
    expect(wrapper.findAll('button').some((b) => b.text().includes('结束本轮并查看模型'))).toBe(false);
    expect(wrapper.text()).toContain('重新检查');

    startRoundMock.mockResolvedValue(roundFixture({ id: 'round-c', mode: 'COMMUNITY' }));
    await btn(wrapper, '改用社区对比模式').trigger('click');
    await flushPromises();
    expect(startRoundMock).toHaveBeenNthCalledWith(2, 'ver-1', 'COMMUNITY');
    expect(wrapper.text()).toContain('社区对比 · 计入作品偏好榜');
    wrapper.unmount();
  });

  it('头部模式切换在各状态可用；切换即恢复对应模式的进行中轮次', async () => {
    startRoundMock.mockResolvedValue(roundFixture());
    const wrapper = await mountView(makeRouter());
    expect(wrapper.text()).toContain('第 1 / 5 组');

    startRoundMock.mockResolvedValue(
      roundFixture({ id: 'round-c', mode: 'COMMUNITY', completedPairs: 2, issuedPairs: 3, pair: { id: 'pair-c', versionId: 'ver-1', expiresAt: '2026-09-26T13:00:00Z', left: { textContent: '社左', downloadableFileOnly: false }, right: { textContent: '社右', downloadableFileOnly: false }, rankingEligible: false } }),
    );
    await btn(wrapper, '社区对比').trigger('click');
    await flushPromises();
    expect(startRoundMock).toHaveBeenNthCalledWith(2, 'ver-1', 'COMMUNITY');
    expect(wrapper.text()).toContain('第 3 / 5 组 · 已投 2 组');

    startRoundMock.mockResolvedValue(roundFixture());
    await btn(wrapper, '匿名对比').trigger('click');
    await flushPromises();
    expect(startRoundMock).toHaveBeenNthCalledWith(3, 'ver-1', 'ANONYMOUS');
    expect(wrapper.text()).toContain('第 1 / 5 组');
    wrapper.unmount();
  });

  it('pair=null 且 canContinue=true：恢复空档提供换组/刷新/结束，已投票数保留', async () => {
    startRoundMock.mockResolvedValue(
      roundFixture({ pair: undefined, completedPairs: 2, issuedPairs: 3, canContinue: true, message: '当前配对已被收回。' }),
    );
    const wrapper = await mountView(makeRouter());

    expect(wrapper.text()).toContain('当前组不可用');
    expect(wrapper.text()).toContain('已投 2 组');
    expect(wrapper.text()).toContain('换一组');
    expect(wrapper.text()).toContain('刷新状态');
    expect(wrapper.text()).toContain('结束本轮并查看模型');

    nextRoundMock.mockResolvedValue(
      roundFixture({ completedPairs: 2, issuedPairs: 3, pair: { id: 'pair-3', versionId: 'ver-1', expiresAt: '2026-09-26T13:00:00Z', left: { textContent: '换组左', downloadableFileOnly: false }, right: { textContent: '换组右', downloadableFileOnly: false }, rankingEligible: true } }),
    );
    await btn(wrapper, '换一组').trigger('click');
    await flushPromises();
    expect(nextRoundMock).toHaveBeenCalledWith('round-1');
    expect(wrapper.text()).toContain('第 3 / 5 组 · 已投 2 组');
    wrapper.unmount();
  });

  it('第一组未投票即可提前结束：两步确认，确认前不产生投票', async () => {
    startRoundMock.mockResolvedValue(roundFixture());
    revealRoundMock.mockResolvedValue(
      roundFixture({
        status: 'REVEALED',
        pair: undefined,
        results: [
          {
            pairId: 'pair-1',
            choice: null,
            votedAt: null,
            left: { available: true, submissionId: 'sub-l', model: 'Model-L', modelIdentityId: 'mi-l', previewUrl: null, textContent: null },
            right: { available: true, submissionId: 'sub-r', model: 'Model-R', modelIdentityId: 'mi-r', previewUrl: null, textContent: null },
          },
        ],
      }),
    );
    const wrapper = await mountView(makeRouter());

    // 第一步：仅进入确认态，不揭晓、不投票
    await btn(wrapper, '结束本轮并查看模型').trigger('click');
    await flushPromises();
    expect(wrapper.text()).toContain('当前组尚未投票，将记为「未投票」');
    expect(revealRoundMock).not.toHaveBeenCalled();
    expect(votePairMock).not.toHaveBeenCalled();

    // 可取消
    await btn(wrapper, '继续本轮').trigger('click');
    await flushPromises();
    expect(wrapper.text()).not.toContain('此操作不可撤销');

    // 确认后揭晓，未投票组如实标注
    await confirmFinish(wrapper);
    expect(revealRoundMock).toHaveBeenCalledWith('round-1');
    expect(votePairMock).not.toHaveBeenCalled();
    expect(wrapper.text()).toContain('未投票');
    expect(wrapper.find('a[href="/models/mi-l"]').exists()).toBe(true);
    wrapper.unmount();
  });

  it('投票 404（作品下架/隐藏）：经 next 换组恢复，不误报投票失败', async () => {
    startRoundMock.mockResolvedValue(roundFixture({ completedPairs: 1, issuedPairs: 2 }));
    votePairMock.mockRejectedValue(new ApiError(404, 'NOT_FOUND', '作品不存在或已下架'));
    nextRoundMock.mockResolvedValue(
      roundFixture({ completedPairs: 1, issuedPairs: 2, pair: { id: 'pair-2', versionId: 'ver-1', expiresAt: '2026-09-26T13:00:00Z', left: { textContent: '换组左', downloadableFileOnly: false }, right: { textContent: '换组右', downloadableFileOnly: false }, rankingEligible: true } }),
    );
    const wrapper = await mountView(makeRouter());

    await btn(wrapper, '左侧更好').trigger('click');
    await flushPromises();
    expect(nextRoundMock).toHaveBeenCalledWith('round-1');
    expect(wrapper.text()).toContain('已投 1 组');
    expect(wrapper.text()).toContain('待投票');
    wrapper.unmount();
  });

  it('PAIR_EXPIRED（410）：经 next 恢复（可续发同一组），已投票数保留', async () => {
    startRoundMock.mockResolvedValue(roundFixture({ completedPairs: 2, issuedPairs: 3 }));
    votePairMock.mockRejectedValue(new ApiError(410, 'PAIR_EXPIRED', '配对已过期'));
    // 后端可续发同一 pair id
    nextRoundMock.mockResolvedValue(roundFixture({ completedPairs: 2, issuedPairs: 3 }));
    const wrapper = await mountView(makeRouter());

    await btn(wrapper, '左侧更好').trigger('click');
    await flushPromises();
    expect(nextRoundMock).toHaveBeenCalledWith('round-1');
    expect(wrapper.text()).toContain('已投 2 组');
    expect(wrapper.text()).toContain('待投票');
    wrapper.unmount();
  });

  it('PAIR_SOURCE_KNOWN（409）：拒票并给出换组/结束选择', async () => {
    startRoundMock.mockResolvedValue(roundFixture());
    votePairMock.mockRejectedValue(new ApiError(409, 'PAIR_SOURCE_KNOWN', '作品已在别处揭晓'));
    const wrapper = await mountView(makeRouter());

    await btn(wrapper, '左侧更好').trigger('click');
    await flushPromises();
    expect(wrapper.text()).toContain('本票未被记录');
    expect(wrapper.text()).toContain('换一组');
    expect(wrapper.text()).not.toContain('投票已记录');
    wrapper.unmount();
  });

  it('跨标签页冲突（其他 409）：只读 getRound 同步服务端真值，不误报失败', async () => {
    startRoundMock.mockResolvedValue(roundFixture());
    votePairMock.mockRejectedValue(new ApiError(409, 'CONFLICT', '状态冲突'));
    // 另一标签页已完成投票：服务端真值包含已记录选票
    getRoundMock.mockResolvedValue(
      roundFixture({ completedPairs: 1, vote: { pairId: 'pair-1', choice: 'LEFT', votedAt: '2026-09-26T01:00:00Z', roundId: 'round-1' } }),
    );
    const wrapper = await mountView(makeRouter());

    await btn(wrapper, '左侧更好').trigger('click');
    await flushPromises();
    expect(getRoundMock).toHaveBeenCalledWith('round-1');
    expect(revealRoundMock).not.toHaveBeenCalled();
    expect(wrapper.text()).toContain('投票已记录');
    wrapper.unmount();
  });

  it('ROUND_CLOSED（409）：经只读 getRound 同步到已揭晓结果态', async () => {
    startRoundMock.mockResolvedValue(roundFixture());
    votePairMock.mockRejectedValue(new ApiError(409, 'ROUND_CLOSED', '本轮已结束'));
    getRoundMock.mockResolvedValue(revealedFixture());
    const wrapper = await mountView(makeRouter());

    await btn(wrapper, '左侧更好').trigger('click');
    await flushPromises();
    expect(getRoundMock).toHaveBeenCalledWith('round-1');
    expect(wrapper.text()).toContain('本轮已结束');
    expect(wrapper.find('a[href="/models/mi-l"]').exists()).toBe(true);
    wrapper.unmount();
  });

  it('迟到的同步结果在路由切换后丢弃：旧轮次揭晓不写入新路由', async () => {
    startRoundMock.mockResolvedValue(roundFixture());
    votePairMock.mockRejectedValue(new ApiError(409, 'ROUND_CLOSED', '本轮已结束'));
    let resolveSync: (r: RoundView) => void = () => {};
    getRoundMock.mockImplementation(
      () => new Promise<RoundView>((res) => { resolveSync = res; }),
    );
    const router = makeRouter();
    const wrapper = await mountView(router);

    await btn(wrapper, '左侧更好').trigger('click');
    await flushPromises();
    expect(getRoundMock).toHaveBeenCalledWith('round-1');

    // 同步尚未返回即切到另一版本的对比页
    startRoundMock.mockResolvedValue(roundFixture({ id: 'round-2', versionId: 'ver-2' }));
    await router.push('/versions/ver-2/pairs');
    await flushPromises();
    expect(wrapper.text()).toContain('第 1 / 5 组');

    // 旧轮次的迟到结果必须丢弃
    resolveSync(revealedFixture());
    await flushPromises();
    expect(wrapper.find('a[href^="/models/"]').exists()).toBe(false);
    expect(wrapper.text()).not.toContain('本轮已结束，作品身份由你显式揭晓');
    expect(wrapper.text()).toContain('待投票');
    wrapper.unmount();
  });

  it('卸载后在途操作失效：迟到揭晓不写回', async () => {
    startRoundMock.mockResolvedValue(roundFixture());
    let resolveReveal: (r: RoundView) => void = () => {};
    revealRoundMock.mockImplementation(
      () => new Promise<RoundView>((res) => { resolveReveal = res; }),
    );
    const wrapper = await mountView(makeRouter());

    await btn(wrapper, '结束本轮并查看模型').trigger('click');
    await flushPromises();
    await btn(wrapper, '确认结束并查看模型').trigger('click');
    await flushPromises();
    expect(revealRoundMock).toHaveBeenCalledWith('round-1');

    wrapper.unmount();
    resolveReveal(revealedFixture());
    await flushPromises();
    // 组件已卸载，不抛错、无结果渲染
    expect(document.body.textContent ?? '').not.toContain('Model-L');
  });

  it('恢复空档（completedPairs=0、存在未投票已发组）也可提前结束并揭晓', async () => {
    startRoundMock.mockResolvedValue(
      roundFixture({ pair: undefined, completedPairs: 0, issuedPairs: 1, canContinue: true, message: '当前配对已被收回。' }),
    );
    revealRoundMock.mockResolvedValue(
      roundFixture({
        status: 'REVEALED',
        pair: undefined,
        results: [
          {
            pairId: 'pair-1',
            choice: null,
            votedAt: null,
            left: { available: true, submissionId: 'sub-l', model: 'Model-L', modelIdentityId: 'mi-l', previewUrl: null, textContent: null },
            right: { available: true, submissionId: 'sub-r', model: 'Model-R', modelIdentityId: 'mi-r', previewUrl: null, textContent: null },
          },
        ],
      }),
    );
    const wrapper = await mountView(makeRouter());

    const revealBtn = btn(wrapper, '结束本轮并查看模型');
    expect(revealBtn.attributes('disabled')).toBeUndefined();
    await revealBtn.trigger('click');
    await flushPromises();
    expect(revealRoundMock).toHaveBeenCalledWith('round-1');
    expect(wrapper.text()).toContain('未投票');
    expect(wrapper.find('a[href="/models/mi-l"]').exists()).toBe(true);
    wrapper.unmount();
  });

  it('本轮发完（canContinue=false 且 issuedPairs>0）：仅提供显式揭晓', async () => {
    startRoundMock.mockResolvedValue(roundFixture({ pair: undefined, canContinue: false, completedPairs: 5, issuedPairs: 5, message: '本轮五组已完成。' }));
    const wrapper = await mountView(makeRouter());

    expect(wrapper.text()).toContain('本轮配对已完成');
    expect(wrapper.text()).toContain('结束本轮并查看模型');
    expect(wrapper.text()).not.toContain('下一组');
    wrapper.unmount();
  });
});
