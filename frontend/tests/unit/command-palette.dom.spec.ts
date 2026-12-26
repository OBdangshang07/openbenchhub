// @vitest-environment jsdom
/**
 * 全站搜索面板：
 * - 旧检索词的远程结果在输入变化后立即失效，回车不得打开旧结果（检查点复现场景）；
 * - 新检索结果返回后才可激活，且属于当前输入；
 * - ↑/↓ 循环高亮，Escape 关闭；页面跳转项按登录身份过滤；快捷键判定不劫持输入框中的「/」。
 */
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils';
import { createPinia, setActivePinia } from 'pinia';
import { createMemoryHistory, createRouter, type Router } from 'vue-router';
import CommandPalette from '@/components/shell/CommandPalette.vue';
import { PAGE_INDEX, closePalette, isPaletteShortcut, matchPages, moveIndex, openPalette, paletteOpen, visibleTo } from '@/lib/palette';

const listBenchmarksMock = vi.fn();
const listModelsMock = vi.fn();
vi.mock('@/lib/api/benchmarks', () => ({ listBenchmarks: (...a: unknown[]) => listBenchmarksMock(...a) }));
vi.mock('@/lib/api/modelIdentities', () => ({ listModelIdentities: (...a: unknown[]) => listModelsMock(...a) }));

const Stub = { template: '<div />' };
function makeRouter(): Router {
  return createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/', component: Stub },
      { path: '/explore', name: 'explore', component: Stub },
      { path: '/b/:slug', name: 'benchmark-detail', component: Stub },
      { path: '/models/:id', name: 'model-detail', component: Stub },
      { path: '/:p(.*)*', component: Stub },
    ],
  });
}

let wrapper: VueWrapper | undefined;
async function mountPalette(router: Router): Promise<VueWrapper> {
  await router.push('/');
  await router.isReady();
  wrapper = mount(CommandPalette, { global: { plugins: [router], stubs: { teleport: true, transition: false } }, attachTo: document.body });
  openPalette();
  await flushPromises();
  return wrapper;
}

const input = () => wrapper!.get('input[role="combobox"]');

describe('CommandPalette 检索结果与当前输入一致', () => {
  beforeEach(() => {
    setActivePinia(createPinia());
    vi.useFakeTimers();
    listBenchmarksMock.mockReset();
    listModelsMock.mockReset();
    listModelsMock.mockResolvedValue({ items: [] });
    listBenchmarksMock.mockImplementation(async ({ q }: { q: string }) => ({
      items: q === 'math' ? [{ slug: 'example-structured-math', title: '多题数学与单位（示例）', category: 'MATH', number: '1.0.0' }] : [],
    }));
  });
  afterEach(() => {
    closePalette();
    wrapper?.unmount();
    wrapper = undefined;
    vi.useRealTimers();
    paletteOpen.value = false;
  });

  it('改写检索词后立即回车：不打开上一检索词的基准结果，而是按当前输入检索', async () => {
    const router = makeRouter();
    await mountPalette(router);
    await input().setValue('math');
    await vi.advanceTimersByTimeAsync(200);
    await flushPromises();
    expect(wrapper!.find('a[href="/b/example-structured-math"]').exists()).toBe(true);

    const fresh = 'checkpoint-query-with-no-matches-20261006';
    await input().setValue(fresh);
    // 旧结果在防抖到期前就已退出列表
    expect(wrapper!.find('a[href="/b/example-structured-math"]').exists()).toBe(false);
    await input().trigger('keydown', { key: 'Enter' });
    await flushPromises();
    expect(router.currentRoute.value.path).toBe('/explore');
    expect(router.currentRoute.value.query.q).toBe(fresh);
  });

  it('新结果返回后才可激活，且属于当前输入', async () => {
    const router = makeRouter();
    await mountPalette(router);
    await input().setValue('ma');
    await vi.advanceTimersByTimeAsync(200);
    await flushPromises();
    await input().setValue('math');
    await vi.advanceTimersByTimeAsync(200);
    await flushPromises();
    const options = wrapper!.findAll('[role="option"]');
    expect(options[0]!.attributes('href')).toBe('/b/example-structured-math');
    expect(options[0]!.attributes('aria-selected')).toBe('true');
    await input().trigger('keydown', { key: 'Enter' });
    await flushPromises();
    expect(router.currentRoute.value.path).toBe('/b/example-structured-math');
  });

  it('慢响应迟到：旧检索词的响应不会写入当前列表', async () => {
    let resolveSlow!: (v: unknown) => void;
    listBenchmarksMock.mockImplementationOnce(() => new Promise((r) => { resolveSlow = r; }));
    const router = makeRouter();
    await mountPalette(router);
    await input().setValue('math');
    await vi.advanceTimersByTimeAsync(200);
    await input().setValue('other');
    await vi.advanceTimersByTimeAsync(200);
    await flushPromises();
    resolveSlow({ items: [{ slug: 'example-structured-math', title: '旧结果', category: 'MATH', number: '1.0.0' }] });
    await flushPromises();
    expect(wrapper!.text()).not.toContain('旧结果');
  });

  it('↑/↓ 循环移动高亮，Escape 关闭面板', async () => {
    const router = makeRouter();
    await mountPalette(router);
    await input().setValue('排行');
    await vi.advanceTimersByTimeAsync(200);
    await flushPromises();
    const count = wrapper!.findAll('[role="option"]').length;
    expect(count).toBeGreaterThan(1);
    await input().trigger('keydown', { key: 'ArrowUp' });
    expect(wrapper!.findAll('[role="option"]')[count - 1]!.attributes('aria-selected')).toBe('true');
    await input().trigger('keydown', { key: 'ArrowDown' });
    expect(wrapper!.findAll('[role="option"]')[0]!.attributes('aria-selected')).toBe('true');
    await input().trigger('keydown', { key: 'Escape' });
    expect(paletteOpen.value).toBe(false);
  });
});

