// @vitest-environment jsdom
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { mount, flushPromises } from '@vue/test-utils';
import AIInkMorph from '@/views/home/AIInkMorph.vue';

const mocks = vi.hoisted(() => ({ instances: [] as any[], reject: false, pending: false, resolve: null as null | (() => void) }));
vi.mock('@/views/home/aiInkEngine', () => ({
  AIInkEngine: class {
    select = vi.fn(); setPlaying = vi.fn(); destroy = vi.fn();
    constructor(_c: unknown, _s: unknown, public onState: (s: any) => void) { mocks.instances.push(this); }
    load() {
      if (mocks.reject) return Promise.reject(new Error('synthetic unavailable canvas'));
      if (mocks.pending) return new Promise<void>(resolve => { mocks.resolve = resolve; });
      return Promise.resolve();
    }
  },
}));
let reduced = false;
let change: (() => void) | undefined;
const remove = vi.fn();
beforeEach(() => {
  mocks.instances = []; mocks.reject = false; mocks.pending = false; mocks.resolve = null;
  reduced = false; change = undefined; remove.mockClear();
  vi.stubGlobal('matchMedia', () => ({
    get matches() { return reduced; },
    addEventListener: (_event: string, handler: () => void) => { change = handler; },
    removeEventListener: remove,
  }));
});
afterEach(() => vi.unstubAllGlobals());

describe('首页墨迹图标操作与降级', () => {
  it('只有图形点击区；依次切换四图标，手动选择保留轮播', async () => {
    const w = mount(AIInkMorph); await flushPromises();
    expect(w.findAll('button')).toHaveLength(1);
    expect(w.find('.ai-ink-caption').find('button').exists()).toBe(false);
    expect(w.attributes('data-renderer')).toBe('canvas');
    for (const id of ['claude', 'gemini', 'grok', 'gpt']) {
      await w.find('button').trigger('click');
      expect(w.attributes('data-logo')).toBe(id);
      expect(w.attributes('data-playing')).toBe('true');
    }
    expect(mocks.instances[0].select).toHaveBeenLastCalledWith(0);
    expect(mocks.instances[0].setPlaying).toHaveBeenCalledExactlyOnceWith(true);
    w.unmount(); expect(mocks.instances[0].destroy).toHaveBeenCalledOnce();
  });

  it('系统减少动态效果时不启动引擎；图形仍可点击切换', async () => {
    reduced = true;
    const w = mount(AIInkMorph); await flushPromises();
    expect(mocks.instances).toHaveLength(0);
    expect(w.attributes('data-renderer')).toBe('static');
    await w.find('button').trigger('click');
    expect(w.attributes('data-logo')).toBe('claude');
    expect(w.find('button').attributes('aria-label')).toContain('Gemini');
    w.unmount(); expect(remove).toHaveBeenCalledOnce();
  });

  it('图标加载失败降为静态图形，切换操作仍正常', async () => {
    mocks.reject = true;
    const w = mount(AIInkMorph); await flushPromises();
    expect(w.attributes('data-renderer')).toBe('static');
    expect(mocks.instances[0].destroy).toHaveBeenCalledOnce();
    await w.find('button').trigger('click');
    expect(w.attributes('data-logo')).toBe('claude');
    expect(w.attributes('data-playing')).toBe('false');
    w.unmount();
  });

  it('取消减少动态效果后从当前图标恢复轮播，不继承静态模式的暂停', async () => {
    reduced = true;
    const w = mount(AIInkMorph); await flushPromises();
    await w.find('button').trigger('click');
    reduced = false; change?.(); await flushPromises();
    expect(w.attributes('data-playing')).toBe('true');
    expect(w.attributes('data-renderer')).toBe('canvas');
    expect(mocks.instances[0].setPlaying).toHaveBeenCalledExactlyOnceWith(true);
    expect(mocks.instances[0].select).toHaveBeenCalledWith(1, true);
    reduced = true; change?.(); await flushPromises();
    expect(w.attributes('data-playing')).toBe('false');
    reduced = false; change?.(); await flushPromises();
    expect(mocks.instances[1].setPlaying).toHaveBeenCalledExactlyOnceWith(true);
    expect(w.attributes('data-playing')).toBe('true');
    w.unmount();
  });

  it('加载期间改变动态偏好，迟到的加载结果不得复活画布', async () => {
    mocks.pending = true;
    const w = mount(AIInkMorph); await flushPromises();
    reduced = true; change?.();
    mocks.resolve?.(); await flushPromises();
    expect(mocks.instances[0].destroy).toHaveBeenCalledOnce();
    expect(w.attributes('data-renderer')).toBe('static');
    expect(w.attributes('data-playing')).toBe('false');
    w.unmount();
  });

  it('快速切换保留最后选择，卸载后迟到的状态不再更新组件', async () => {
    mocks.pending = true;
    const w = mount(AIInkMorph); await flushPromises();
    for (let i = 0; i < 7; i++) await w.find('button').trigger('click');
    expect(w.attributes('data-logo')).toBe('grok');
    expect(mocks.instances[0].select).toHaveBeenLastCalledWith(3);
    w.unmount(); mocks.resolve?.(); await flushPromises();
    mocks.instances[0].onState({ index: 0, phase: 'formed' });
    expect(mocks.instances[0].destroy).toHaveBeenCalledOnce();
    expect(remove).toHaveBeenCalledOnce();
  });
});
