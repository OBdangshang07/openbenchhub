// @vitest-environment jsdom
/**
 * 单侧全屏与桌面尺寸预览（docs/COMPARISON_FULLSCREEN.md）前端纪律测试：
 * - 左右/各列入口仅扩大正确侧；iframe 保持同一 DOM 实例与同一 src（不重建不重载）；
 * - jsdom 无 Fullscreen API → 走页面覆盖层后备；原生成功/被拒绝/用户 Esc 三条路径
 *   分别验证；退出、卸载、作品切换均释放滚动锁/焦点/全局标记，不遗留；
 * - 固定视口（1280×800 / 1440×900）给 iframe 真实 CSS 尺寸 + 等比缩放/原始滚动；
 * - 文字稿有全屏阅读但无尺寸控件；纯文件/空内容无入口；未开启 prop 时行为不变；
 * - PairVoteView：展开不投票/不揭晓/不取详情；全屏期间方向键与 S 不产生选票，
 *   退出后恢复原快捷投票设置；匿名标题只写「左侧作品/右侧作品」；
 * - CompareView：各列均有入口，展开互不影响。
 */
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils';
import { defineComponent, h, nextTick } from 'vue';
import { createPinia, setActivePinia } from 'pinia';
import { createMemoryHistory, createRouter, type Router } from 'vue-router';
import BSubmissionPane from '@/components/bureau/BSubmissionPane.vue';
import PairVoteView from '@/views/PairVoteView.vue';
import CompareView from '@/views/CompareView.vue';
import { paneFullscreenActive } from '@/lib/pane-fullscreen';
import type { RoundView, SubmissionView } from '@/lib/types';

/* ---------- PairVoteView / CompareView 依赖 mock ---------- */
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
const getSubmissionMock = vi.fn();
vi.mock('@/lib/api/submissions', () => ({
  getSubmission: (id: string) => getSubmissionMock(id),
}));
vi.mock('@/lib/api/evaluations', () => ({
  listEvaluations: vi.fn(async () => []),
}));

function webArtifact(url = '/api/v1/assets/a/preview') {
  return { previewUrl: url, downloadableFileOnly: false };
}

function mountPane(props: Record<string, unknown>) {
  return mount(BSubmissionPane, { props, attachTo: document.body });
}

function expandBtn(wrapper: VueWrapper) {
  const b = wrapper.findAll('button').find((x) => x.text().includes('全屏查看'));
  expect(b, '「全屏查看」按钮应存在').toBeTruthy();
  return b!;
}

async function expand(wrapper: VueWrapper): Promise<void> {
  await expandBtn(wrapper).trigger('click');
  await flushPromises();
}

async function collapseViaButton(wrapper: VueWrapper): Promise<void> {
  const b = wrapper.findAll('button').find((x) => x.text().includes('退出全屏'));
  expect(b, '「退出全屏」按钮应存在').toBeTruthy();
  await b!.trigger('click');
  await flushPromises();
}