describe('palette 纯逻辑', () => {
  it('matchPages：名称前缀优先，其次包含与检索词', () => {
    const out = matchPages('排行', PAGE_INDEX).map((p) => p.to);
    expect(out[0]).toBe('/rankings');
    expect(matchPages('', PAGE_INDEX)).toEqual([]);
    expect(matchPages('leaderboard', PAGE_INDEX)[0]!.to).toBe('/rankings');
  });
  it('visibleTo：访客看不到个人与管理入口，登录后看不到登录/注册', () => {
    const guest = { authenticated: false, admin: false };
    const user = { authenticated: true, admin: false };
    const admin = PAGE_INDEX.find((p) => p.to === '/admin')!;
    const me = PAGE_INDEX.find((p) => p.to === '/me')!;
    const login = PAGE_INDEX.find((p) => p.to === '/login')!;
    expect(visibleTo(me, guest)).toBe(false);
    expect(visibleTo(admin, user)).toBe(false);
    expect(visibleTo(login, user)).toBe(false);
    expect(visibleTo(login, guest)).toBe(true);
  });
  it('moveIndex 循环且空列表返回 -1', () => {
    expect(moveIndex(-1, 1, 3)).toBe(0);
    expect(moveIndex(-1, -1, 3)).toBe(2);
    expect(moveIndex(2, 1, 3)).toBe(0);
    expect(moveIndex(0, -1, 3)).toBe(2);
    expect(moveIndex(0, 1, 0)).toBe(-1);
  });
  it('isPaletteShortcut：Ctrl/⌘+K 任意处，「/」不在输入框中触发', () => {
    const field = document.createElement('input');
    const div = document.createElement('div');
    expect(isPaletteShortcut({ key: 'k', ctrlKey: true, metaKey: false, altKey: false }, field)).toBe(true);
    expect(isPaletteShortcut({ key: '/', ctrlKey: false, metaKey: false, altKey: false }, div)).toBe(true);
    expect(isPaletteShortcut({ key: '/', ctrlKey: false, metaKey: false, altKey: false }, field)).toBe(false);
    expect(isPaletteShortcut({ key: 'k', ctrlKey: false, metaKey: false, altKey: false }, div)).toBe(false);
  });
});
