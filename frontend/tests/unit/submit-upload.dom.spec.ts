// @vitest-environment jsdom
/**
 * SubmitView 真实按钮可用性测试（反馈 #9）：
 * 上传进行中「取消」按钮必须可点击（不被禁用 fieldset 连坐），
 * 取消后文件输入框恢复可用，可再次选择文件重试。
 * 使用真实 lib/upload 封装 + 假 XHR，不 mock 上传内部。
 */
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { flushPromises, mount } from '@vue/test-utils';
import { createPinia } from 'pinia';
import { createMemoryHistory, createRouter } from 'vue-router';
import SubmitView from '@/views/authoring/SubmitView.vue';
import { useToastStore } from '@/stores/toast';
import { ApiError } from '@/lib/client';
import { createSubmission } from '@/lib/api/submissions';

/* ---- 假 XHR：上传挂起直到测试显式驱动 ---- */
class FakeXHR {
  static instances: FakeXHR[] = [];
  headers: Record<string, string> = {};
  withCredentials = false;
  timeout = 0;
  status = 0;
  responseText = '';
  body: FormData | null = null;
  upload: { onprogress: ((ev: ProgressEvent) => void) | null; onload: (() => void) | null } = { onprogress: null, onload: null };
  onload: (() => void) | null = null;
  onerror: (() => void) | null = null;
  ontimeout: (() => void) | null = null;
  onabort: (() => void) | null = null;
  constructor() { FakeXHR.instances.push(this); }
  open(): void {}
  setRequestHeader(k: string, v: string): void { this.headers[k] = v; }
  send(body: FormData): void { this.body = body; }
  abort(): void { this.onabort?.(); }
  getResponseHeader(): string | null { return null; }
}

vi.mock('@/lib/api/versions', () => ({
  getVersion: vi.fn(async () => ({
    id: 'v1',
    slug: 'demo',
    number: '1.0.0',
    status: 'PUBLISHED',
    manifestHash: 'sha256:abc',
    spec: {
      title: '演示基准',
      category: 'FRONTEND',
      kind: 'TASK',
      output: { kind: 'FILES' },
      evaluation: { mode: 'HUMAN_RUBRIC' },
      resourceIds: [],
    },
  })),
  getGrader: vi.fn(async () => null),
}));
vi.mock('@/lib/api/submissions', () => ({
  createSubmission: vi.fn(),
  sealSubmission: vi.fn(),
}));

function mountView() {
  const stub = { template: '<div />' };
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/versions/:id/submit', name: 'version-submit', component: SubmitView },
      { path: '/explore', name: 'explore', component: stub },
      { path: '/b/:slug/v/:number', name: 'benchmark-version', component: stub },
      { path: '/submissions/:id', name: 'submission-detail', component: stub },
      { path: '/me/submissions', name: 'me-submissions', component: stub },
    ],
  });
  router.push('/versions/v1/submit');
  const pinia = createPinia();
  const wrapper = mount(SubmitView, {
    global: { plugins: [pinia, router] },
    attachTo: document.body,
  });
  return { router, wrapper, toast: useToastStore(pinia) };
}

function selectFile(input: HTMLInputElement, name = '产物.zip'): void {
  const file = new File(['x'.repeat(1024)], name, { type: 'application/zip' });
  Object.defineProperty(input, 'files', { value: [file], configurable: true });
  input.dispatchEvent(new Event('change'));
}

