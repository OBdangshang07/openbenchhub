// @vitest-environment jsdom
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils';
import { createPinia, setActivePinia } from 'pinia';
import { createMemoryHistory, createRouter } from 'vue-router';
import BenchmarkDiscussionPanel from '@/components/BenchmarkDiscussionPanel.vue';
import { useAuthStore } from '@/stores/auth';
import type { DiscussionComment } from '@/lib/types';
import { ApiError } from '@/lib/client';

const listMock = vi.fn(); const postMock = vi.fn(); const deleteMock = vi.fn();
vi.mock('@/lib/api/discussions', () => ({
  listDiscussions: (...args: unknown[]) => listMock(...args),
  postDiscussion: (...args: unknown[]) => postMock(...args),
  deleteDiscussion: (...args: unknown[]) => deleteMock(...args),
}));
let wrapper: VueWrapper | undefined;
function comment(over: Partial<DiscussionComment> = {}): DiscussionComment {
  return { id: 'comment-1', authorDisplayName: '中文显示名', benchmarkUploader: true,
    body: '讨论正文', status: 'VISIBLE', createdAt: '2026-10-05T08:00:00Z',
    versionNumber: '1.0.0', canDelete: false, ...over };
}
function page(items: DiscussionComment[] = [comment()], totalPages = 1) {
  return { items, page: 0, size: 20, totalElements: items.length, totalPages };
}
function button(text: string) {
  const found = wrapper!.findAll('button').find(b => b.text() === text);
  expect(found, `按钮 ${text}`).toBeTruthy(); return found!;
}
async function setup(loggedIn = false, active = true) {
  const pinia = createPinia(); setActivePinia(pinia);
  const auth = useAuthStore();
  if (loggedIn) auth.user = { id: 'viewer-1', login: 'private_login', role: 'USER', displayName: '登录中文名' };
  const router = createRouter({ history: createMemoryHistory(), routes: [
    { path: '/b/:slug', name: 'benchmark-detail', component: { template: '<div />' } },
    { path: '/login', name: 'login', component: { template: '<div />' } },
  ] });
  await router.push('/b/demo?tab=discussion'); await router.isReady();
  wrapper = mount(BenchmarkDiscussionPanel, { props: { slug: 'demo', versionId: 'version-1', versionNumber: '1.0.0', active },
    global: { plugins: [pinia, router], stubs: { teleport: true } } });
  await flushPromises(); return { auth, router };
}
beforeEach(() => {
  listMock.mockReset().mockResolvedValue(page()); postMock.mockReset().mockResolvedValue(comment()); deleteMock.mockReset().mockResolvedValue(undefined);
  Element.prototype.scrollIntoView = vi.fn();
});
afterEach(() => { wrapper?.unmount(); wrapper = undefined; document.body.innerHTML = ''; });

