// @vitest-environment jsdom
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { mount, flushPromises } from '@vue/test-utils';
import { ApiError } from '../../src/lib/client';
const mocks = vi.hoisted(() => ({ capability: vi.fn(), request: vi.fn(), login: vi.fn(), emailLogin: vi.fn(), push: vi.fn(), ok: vi.fn(), error: vi.fn() }));
vi.mock('@/lib/api/pending', () => ({ emailCodeCapabilities: mocks.capability, requestEmailCode: mocks.request }));
vi.mock('@/stores/auth', () => ({ useAuthStore: () => ({ login: mocks.login, emailCodeLogin: mocks.emailLogin, user: null }) }));
vi.mock('@/stores/toast', () => ({ useToastStore: () => ({ ok: mocks.ok, error: mocks.error }) }));
vi.mock('vue-router', () => ({ useRoute: () => ({ query: { redirect: '/me' } }), useRouter: () => ({ push: mocks.push }) }));
import LoginView from '../../src/views/LoginView.vue';
const wrappers: ReturnType<typeof mount>[] = [];
async function page() { const w = mount(LoginView, { global: { stubs: { AuthLayout: { template: '<main><slot /></main>' }, RouterLink: { template: '<a><slot /></a>' } } } }); wrappers.push(w); await flushPromises(); return w; }
beforeEach(() => { vi.clearAllMocks(); mocks.capability.mockResolvedValue({ enabled: true }); mocks.request.mockResolvedValue({ resendAfterSeconds: 60 }); mocks.emailLogin.mockResolvedValue(undefined); });
afterEach(() => { wrappers.splice(0).forEach(w => w.unmount()); });
describe('email code login', () => {
  it('keeps password login available when email capability is unavailable', async () => {
    mocks.capability.mockRejectedValue(new Error('offline')); const w = await page(); expect(w.find('#lg-login').exists()).toBe(true); expect(w.text()).not.toContain('邮箱验证码');
  });
  it('shows binding guidance and applies the server resend cooldown', async () => {
    const w = await page(); await w.findAll('button').find(b => b.text() === '邮箱验证码')!.trigger('click'); expect(w.text()).toContain('已绑定并验证的邮箱'); await w.find('#lg-email').setValue('person@example.com'); await w.findAll('button').find(b => b.text() === '发送验证码')!.trigger('click'); await flushPromises();
    expect(mocks.request).toHaveBeenCalledWith({ email: 'person@example.com' }); const resend = w.findAll('button').find(b => b.text().includes('秒后可重发'))!; expect(resend.attributes('disabled')).toBeDefined(); expect(w.text()).toContain('若该邮箱已绑定可用账号');
  });
  it('submits six digits and establishes the existing session through the auth store', async () => {
    const w = await page(); await w.findAll('button').find(b => b.text() === '邮箱验证码')!.trigger('click'); await w.find('#lg-email').setValue('person@example.com'); await w.find('#lg-code').setValue('123456'); await w.find('form').trigger('submit'); await flushPromises();
    expect(mocks.emailLogin).toHaveBeenCalledWith({ email: 'person@example.com', code: '123456' }); expect(mocks.push).toHaveBeenCalledWith('/me');
  });
  it('reports an invalid code and allows fallback to account/password login', async () => {
    mocks.emailLogin.mockRejectedValue(new ApiError(401, 'INVALID_EMAIL_CODE', 'invalid')); const w = await page(); await w.findAll('button').find(b => b.text() === '邮箱验证码')!.trigger('click'); await w.find('#lg-email').setValue('person@example.com'); await w.find('#lg-code').setValue('123456'); await w.find('form').trigger('submit'); await flushPromises(); expect(w.text()).toContain('验证码无效或已过期'); await w.findAll('button').find(b => b.text() === '账号密码')!.trigger('click'); expect(w.find('#lg-login').exists()).toBe(true);
  });
});