describe('SubmitView 上传取消按钮（真实 DOM）', () => {
  beforeEach(() => {
    FakeXHR.instances = [];
    vi.stubGlobal('XMLHttpRequest', FakeXHR);
  });
  afterEach(() => {
    vi.unstubAllGlobals();
    document.body.innerHTML = '';
  });
  it('manual names request catalogue matching and missing required files show a useful error', async () => {
    vi.mocked(createSubmission).mockRejectedValueOnce(new ApiError(400, 'INVALID_REQUEST', 'Missing required output file: README.md', 'required-file-ref', {}));
    const { wrapper, toast } = mountView(); await flushPromises();
    selectFile(wrapper.find<HTMLInputElement>('#sub-asset-file').element, 'single.html'); await flushPromises();
    const xhr = FakeXHR.instances[0]!; xhr.status = 201; xhr.responseText = JSON.stringify({ id: 'a-required', filename: 'single.html', staticSite: true }); xhr.onload?.(); await flushPromises();
    await wrapper.get('#sub-run-model').setValue('GPT-6.1 Sol');
    const save = wrapper.findAll('button').find(b => b.text().includes('保存草稿'))!;
    await save.trigger('click'); await flushPromises();
    expect(vi.mocked(createSubmission).mock.calls.at(-1)?.[1]).toMatchObject({ associateModel: true, modelIdentityId: null });
    expect(toast.toasts.some(t => t.message.includes('README.md') && t.requestId === 'required-file-ref')).toBe(true);
    expect(toast.toasts.some(t => t.kind === 'error' && !t.message)).toBe(false); wrapper.unmount();
  });

  it('上传中取消按钮可用，取消后可重新选择文件', async () => {
    const { wrapper } = mountView();
    await flushPromises();

    const fileInput = wrapper.find<HTMLInputElement>('#sub-asset-file');
    expect(fileInput.exists()).toBe(true);
    selectFile(fileInput.element);
    await flushPromises();

    // 上传在途（假 XHR 挂起）：取消按钮存在且可用，文件输入框禁用
    expect(FakeXHR.instances.length).toBe(1);
    const cancel = wrapper.find<HTMLButtonElement>('.up-progress button');
    expect(cancel.exists()).toBe(true);
    expect(cancel.element.disabled).toBe(false); // 反馈 #9：不得被 fieldset 连坐禁用
    expect(wrapper.find<HTMLInputElement>('#sub-asset-file').element.disabled).toBe(true);

    // 模拟 16% 进度后点击取消
    FakeXHR.instances[0]!.upload.onprogress?.({ lengthComputable: true, loaded: 16, total: 100 } as ProgressEvent);
    await flushPromises();
    await cancel.trigger('click');
    await flushPromises();

    // 取消完成：进度条消失，输入框恢复可用，可再次选择文件重试
    expect(wrapper.find('.up-progress').exists()).toBe(false);
    const retryInput = wrapper.find<HTMLInputElement>('#sub-asset-file');
    expect(retryInput.element.disabled).toBe(false);
    selectFile(retryInput.element, '重试.zip');
    await flushPromises();
    expect(FakeXHR.instances.length).toBe(2); // 重新发起上传
    wrapper.unmount();
  });

  it('ZIP 校验失败显示具体原因与 requestId，且可重新选择文件', async () => {
    const { wrapper, toast } = mountView();
    await flushPromises();
    selectFile(wrapper.find<HTMLInputElement>('#sub-asset-file').element);
    await flushPromises();
    const xhr = FakeXHR.instances[0]!;
    xhr.status = 400;
    xhr.responseText = JSON.stringify({
      code: 'INVALID_REQUEST', message: 'Archive exceeds 256 entries', requestId: 'fixture-zip-request',
    });
    xhr.onload?.(); await flushPromises();
    expect(toast.toasts.at(-1)).toMatchObject({ kind: 'error', requestId: 'fixture-zip-request', message: expect.stringContaining('256') });
    expect(toast.toasts.at(-1)?.message).not.toContain('刷新');
    expect(wrapper.find<HTMLInputElement>('#sub-asset-file').element.disabled).toBe(false);
    expect(wrapper.text()).not.toContain('文件已上传');
    wrapper.unmount();
  });

  it('原始 ZIP 检测到多个入口时直接选择，复用原文件完成上传', async () => {
    const { wrapper } = mountView(); await flushPromises();
    selectFile(wrapper.find<HTMLInputElement>('#sub-asset-file').element, 'AI原产出.zip'); await flushPromises();
    const first = FakeXHR.instances[0]!;
    first.status = 201; first.responseText = JSON.stringify({ id: 'a1', filename: 'AI原产出.zip', staticSite: false,
      preview: { status: 'CHOOSE_ENTRY', entrypoint: null, message: '请选择网页入口', candidates: ['a.html', 'b.html'] } });
    first.onload?.(); await flushPromises();
    expect(wrapper.text()).toContain('请选择网页入口');
    await wrapper.find('#sub-entrypoint').setValue('b.html'); await flushPromises();
    const second = FakeXHR.instances[1]!;
    expect(second.body?.get('entrypoint')).toBe('b.html');
    expect((second.body?.get('file') as File).name).toBe('AI原产出.zip');
    second.status = 201; second.responseText = JSON.stringify({ id: 'a2', filename: 'AI原产出.zip', staticSite: true,
      preview: { status: 'READY', entrypoint: 'b.html', message: '已识别网页入口，原始文件完整保留。', candidates: ['a.html', 'b.html'] } });
    second.onload?.(); await flushPromises();
    expect(wrapper.text()).toContain('网页入口：b.html'); expect(wrapper.find('#sub-entrypoint').exists()).toBe(false);
    wrapper.unmount();
  });

  it('只有未构建源码时展示原因，不伪称网页可预览', async () => {
    const { wrapper } = mountView(); await flushPromises();
    selectFile(wrapper.find<HTMLInputElement>('#sub-asset-file').element); await flushPromises();
    const xhr = FakeXHR.instances[0]!;xhr.status = 201;
    xhr.responseText = JSON.stringify({ id: 'a3', filename: '产物.zip', staticSite: false,
      preview: { status: 'NEEDS_BUILD', entrypoint: null, message: '检测到需要编译的网页源码，请提供构建后的网页。', candidates: ['src/index.html'] } });
    xhr.onload?.(); await flushPromises();
    expect(wrapper.text()).toContain('需要编译');expect(wrapper.text()).not.toContain('网页入口：');
    wrapper.unmount();
  });
});