describe('基准讨论', () => {
  it('游客可读中文显示名和版本，正文作为文本，登录返回讨论页', async () => {
    listMock.mockResolvedValue(page([comment({ body: '<script>alert(1)</script><img src=x onerror=alert(1)>' })]));
    await setup();
    expect(wrapper!.text()).toContain('中文显示名'); expect(wrapper!.text()).toContain('基准上传者');
    expect(wrapper!.text()).not.toContain('private_login'); expect(wrapper!.text()).toContain('<script>alert(1)</script>');
    expect(wrapper!.find('script').exists()).toBe(false); expect(wrapper!.find('img').exists()).toBe(false);
    expect(wrapper!.find('textarea').exists()).toBe(false);
    expect(new URL(wrapper!.get('a').attributes('href'), 'http://localhost').searchParams.get('redirect')).toBe('/b/demo?tab=discussion');
  });
  it('失败保留正文，同内容重试复用幂等键，成功清空并刷新', async () => {
    postMock.mockRejectedValueOnce(new ApiError(0, 'NETWORK', '暂时无法连接')).mockResolvedValueOnce(comment());
    await setup(true); await wrapper!.get('textarea').setValue(' 我对作品的看法 ');
    await wrapper!.get('form').trigger('submit'); await flushPromises();
    expect((wrapper!.get('textarea').element as HTMLTextAreaElement).value).toBe(' 我对作品的看法 ');
    expect(wrapper!.text()).not.toContain('评论已发表。'); expect(listMock).toHaveBeenCalledTimes(1);
    await wrapper!.get('form').trigger('submit'); await flushPromises();
    expect(postMock.mock.calls[0]).toEqual(postMock.mock.calls[1]);
    expect(postMock.mock.calls[0][1]).toEqual({ body: '我对作品的看法', versionId: 'version-1', replyToId: undefined });
    expect((wrapper!.get('textarea').element as HTMLTextAreaElement).value).toBe('');
    expect(wrapper!.text()).toContain('评论已发表。'); expect(listMock).toHaveBeenCalledTimes(2);
  });
  it('失败后编辑内容生成新幂等键，空白正文不能提交', async () => {
    postMock.mockRejectedValue(new Error('网络故障')); await setup(true);
    await wrapper!.get('textarea').setValue('   '); await wrapper!.get('form').trigger('submit');
    expect(postMock).not.toHaveBeenCalled();
    await wrapper!.get('textarea').setValue('第一份内容'); await wrapper!.get('form').trigger('submit'); await flushPromises();
    await wrapper!.get('textarea').setValue('改过的内容'); await wrapper!.get('form').trigger('submit'); await flushPromises();
    expect(postMock.mock.calls[0][2]).not.toBe(postMock.mock.calls[1][2]);
  });
  it('未选讨论不加载，切页签保留草稿和已加载内容', async () => {
    await setup(true, false); expect(listMock).not.toHaveBeenCalled();
    await wrapper!.setProps({ active: true }); await flushPromises(); expect(listMock).toHaveBeenCalledTimes(1);
    await wrapper!.get('textarea').setValue('未发送的讨论');
    await wrapper!.setProps({ active: false }); await wrapper!.setProps({ active: true }); await flushPromises();
    expect(listMock).toHaveBeenCalledTimes(1);
    expect((wrapper!.get('textarea').element as HTMLTextAreaElement).value).toBe('未发送的讨论');
  });
  it('切换基准后迟到的列表响应不能覆盖新讨论', async () => {
    let resolveOld!: (value: ReturnType<typeof page>) => void;
    listMock.mockImplementationOnce(() => new Promise(resolve => { resolveOld = resolve; })).mockResolvedValueOnce(page([comment({ body: '新基准评论' })]));
    await setup(); await wrapper!.setProps({ slug: 'new-benchmark' }); await flushPromises();
    resolveOld(page([comment({ body: '旧基准评论' })])); await flushPromises();
    expect(wrapper!.text()).toContain('新基准评论'); expect(wrapper!.text()).not.toContain('旧基准评论');
  });
  it('账户切换后迟到的发帖成功不清空新账户输入', async () => {
    let resolvePost!: (value: DiscussionComment) => void;
    postMock.mockImplementationOnce(() => new Promise(resolve => { resolvePost = resolve; }));
    const { auth } = await setup(true); await wrapper!.get('textarea').setValue('旧账户发送');
    await wrapper!.get('form').trigger('submit');
    auth.user = { id: 'viewer-2', login: 'other_id', displayName: '新账户', role: 'USER' }; await flushPromises();
    await wrapper!.get('textarea').setValue('新账户草稿'); resolvePost(comment()); await flushPromises();
    expect((wrapper!.get('textarea').element as HTMLTextAreaElement).value).toBe('新账户草稿');
    expect(wrapper!.text()).not.toContain('评论已发表。');
  });
  it('回复携带评论和版本，删除确认使用真实对话框且取消不删除', async () => {
    listMock.mockResolvedValue(page([comment({ canDelete: true })])); await setup(true);
    await button('回复').trigger('click'); expect(wrapper!.text()).toContain('回复 中文显示名');
    await wrapper!.get('textarea').setValue('我的回复'); await wrapper!.get('form').trigger('submit'); await flushPromises();
    expect(postMock.mock.calls[0][1]).toEqual({ body: '我的回复', versionId: 'version-1', replyToId: 'comment-1' });
    await button('删除').trigger('click'); expect(button('确认删除').exists()).toBe(true);
    await button('取消').trigger('click'); expect(deleteMock).not.toHaveBeenCalled();
    await button('删除').trigger('click');
    listMock.mockResolvedValue(page([comment({ body: null, status: 'DELETED', canDelete: false })]));
    await button('确认删除').trigger('click'); await flushPromises();
    expect(deleteMock).toHaveBeenCalledWith('comment-1'); expect(wrapper!.text()).toContain('此评论已删除');
    expect(wrapper!.text()).not.toContain('讨论正文'); expect(wrapper!.findAll('button').some(b => b.text() === '确认删除')).toBe(false);
  });
  it('删除失败保留确认和错误，便于重试', async () => {
    deleteMock.mockRejectedValueOnce(new Error('删除失败')); listMock.mockResolvedValue(page([comment({ canDelete: true })]));
    await setup(true); await button('删除').trigger('click'); await button('确认删除').trigger('click'); await flushPromises();
    expect(button('确认删除').exists()).toBe(true); expect(wrapper!.text()).toContain('删除失败'); expect(wrapper!.text()).toContain('讨论正文');
  });
  it('列表故障可重试，分页使用服务端页码且删除引用只显示占位', async () => {
    listMock.mockRejectedValueOnce(new Error('列表加载失败')).mockResolvedValueOnce(page([comment({ reply: { id: 'deleted-parent', authorDisplayName: '原作者', body: null, deleted: true } })], 2));
    await setup(); expect(wrapper!.text()).toContain('列表加载失败');
    await button('重新加载').trigger('click'); await flushPromises(); expect(wrapper!.text()).toContain('回复的评论已删除');
    await button('下一页').trigger('click'); await flushPromises();
    expect(listMock).toHaveBeenLastCalledWith('demo', { page: 1, size: 20 });
  });
});
