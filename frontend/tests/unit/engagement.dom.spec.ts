// @vitest-environment jsdom
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { flushPromises, mount } from '@vue/test-utils';
import { createPinia, setActivePinia } from 'pinia';
import { createMemoryHistory, createRouter } from 'vue-router';
import { useAuthStore } from '@/stores/auth';
import EngagementBar from '@/components/EngagementBar.vue';

const api = vi.hoisted(() => ({ getEngagement: vi.fn(), recordView: vi.fn(), likeContent: vi.fn(), unlikeContent: vi.fn() }));
vi.mock('@/lib/api/engagement', () => api);
const stats = { id: 'a', type: 'BENCHMARK', views: 12, likes: 3, bookmarks: 2, popularityScore: 47, likedByMe: false };
async function setup() {
  const router = createRouter({ history: createMemoryHistory(), routes: [
    { path: '/b/example', component: { template: '<div />' } },
    { path: '/login', name: 'login', component: { template: '<div />' } },
  ] });
  await router.push('/b/example');
  const wrapper = mount(EngagementBar, { props: { type: 'BENCHMARK', id: 'a' }, global: { plugins: [router] } });
  await flushPromises(); return { wrapper, router };
}
beforeEach(() => {
  setActivePinia(createPinia()); Object.values(api).forEach(fn => fn.mockReset());
  api.recordView.mockResolvedValue(stats); api.getEngagement.mockResolvedValue(stats);
});
describe('content activity', () => {
  it('records detail entry once and redirects anonymous likes to login without changing counters', async () => {
    const { wrapper, router } = await setup();
    expect(wrapper.text()).toContain('12'); expect(api.recordView).toHaveBeenCalledTimes(1);
    await wrapper.find('button').trigger('click'); await flushPromises();
    expect(router.currentRoute.value.name).toBe('login'); expect(router.currentRoute.value.query.redirect).toBe('/b/example');
    expect(api.likeContent).not.toHaveBeenCalled(); wrapper.unmount();
  });
  it('uses server responses and prevents repeated clicks while a like is pending', async () => {
    useAuthStore().user = { id: 'u1', role: 'USER', login: 'fixture' };
    let resolve!: (value: unknown) => void;
    api.likeContent.mockImplementation(() => new Promise(r => { resolve = r; }));
    api.unlikeContent.mockResolvedValue(stats);
    const { wrapper } = await setup();
    await wrapper.find('button').trigger('click'); await wrapper.find('button').trigger('click');
    expect(api.likeContent).toHaveBeenCalledTimes(1);
    resolve({ ...stats, likedByMe: true, likes: 4 }); await flushPromises();
    expect(wrapper.find('button').attributes('aria-pressed')).toBe('true');
    await wrapper.find('button').trigger('click'); await flushPromises();
    expect(api.unlikeContent).toHaveBeenCalledOnce(); expect(wrapper.find('button').attributes('aria-pressed')).toBe('false'); wrapper.unmount();
  });
  it('ignores late responses after navigation and falls back to a read when counting is unavailable', async () => {
    let resolve!: (value: unknown) => void;
    api.recordView.mockImplementationOnce(() => new Promise(r => { resolve = r; }));
    const { wrapper } = await setup();
    api.recordView.mockRejectedValueOnce(new Error('tracking unavailable'));
    api.getEngagement.mockResolvedValueOnce({ ...stats, id: 'b', views: 22 });
    await wrapper.setProps({ id: 'b' }); await flushPromises();
    resolve({ ...stats, views: 999 }); await flushPromises();
    expect(wrapper.text()).toContain('22'); expect(wrapper.text()).not.toContain('999'); wrapper.unmount();
  });
  it('refreshes the current account like state without recording another view', async () => {
    const { wrapper } = await setup();
    api.getEngagement.mockResolvedValueOnce({ ...stats, likedByMe: true });
    useAuthStore().user = { id: 'u1', role: 'USER', login: 'fixture' }; await flushPromises();
    expect(wrapper.find('button').attributes('aria-pressed')).toBe('true'); expect(api.recordView).toHaveBeenCalledTimes(1); wrapper.unmount();
  });
  it('queues a bookmark refresh behind an in-flight like without leaving the button locked', async () => {
    useAuthStore().user = { id: 'u1', role: 'USER', login: 'fixture' };
    let resolve!: (value: unknown) => void;
    api.likeContent.mockImplementation(() => new Promise(r => { resolve = r; }));
    api.getEngagement.mockResolvedValue({ ...stats, likedByMe: true, likes: 4, bookmarks: 7 });
    const { wrapper } = await setup();
    await wrapper.find('button').trigger('click');
    await (wrapper.vm as unknown as { refresh: () => Promise<void> }).refresh();
    resolve({ ...stats, likedByMe: true, likes: 4 }); await flushPromises();
    expect(api.getEngagement).toHaveBeenCalledTimes(1);
    expect(wrapper.text()).toContain('7'); expect(wrapper.find('button').attributes('disabled')).toBeUndefined(); wrapper.unmount();
  });
});