describe('BSubmissionPane 全屏与视口控件', () => {
  beforeEach(() => {
    setActivePinia(createPinia());
    document.body.style.overflow = '';
    document.body.classList.remove('pane-fs-open');
  });
  afterEach(() => {
    document.body.innerHTML = '';
    document.body.style.overflow = '';
    document.body.classList.remove('pane-fs-open');
    vi.unstubAllGlobals();
    vi.restoreAllMocks();
    // jsdom 无 Fullscreen API：恢复可能被打补丁的原型
    delete (HTMLElement.prototype as { requestFullscreen?: unknown }).requestFullscreen;
    delete (Document.prototype as { fullscreenEnabled?: unknown }).fullscreenEnabled;
    delete (Document.prototype as { fullscreenElement?: unknown }).fullscreenElement;
    delete (Document.prototype as { exitFullscreen?: unknown }).exitFullscreen;
  });

  it('jsdom 无 Fullscreen API → 页面覆盖层后备：展开/退出释放锁与焦点，iframe 实例与 src 不变', async () => {
    const wrapper = mountPane({ artifact: webArtifact(), fullscreenEnabled: true, sideLabel: '左侧作品' });
    const frameBefore = wrapper.find('iframe').element;
    expect(frameBefore.getAttribute('src')).toBe('/api/v1/assets/a/preview');
    expect(frameBefore.getAttribute('sandbox')).toBe('allow-scripts');
    expect(frameBefore.getAttribute('referrerpolicy')).toBe('no-referrer');
    const btn = expandBtn(wrapper).element as HTMLElement;
    btn.focus();

    await expand(wrapper);

    // 覆盖层态：fs-open + fs-fallback、对话框语义、标题标侧别、退出按钮可见
    expect(wrapper.classes()).toContain('fs-open');
    expect(wrapper.classes()).toContain('fs-fallback');
    expect(wrapper.attributes('role')).toBe('dialog');
    expect(wrapper.attributes('aria-modal')).toBe('true');
    expect(wrapper.find('.fs-title').text()).toContain('左侧作品');
    expect(wrapper.find('.fs-exit').exists()).toBe(true);
    // 滚动锁与动画禁用
    expect(document.body.style.overflow).toBe('hidden');
    expect(document.body.classList.contains('pane-fs-open')).toBe(true);
    expect(paneFullscreenActive.value).toBe(true);
    // 同一 iframe 节点、同一 src
    const frameAfter = wrapper.find('iframe').element;
    expect(frameAfter).toBe(frameBefore);
    expect(frameAfter.getAttribute('src')).toBe('/api/v1/assets/a/preview');
    // 焦点进入层内（退出按钮）
    expect(document.activeElement).toBe(wrapper.find('.fs-exit').element);

    await collapseViaButton(wrapper);
    expect(wrapper.classes()).not.toContain('fs-open');
    expect(document.body.style.overflow).toBe('');
    expect(document.body.classList.contains('pane-fs-open')).toBe(false);
    expect(paneFullscreenActive.value).toBe(false);
    // 焦点归还到展开按钮
    expect(document.activeElement).toBe(btn);
    // iframe 仍未重建
    expect(wrapper.find('iframe').element).toBe(frameBefore);
    wrapper.unmount();
  });

  it('覆盖层下 Escape（焦点在层内）直接退出', async () => {
    const wrapper = mountPane({ artifact: webArtifact(), fullscreenEnabled: true, sideLabel: '右侧作品' });
    await expand(wrapper);
    expect(wrapper.classes()).toContain('fs-fallback');
    await wrapper.trigger('keydown', { key: 'Escape' });
    await flushPromises();
    expect(wrapper.classes()).not.toContain('fs-open');
    expect(document.body.style.overflow).toBe('');
    expect(paneFullscreenActive.value).toBe(false);
    wrapper.unmount();
  });

  it('原生全屏成功：无 fs-fallback；用户 Esc（fullscreenchange）后正确清理', async () => {
    Object.defineProperty(Document.prototype, 'fullscreenEnabled', { value: true, configurable: true });
    let fsElement: Element | null = null;
    Object.defineProperty(Document.prototype, 'fullscreenElement', { get: () => fsElement, configurable: true });
    (HTMLElement.prototype as { requestFullscreen?: unknown }).requestFullscreen = vi.fn(function (this: Element) {
      fsElement = this;
      return Promise.resolve();
    });
    (Document.prototype as { exitFullscreen?: unknown }).exitFullscreen = vi.fn(() => {
      fsElement = null;
      document.dispatchEvent(new Event('fullscreenchange'));
      return Promise.resolve();
    });

    const wrapper = mountPane({ artifact: webArtifact(), fullscreenEnabled: true, sideLabel: '左侧作品' });
    await expand(wrapper);
    expect(wrapper.classes()).toContain('fs-open');
    expect(wrapper.classes()).not.toContain('fs-fallback');
    expect(document.body.style.overflow).toBe('hidden');

    // 用户按 Esc：浏览器退出全屏并派发 fullscreenchange（不经过组件按钮）
    fsElement = null;
    document.dispatchEvent(new Event('fullscreenchange'));
    await flushPromises();
    expect(wrapper.classes()).not.toContain('fs-open');
    expect(document.body.style.overflow).toBe('');
    expect(document.body.classList.contains('pane-fs-open')).toBe(false);
    expect(paneFullscreenActive.value).toBe(false);
    wrapper.unmount();
  });

  it('原生请求被拒绝 → 页面覆盖层后备，仍可正常退出', async () => {
    Object.defineProperty(Document.prototype, 'fullscreenEnabled', { value: true, configurable: true });
    (HTMLElement.prototype as { requestFullscreen?: unknown }).requestFullscreen =
      vi.fn(() => Promise.reject(new Error('denied')));

    const wrapper = mountPane({ artifact: webArtifact(), fullscreenEnabled: true, sideLabel: '左侧作品' });
    await expand(wrapper);
    expect(wrapper.classes()).toContain('fs-open');
    expect(wrapper.classes()).toContain('fs-fallback');
    await collapseViaButton(wrapper);
    expect(paneFullscreenActive.value).toBe(false);
    wrapper.unmount();
  });

  it('作品切换：展开中换作品即收起并复位显示尺寸，不留滚动锁', async () => {
    const wrapper = mountPane({ artifact: webArtifact(), fullscreenEnabled: true, sideLabel: '左侧作品' });
    await expand(wrapper);
    await wrapper.find('select[aria-label="显示尺寸"]').setValue('desktop1280');
    expect(wrapper.classes()).toContain('fs-open');

    await wrapper.setProps({ artifact: webArtifact('/api/v1/assets/b/preview') });
    await flushPromises();
    expect(wrapper.classes()).not.toContain('fs-open');
    expect(document.body.style.overflow).toBe('');
    expect(paneFullscreenActive.value).toBe(false);
    // 显示尺寸复位为自适应窗口
    expect((wrapper.find('select[aria-label="显示尺寸"]').element as HTMLSelectElement).value).toBe('auto');
    // src 更新为新作品，仍是同一 iframe 元素
    expect(wrapper.find('iframe').attributes('src')).toBe('/api/v1/assets/b/preview');
    wrapper.unmount();
  });

  it('展开中卸载：释放滚动锁/全局标记，不遗留', async () => {
    const wrapper = mountPane({ artifact: webArtifact(), fullscreenEnabled: true, sideLabel: '左侧作品' });
    await expand(wrapper);
    expect(paneFullscreenActive.value).toBe(true);
    wrapper.unmount();
    expect(document.body.style.overflow).toBe('');
    expect(document.body.classList.contains('pane-fs-open')).toBe(false);
    expect(paneFullscreenActive.value).toBe(false);
  });

  it('页面最多一份展开：展开第二栏时第一栏被收起', async () => {
    const Host = defineComponent({
      components: { BSubmissionPane },
      setup: () => () => [
        h(BSubmissionPane, { artifact: webArtifact('/a'), fullscreenEnabled: true, sideLabel: '左侧作品' }),
        h(BSubmissionPane, { artifact: webArtifact('/b'), fullscreenEnabled: true, sideLabel: '右侧作品' }),
      ],
    });
    const wrapper = mount(Host, { attachTo: document.body });
    const panes = wrapper.findAllComponents(BSubmissionPane);
    await expand(panes[0]);
    expect(panes[0].classes()).toContain('fs-open');

    await expand(panes[1]);
    await flushPromises();
    expect(panes[0].classes()).not.toContain('fs-open');
    expect(panes[1].classes()).toContain('fs-open');
    expect(panes[1].find('.fs-title').text()).toContain('右侧作品');
    expect(paneFullscreenActive.value).toBe(true);
    wrapper.unmount();
    expect(paneFullscreenActive.value).toBe(false);
  });

  it('固定视口：iframe 拿真实 CSS 尺寸；适合窗口等比缩放；原始大小面板内滚动', async () => {
    // jsdom 无 ResizeObserver：注入桩并固定 stage 可用空间 640×400
    let roCb: (() => void) | null = null;
    class MockRO {
      constructor(cb: ResizeObserverCallback) { roCb = () => cb([], this as unknown as ResizeObserver); }
      observe() {}
      disconnect() {}
      unobserve() {}
    }
    vi.stubGlobal('ResizeObserver', MockRO);

    const wrapper = mountPane({ artifact: webArtifact(), fullscreenEnabled: true, sideLabel: '左侧作品' });
    const stageEl = wrapper.find('.pane-stage').element as HTMLElement;
    Object.defineProperty(stageEl, 'clientWidth', { value: 640, configurable: true });
    Object.defineProperty(stageEl, 'clientHeight', { value: 400, configurable: true });

    await wrapper.find('select[aria-label="显示尺寸"]').setValue('desktop1280');
    roCb?.();
    await nextTick();

    // iframe 真实视口 1280×800，等比缩放 0.5 → 外盒 640×400
    const frame = wrapper.find('iframe');
    expect(frame.attributes('style')).toContain('width: 1280px');
    expect(frame.attributes('style')).toContain('height: 800px');
    expect(frame.attributes('style')).toContain('scale(0.5)');
    const scaler = wrapper.find('.vp-scaler');
    expect(scaler.attributes('style')).toContain('width: 640px');
    expect(scaler.attributes('style')).toContain('height: 400px');
    expect(wrapper.find('.pane-stage').classes()).toContain('stage-fit');

    // 原始大小：不缩放，面板内滚动
    await wrapper.find('select[aria-label="缩放方式"]').setValue('actual');
    expect(wrapper.find('.pane-stage').classes()).toContain('stage-actual');
    expect(wrapper.find('iframe').attributes('style')).toContain('scale(1)');
    expect(wrapper.find('.vp-scaler').attributes('style')).toContain('width: 1280px');

    // 切回自适应：恢复流体尺寸
    await wrapper.find('select[aria-label="显示尺寸"]').setValue('auto');
    expect(wrapper.find('.pane-stage').classes()).not.toContain('stage-fixed');
    expect(wrapper.find('iframe').attributes('style') ?? '').not.toContain('1280px');
    // iframe 节点全程未变
    expect(wrapper.find('iframe').element).toBe(frame.element);
    wrapper.unmount();
  });

  it('全屏工具栏完整提供显示尺寸选择（含适合窗口/原始大小）', async () => {
    const wrapper = mountPane({ artifact: webArtifact(), fullscreenEnabled: true, sideLabel: '左侧作品' });
    await expand(wrapper);
    const chips = wrapper.findAll('.fs-controls .tab-chip').map((c) => c.text());
    expect(chips).toContain('自适应窗口');
    expect(chips).toContain('桌面 1280×800');
    expect(chips).toContain('宽屏 1440×900');
    // 固定尺寸后出现缩放选择
    const wide = wrapper.findAll('.fs-controls .tab-chip').find((c) => c.text() === '宽屏 1440×900');
    await wide!.trigger('click');
    const chips2 = wrapper.findAll('.fs-controls .tab-chip').map((c) => c.text());
    expect(chips2).toContain('适合窗口');
    expect(chips2).toContain('原始大小');
    expect(wrapper.find('iframe').attributes('style')).toContain('width: 1440px');
    expect(wrapper.find('iframe').attributes('style')).toContain('height: 900px');
    wrapper.unmount();
  });

  it('文字稿：有全屏阅读入口，无网页尺寸控件；展开后仍是同一 scroller', async () => {
    const wrapper = mountPane({ artifact: { textContent: '正文内容', downloadableFileOnly: false }, fullscreenEnabled: true, sideLabel: '左侧作品' });
    expect(expandBtn(wrapper).exists()).toBe(true);
    expect(wrapper.find('select[aria-label="显示尺寸"]').exists()).toBe(false);
    const scrollerBefore = wrapper.find('.pane-text').element;

    await expand(wrapper);
    expect(wrapper.classes()).toContain('fs-open');
    expect(wrapper.find('.fs-title').text()).toContain('左侧作品');
    expect(wrapper.find('.fs-controls').exists()).toBe(false);
    // 文本阅读栏节点不变（CompareView 同步滚动暴露的 scroller 保持稳定）
    expect(wrapper.find('.pane-text').element).toBe(scrollerBefore);
    expect((wrapper.vm as unknown as { scroller: HTMLElement | null }).scroller).toBe(scrollerBefore);
    wrapper.unmount();
  });

  it('纯文件 / 空内容：不显示无效入口，且保持固有高度（无固定高度类）', async () => {
    const fileOnly = mountPane({ artifact: { downloadableFileOnly: true }, fullscreenEnabled: true, sideLabel: '左侧作品' });
    expect(fileOnly.findAll('button').some((b) => b.text().includes('全屏查看'))).toBe(false);
    expect(fileOnly.text()).toContain('纯文件产物');
    expect(fileOnly.find('.pane-stage').classes()).not.toContain('stage-framed');
    fileOnly.unmount();

    const empty = mountPane({ artifact: null, fullscreenEnabled: true, sideLabel: '左侧作品' });
    expect(empty.findAll('button').some((b) => b.text().includes('全屏查看'))).toBe(false);
    expect(empty.text()).toContain('暂无数据');
    expect(empty.find('.pane-stage').classes()).not.toContain('stage-framed');
    empty.unmount();
  });

  it('未开启 fullscreenEnabled：保持原有行为（无工具行），网页栏仍占固定高度', () => {
    const wrapper = mountPane({ artifact: webArtifact() });
    expect(wrapper.find('.pane-tools').exists()).toBe(false);
    expect(wrapper.findAll('button').map(button => button.text())).toEqual(['重新载入预览']);
    expect(wrapper.find('.pane-stage').classes()).toContain('stage-framed');
    wrapper.unmount();
  });

  it('背景 inert：展开时祖先链外兄弟置 inert（保留原值），退出/卸载恢复', async () => {
    const Host = defineComponent({
      components: { BSubmissionPane },
      setup: () => () => h('div', { class: 'host' }, [
        h('button', { class: 'bg-btn' }, '背景按钮'),
        h('span', { class: 'pre-inert', inert: '' }, '原本 inert'),
        h(BSubmissionPane, { artifact: webArtifact(), fullscreenEnabled: true, sideLabel: '左侧作品' }),
      ]),
    });
    const wrapper = mount(Host, { attachTo: document.body });
    const pane = wrapper.findComponent(BSubmissionPane);
    const bgBtn = wrapper.find('.bg-btn').element as HTMLElement;
    const preInert = wrapper.find('.pre-inert').element as HTMLElement;

    await expand(pane);
    // 背景被 inert，本栏自身与祖先不被 inert
    expect(bgBtn.hasAttribute('inert')).toBe(true);
    expect(preInert.hasAttribute('inert')).toBe(true);
    expect(pane.element.hasAttribute('inert')).toBe(false);
    expect((wrapper.find('.host').element as HTMLElement).hasAttribute('inert')).toBe(false);

    await collapseViaButton(pane);
    // 恢复：后加的 inert 移除，原本 inert 的元素保持 inert
    expect(bgBtn.hasAttribute('inert')).toBe(false);
    expect(preInert.hasAttribute('inert')).toBe(true);
    wrapper.unmount();
  });

  it('focusin 守卫：背景被程序化聚焦时焦点拉回层内退出按钮', async () => {
    const Host = defineComponent({
      components: { BSubmissionPane },
      setup: () => () => h('div', [
        h('button', { class: 'bg-btn' }, '背景按钮'),
        h(BSubmissionPane, { artifact: webArtifact(), fullscreenEnabled: true, sideLabel: '左侧作品' }),
      ]),
    });
    const wrapper = mount(Host, { attachTo: document.body });
    const pane = wrapper.findComponent(BSubmissionPane);
    await expand(pane);

    // jsdom 不强制执行 inert：模拟背景控件重新获得焦点
    (wrapper.find('.bg-btn').element as HTMLElement).focus();
    await flushPromises();
    expect(document.activeElement).toBe(pane.find('.fs-exit').element);

    await collapseViaButton(pane);
    wrapper.unmount();
  });

  it('等价 artifact 对象重建：不收起、不复位显示尺寸、iframe 不换节点', async () => {
    const wrapper = mountPane({ artifact: webArtifact(), fullscreenEnabled: true, sideLabel: '左侧作品' });
    const frameBefore = wrapper.find('iframe').element;
    await expand(wrapper);
    await wrapper.find('select[aria-label="显示尺寸"]').setValue('wide1440');
    expect(wrapper.classes()).toContain('fs-open');

    // 父级重建等价对象（CompareView 每次渲染都会新建 artifact）
    await wrapper.setProps({ artifact: webArtifact() });
    await flushPromises();
    expect(wrapper.classes()).toContain('fs-open');
    expect(wrapper.find('iframe').element).toBe(frameBefore);
    expect(wrapper.findAll('select[aria-label="显示尺寸"]')[0].element as HTMLSelectElement).toHaveProperty('value', 'wide1440');

    // 真实换源才收起
    await wrapper.setProps({ artifact: webArtifact('/api/v1/assets/c/preview') });
    await flushPromises();
    expect(wrapper.classes()).not.toContain('fs-open');
    wrapper.unmount();
  });

  it('requestFullscreen 待定期间收起：迟到的 resolve 作废并退出误得的全屏', async () => {
    Object.defineProperty(Document.prototype, 'fullscreenEnabled', { value: true, configurable: true });
    let fsElement: Element | null = null;
    Object.defineProperty(Document.prototype, 'fullscreenElement', { get: () => fsElement, configurable: true });
    const exitFs = vi.fn(() => {
      fsElement = null;
      document.dispatchEvent(new Event('fullscreenchange'));
      return Promise.resolve();
    });
    (Document.prototype as { exitFullscreen?: unknown }).exitFullscreen = exitFs;
    let resolveReq!: () => void;
    (HTMLElement.prototype as { requestFullscreen?: unknown }).requestFullscreen = vi.fn(function (this: Element) {
      return new Promise<void>((res) => {
        resolveReq = () => { fsElement = this; res(); };
      });
    });

    const wrapper = mountPane({ artifact: webArtifact(), fullscreenEnabled: true, sideLabel: '左侧作品' });
    await expandBtn(wrapper).trigger('click');
    await flushPromises();
    expect(wrapper.classes()).toContain('fs-open');

    // 请求仍待定即收起（fallback 路径同步收尾）
    await collapseViaButton(wrapper);
    expect(wrapper.classes()).not.toContain('fs-open');
    expect(document.body.style.overflow).toBe('');

    // 迟到的 resolve：作废并退出误得的全屏，状态不被复活
    resolveReq();
    await flushPromises();
    expect(exitFs).toHaveBeenCalled();
    expect(wrapper.classes()).not.toContain('fs-open');
    expect(document.body.style.overflow).toBe('');
    expect(paneFullscreenActive.value).toBe(false);
    wrapper.unmount();
  });

  it('requestFullscreen 待定期间收起后又被拒绝：静默作废，不抛错、不恢复状态', async () => {
    Object.defineProperty(Document.prototype, 'fullscreenEnabled', { value: true, configurable: true });
    let fsElement: Element | null = null;
    Object.defineProperty(Document.prototype, 'fullscreenElement', { get: () => fsElement, configurable: true });
    const exitFs = vi.fn(() => Promise.resolve());
    (Document.prototype as { exitFullscreen?: unknown }).exitFullscreen = exitFs;
    let rejectReq!: (e: unknown) => void;
    (HTMLElement.prototype as { requestFullscreen?: unknown }).requestFullscreen = vi.fn(
      () => new Promise<void>((_res, rej) => { rejectReq = rej; }),
    );

    const wrapper = mountPane({ artifact: webArtifact(), fullscreenEnabled: true, sideLabel: '左侧作品' });
    await expandBtn(wrapper).trigger('click');
    await flushPromises();
    await collapseViaButton(wrapper);
    expect(wrapper.classes()).not.toContain('fs-open');

    rejectReq(new Error('denied'));
    await flushPromises();
    expect(exitFs).not.toHaveBeenCalled();
    expect(wrapper.classes()).not.toContain('fs-open');
    expect(document.body.style.overflow).toBe('');
    expect(paneFullscreenActive.value).toBe(false);
    wrapper.unmount();
  });

  it('两栏交接（旧栏原生退出异步收尾）：不撤销新栏的背景锁与全局标记', async () => {
    Object.defineProperty(Document.prototype, 'fullscreenEnabled', { value: true, configurable: true });
    let fsElement: Element | null = null;
    Object.defineProperty(Document.prototype, 'fullscreenElement', { get: () => fsElement, configurable: true });
    (HTMLElement.prototype as { requestFullscreen?: unknown }).requestFullscreen = vi.fn(function (this: Element) {
      fsElement = this;
      return Promise.resolve();
    });
    let resolveExit!: () => void;
    const exitFs = vi.fn(() => new Promise<void>((res) => {
      resolveExit = () => {
        // 此时新栏已接管全屏：旧栏退出不得清空 fullscreenElement
        document.dispatchEvent(new Event('fullscreenchange'));
        res();
      };
    }));
    (Document.prototype as { exitFullscreen?: unknown }).exitFullscreen = exitFs;

    const Host = defineComponent({
      components: { BSubmissionPane },
      setup: () => () => h('div', [
        h(BSubmissionPane, { artifact: webArtifact('/a'), fullscreenEnabled: true, sideLabel: '左侧作品' }),
        h(BSubmissionPane, { artifact: webArtifact('/b'), fullscreenEnabled: true, sideLabel: '右侧作品' }),
      ]),
    });
    const wrapper = mount(Host, { attachTo: document.body });
    const panes = wrapper.findAllComponents(BSubmissionPane);

    await expand(panes[0]);
    expect(panes[0].classes()).toContain('fs-open');
    expect(panes[0].classes()).not.toContain('fs-fallback');
    expect(fsElement).toBe(panes[0].element);

    // 展开第二栏：第一栏的 exitFullscreen 保持待定（模拟异步收尾）
    await expand(panes[1]);
    expect(exitFs).toHaveBeenCalled();
    expect(panes[0].classes()).not.toContain('fs-open');
    expect(panes[1].classes()).toContain('fs-open');
    // 交接期间滚动锁/全局标记不中断
    expect(document.body.style.overflow).toBe('hidden');
    expect(document.body.classList.contains('pane-fs-open')).toBe(true);
    expect(paneFullscreenActive.value).toBe(true);
    // inert 所有权已移交：第二栏不 inert，第一栏被 inert
    expect(panes[1].element.hasAttribute('inert')).toBe(false);
    expect(panes[0].element.hasAttribute('inert')).toBe(true);

    // 旧栏的迟到收尾：fullscreenchange 到达，不得撤销新栏状态
    resolveExit();
    await flushPromises();
    expect(panes[1].classes()).toContain('fs-open');
    expect(document.body.style.overflow).toBe('hidden');
    expect(document.body.classList.contains('pane-fs-open')).toBe(true);
    expect(paneFullscreenActive.value).toBe(true);

    // 新栏退出后全部释放
    await collapseViaButton(panes[1]);
    expect(document.body.style.overflow).toBe('');
    expect(paneFullscreenActive.value).toBe(false);
    expect(panes[0].element.hasAttribute('inert')).toBe(false);
    wrapper.unmount();
  });

  it('窄屏工具栏：退出按钮与标题同排在前，尺寸控件提供紧凑下拉（选项与内嵌一致）', async () => {
    const wrapper = mountPane({ artifact: webArtifact(), fullscreenEnabled: true, sideLabel: '左侧作品' });
    await expand(wrapper);
    const bar = wrapper.find('.fs-bar');
    const kids = Array.from(bar.element.children);
    expect(kids[0].classList.contains('fs-title')).toBe(true);
    expect(kids[1].classList.contains('fs-exit')).toBe(true);

    const fsSelect = bar.find('.fs-select select[aria-label="显示尺寸"]');
    expect(fsSelect.exists()).toBe(true);
    const options = fsSelect.findAll('option').map((o) => o.text());
    expect(options).toEqual(['自适应窗口', '桌面 1280×800', '宽屏 1440×900', '手机 390×844']);

    // 选固定尺寸后紧凑缩放下拉出现
    await fsSelect.setValue('desktop1280');
    const fitSelect = bar.find('.fs-select select[aria-label="缩放方式"]');
    expect(fitSelect.exists()).toBe(true);
    expect(fitSelect.findAll('option').map((o) => o.text())).toEqual(['适合窗口', '原始大小']);
    await fsSelect.setValue('mobile390');
    expect(wrapper.find('iframe').attributes('style')).toContain('width: 390px');
    expect(wrapper.find('iframe').attributes('style')).toContain('height: 844px');
    wrapper.unmount();
  });
});

