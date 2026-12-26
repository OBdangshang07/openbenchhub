// @vitest-environment jsdom
/**
 * 邮箱确认 token 纪律测试（反馈 #1）：
 * - lib/email-token 模块级限时保管：取用即清、过期失效；
 * - EmailConfirmView SPA 往返：未登录时登录链接 redirect 为固定无 token 路径，
 *   token 不进入 query；登录后回到本页自动用内存 token 完成确认。
 */
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { flushPromises, mount } from '@vue/test-utils';
import { createPinia, setActivePinia } from 'pinia';
import { createMemoryHistory, createRouter } from 'vue-router';
import { clearEmailToken, clearEmailTokenFragment, hasEmailToken, holdEmailToken, takeEmailToken } from '@/lib/email-token';
import EmailConfirmView from '@/views/EmailConfirmView.vue';
import { useAuthStore } from '@/stores/auth';

const confirmEmailMock = vi.fn(async () => {});
vi.mock('@/lib/api/pending', () => ({
  confirmEmail: (body: { token: string }) => confirmEmailMock(body),
}));

function makeRouter() {
  return createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/account/email-confirm', name: 'email-confirm', component: EmailConfirmView },
      { path: '/login', name: 'login', component: { template: '<div />' } },
      { path: '/me/email', name: 'me-email', component: { template: '<div />' } },
    ],
  });
}

describe('lib/email-token', () => {
  beforeEach(() => clearEmailToken());
  it('clears token fragments from history state without losing navigation position', () => {
    window.history.replaceState({ current: '/reset-password#token=private-link', back: '/account/email-confirm#token=older-link', forward: '/explore', position: 3 }, '', '/reset-password#token=private-link');
    clearEmailTokenFragment(); expect(window.location.hash).toBe(''); expect(JSON.stringify(window.history.state)).not.toContain('private-link'); expect(JSON.stringify(window.history.state)).not.toContain('older-link'); expect(window.history.state.position).toBe(3);
  });
  it('取用即清，过期失效', () => {
    vi.useFakeTimers();
    holdEmailToken('tok-1');
    expect(hasEmailToken()).toBe(true);
    expect(takeEmailToken()).toBe('tok-1');
    expect(takeEmailToken()).toBe('');
    holdEmailToken('tok-2');
    vi.advanceTimersByTime(31 * 60 * 1000);
    expect(hasEmailToken()).toBe(false);
    expect(takeEmailToken()).toBe('');
    vi.useRealTimers();
  });
});

describe('EmailConfirmView SPA 往返', () => {
  beforeEach(() => {
    clearEmailToken();
    confirmEmailMock.mockClear();
    setActivePinia(createPinia());
    window.history.replaceState(null, '', '/');
  });
  afterEach(() => {
    document.body.innerHTML = '';
  });

  it('未登录：redirect 为固定无 token 路径；登录返回后自动确认', async () => {
    // 邮件链接带 hash token 进入
    window.location.hash = '#token=secret-token-1';
    const router = makeRouter();
    await router.push('/account/email-confirm');
    const wrapper = mount(EmailConfirmView, {
      global: { plugins: [router] },
      attachTo: document.body,
    });
    await flushPromises();

    // 地址栏 fragment 已抹除；token 存入模块内存
    expect(window.location.hash).toBe('');
    expect(hasEmailToken()).toBe(true);
    expect(confirmEmailMock).not.toHaveBeenCalled();

    // 登录链接的 redirect 不含 token
    const loginLink = wrapper.find('a[href^="/login"]');
    expect(loginLink.exists()).toBe(true);
    expect(loginLink.attributes('href')).toBe('/login?redirect=/account/email-confirm');
    expect(loginLink.attributes('href')).not.toContain('secret-token-1');

    // 模拟 SPA 跳走登录并登录成功，再回到确认页（组件重建，模拟往返）
    wrapper.unmount();
    const auth = useAuthStore();
    // @ts-expect-error 测试直接写入内存会话
    auth.user = { id: 'u1', login: 'u1', displayName: 'u1', role: 'USER' };
    const wrapper2 = mount(EmailConfirmView, {
      global: { plugins: [router] },
      attachTo: document.body,
    });
    await flushPromises();

    expect(confirmEmailMock).toHaveBeenCalledWith({ token: 'secret-token-1' });
    expect(wrapper2.text()).toContain('确认成功');
    expect(hasEmailToken()).toBe(false); // 取用即清
    wrapper2.unmount();
  });
});
