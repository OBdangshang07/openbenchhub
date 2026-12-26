// @vitest-environment jsdom
import { afterEach, expect, it, vi } from 'vitest';
import { flushPromises, mount } from '@vue/test-utils';
vi.mock('@/lib/api/pending', () => ({ recoveryCapabilities: vi.fn(async () => ({ enabled: true })), recoveryRequest: vi.fn(), recoveryReset: vi.fn() }));
vi.mock('@/stores/auth', () => ({ useAuthStore: () => ({ onPasswordReset: vi.fn() }) }));
vi.mock('@/stores/toast', () => ({ useToastStore: () => ({ error: vi.fn(), ok: vi.fn() }) }));
vi.mock('vue-router', () => ({ useRouter: () => ({ push: vi.fn() }) }));
import ResetPasswordView from '../../src/views/ResetPasswordView.vue';
afterEach(() => { window.history.replaceState(null, '', '/'); });
it('accepts a reset link opened in the existing request page and strips the secret fragment', async () => {
  window.history.replaceState({ current: '/reset-password', position: 2 }, '', '/reset-password');
  const wrapper = mount(ResetPasswordView, { global: { stubs: { AuthLayout: { template: '<main><slot /></main>' }, RouterLink: { template: '<a><slot /></a>' } } } }); await flushPromises(); expect(wrapper.find('#rp-login').exists()).toBe(true);
  window.location.hash = '#token=isolated-private-reset-link'; window.dispatchEvent(new HashChangeEvent('hashchange')); await flushPromises();
  expect(wrapper.find('#rp-new').exists()).toBe(true); expect(window.location.hash).toBe(''); expect(JSON.stringify(window.history.state)).not.toContain('isolated-private-reset-link'); wrapper.unmount();
});