/* ---------- PairVoteView 集成 ---------- */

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
    pair: {
      id: 'pair-1',
      versionId: 'ver-1',
      expiresAt: '2026-09-26T12:00:00Z',
      left: { previewUrl: '/api/v1/assets/l/preview', downloadableFileOnly: false },
      right: { textContent: '右侧作品内容', downloadableFileOnly: false },
      rankingEligible: true,
    },
    results: [],
    ...over,
  };
}

function pairsRouter() {
  return createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/versions/:id/pairs', name: 'pairs', component: PairVoteView },
      { path: '/explore', name: 'explore', component: { template: '<div />' } },
      { path: '/b/:slug/v/:number', name: 'benchmark-version', component: { template: '<div />' } },
      { path: '/login', name: 'login', component: { template: '<div />' } },
    ],
  });
}

async function mountPairs(router: Router): Promise<VueWrapper> {
  await router.push('/versions/ver-1/pairs');
  const wrapper = mount(PairVoteView, { global: { plugins: [router] }, attachTo: document.body });
  await flushPromises();
  return wrapper;
}

function keydown(key: string): void {
  window.dispatchEvent(new KeyboardEvent('keydown', { key }));
}

describe('PairVoteView 单侧全屏集成', () => {
  beforeEach(() => {
    setActivePinia(createPinia());
    for (const m of [startRoundMock, getRoundMock, nextRoundMock, revealRoundMock, votePairMock]) m.mockReset();
    document.body.style.overflow = '';
    document.body.classList.remove('pane-fs-open');
  });
  afterEach(() => {
    document.body.innerHTML = '';
    document.body.style.overflow = '';
    document.body.classList.remove('pane-fs-open');
  });

  it('左右入口仅扩大正确侧：同一 iframe 不重建；匿名标题无身份；展开不投票/不揭晓/不取详情', async () => {
    startRoundMock.mockResolvedValue(roundFixture());
    const wrapper = await mountPairs(pairsRouter());
    const panes = wrapper.findAll('.pair-pane');
    expect(panes.length).toBe(2);
    const leftPane = panes[0];
    const rightPane = panes[1];
    const frameBefore = leftPane.find('iframe').element;

    await expandBtn(leftPane).trigger('click');
    await flushPromises();

    // 仅左侧展开；右侧原样
    expect(leftPane.find('.b-submission-pane').classes()).toContain('fs-open');
    expect(rightPane.find('.b-submission-pane').classes()).not.toContain('fs-open');
    // 匿名标题只写侧别，不含身份信息
    expect(leftPane.find('.fs-title').text()).toBe('左侧作品 · 全屏查看');
    expect(leftPane.text()).not.toContain('Model');
    // iframe 同一节点、同一匿名预览 URL
    expect(leftPane.find('iframe').element).toBe(frameBefore);
    expect(leftPane.find('iframe').attributes('src')).toBe('/api/v1/assets/l/preview');
    // 只扩展视图：不投票、不揭晓、不同步、不换组
    expect(votePairMock).not.toHaveBeenCalled();
    expect(revealRoundMock).not.toHaveBeenCalled();
    expect(getRoundMock).not.toHaveBeenCalled();
    expect(nextRoundMock).not.toHaveBeenCalled();

    await collapseViaButton(leftPane);
    expect(leftPane.find('.b-submission-pane').classes()).not.toContain('fs-open');
    expect(leftPane.find('iframe').element).toBe(frameBefore);
    wrapper.unmount();
  });

  it('全屏期间方向键与 S 不产生选票；退出后恢复原快捷投票设置', async () => {
    startRoundMock.mockResolvedValue(roundFixture());
    votePairMock.mockResolvedValue({ pairId: 'pair-1', choice: 'LEFT', votedAt: '2026-09-26T01:00:00Z', roundId: 'round-1' });
    const wrapper = await mountPairs(pairsRouter());

    // 勾选快捷投票
    const checkbox = wrapper.find('.keyboard-option input[type="checkbox"]');
    await checkbox.setValue(true);

    const leftPane = wrapper.findAll('.pair-pane')[0];
    await expandBtn(leftPane).trigger('click');
    await flushPromises();
    expect(paneFullscreenActive.value).toBe(true);

    // 全屏期间：方向键 / S / Escape 均不得产生选票
    keydown('ArrowLeft');
    keydown('ArrowRight');
    keydown('ArrowDown');
    keydown('s');
    keydown('Escape');
    await flushPromises();
    expect(votePairMock).not.toHaveBeenCalled();

    // 退出后恢复原设置：方向键重新生效
    await collapseViaButton(leftPane);
    expect(paneFullscreenActive.value).toBe(false);
    keydown('ArrowLeft');
    await flushPromises();
    expect(votePairMock).toHaveBeenCalledWith('pair-1', { choice: 'LEFT' });
    wrapper.unmount();
  });

  it('换组：展开中切到新配对即收起，不留滚动锁', async () => {
    startRoundMock.mockResolvedValue(
      roundFixture({ vote: { pairId: 'pair-1', choice: 'LEFT', votedAt: '2026-09-26T01:00:00Z', roundId: 'round-1' } }),
    );
    nextRoundMock.mockResolvedValue(
      roundFixture({
        completedPairs: 1,
        issuedPairs: 2,
        pair: { id: 'pair-2', versionId: 'ver-1', expiresAt: '2026-09-26T12:30:00Z', left: { previewUrl: '/api/v1/assets/l2/preview', downloadableFileOnly: false }, right: { textContent: '新右', downloadableFileOnly: false }, rankingEligible: true },
      }),
    );
    const wrapper = await mountPairs(pairsRouter());
    const leftPane = wrapper.findAll('.pair-pane')[0];
    await expandBtn(leftPane).trigger('click');
    await flushPromises();
    expect(paneFullscreenActive.value).toBe(true);

    const next = wrapper.findAll('button').find((b) => b.text().includes('下一组'));
    await next!.trigger('click');
    await flushPromises();
    expect(wrapper.text()).toContain('第 2 / 5 组');
    expect(paneFullscreenActive.value).toBe(false);
    expect(document.body.style.overflow).toBe('');
    expect(wrapper.find('.b-submission-pane.fs-open').exists()).toBe(false);
    wrapper.unmount();
  });
});

/* ---------- CompareView 集成 ---------- */

function compareRouter() {
  return createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/versions/:id/compare', name: 'compare', component: CompareView },
      { path: '/explore', name: 'explore', component: { template: '<div />' } },
      { path: '/b/:slug/v/:number', name: 'benchmark-version', component: { template: '<div />' } },
      { path: '/submissions/:id', name: 'submission-detail', component: { template: '<div />' } },
    ],
  });
}

function submissionFixture(id: string, model: string, url: string): SubmissionView {
  return {
    id,
    versionId: 'ver-1',
    status: 'SEALED',
    previewUrl: url,
    textContent: null,
    asset: null,
    run: { model, provider: 'demo', harness: 'demo-harness', harnessVersion: '1.0' },
  } as unknown as SubmissionView;
}

describe('CompareView 各列全屏入口', () => {
  beforeEach(() => {
    setActivePinia(createPinia());
    getSubmissionMock.mockReset();
    document.body.style.overflow = '';
    document.body.classList.remove('pane-fs-open');
  });
  afterEach(() => {
    document.body.innerHTML = '';
    document.body.style.overflow = '';
    document.body.classList.remove('pane-fs-open');
  });

  it('各列均有入口；展开第一列不影响第二列；标题含公开模型名', async () => {
    getSubmissionMock.mockImplementation(async (id: string) =>
      submissionFixture(id, id === 's1' ? 'Model-A' : 'Model-B', `/api/v1/assets/${id}/preview`));
    const router = compareRouter();
    await router.push('/versions/ver-1/compare?ids=s1,s2');
    const wrapper = mount(CompareView, { global: { plugins: [router] }, attachTo: document.body });
    await flushPromises();

    const cols = wrapper.findAll('.compare-col');
    expect(cols.length).toBe(2);
    expect(cols[0].findAll('button').some((b) => b.text().includes('全屏查看'))).toBe(true);
    expect(cols[1].findAll('button').some((b) => b.text().includes('全屏查看'))).toBe(true);

    await expandBtn(cols[0]).trigger('click');
    await flushPromises();
    expect(cols[0].find('.b-submission-pane').classes()).toContain('fs-open');
    expect(cols[1].find('.b-submission-pane').classes()).not.toContain('fs-open');
    expect(cols[0].find('.fs-title').text()).toContain('Model-A');

    wrapper.unmount();
    expect(document.body.style.overflow).toBe('');
    expect(paneFullscreenActive.value).toBe(false);
  });
});
