// @vitest-environment jsdom
import { afterEach, describe, expect, it, vi } from 'vitest';
import { flushPromises, mount } from '@vue/test-utils';
import BSubmissionPane from '@/components/bureau/BSubmissionPane.vue';
import { paneFullscreenActive } from '@/lib/pane-fullscreen';

afterEach(() => {
  vi.restoreAllMocks();
  delete (document as { fullscreenEnabled?: unknown }).fullscreenEnabled;
  delete (HTMLElement.prototype as { requestFullscreen?: unknown }).requestFullscreen;
  delete (Document.prototype as { fullscreenEnabled?: unknown }).fullscreenEnabled;
  delete (Document.prototype as { fullscreenElement?: unknown }).fullscreenElement;
  delete (Document.prototype as { exitFullscreen?: unknown }).exitFullscreen;
  document.body.innerHTML = '';
});

describe('全屏异步生命周期回归', () => {
  it('点击后立即卸载不会在 nextTick 后重新注册焦点监听或申请全屏', async () => {
    Object.defineProperty(document, 'fullscreenEnabled', { value: true, configurable: true });
    const request = vi.fn().mockResolvedValue(undefined);
    HTMLElement.prototype.requestFullscreen = request;
    const wrapper = mount(BSubmissionPane, {
      props: { fullscreenEnabled: true, artifact: { previewUrl: '/fixture.html' } },
      attachTo: document.body,
    });
    const addListener = vi.spyOn(document, 'addEventListener');
    wrapper.find('.tool-expand').element.dispatchEvent(new MouseEvent('click', { bubbles: true }));
    wrapper.unmount();
    await flushPromises();
    expect(addListener.mock.calls.filter(([event]) => event === 'focusin')).toHaveLength(0);
    expect(request).not.toHaveBeenCalled();
    expect(paneFullscreenActive.value).toBe(false);
    expect(document.body.style.overflow).toBe('');
    delete (document as { fullscreenEnabled?: unknown }).fullscreenEnabled;
  });

  it('同一栏重新展开后旧请求才进入原生全屏，仍同步实际浏览器状态与退出', async () => {
    Object.defineProperty(Document.prototype, 'fullscreenEnabled', { value: true, configurable: true });
    let fullscreen: Element | null = null;
    Object.defineProperty(Document.prototype, 'fullscreenElement', { get: () => fullscreen, configurable: true });
    let resolveOld!: () => void;
    HTMLElement.prototype.requestFullscreen = vi.fn()
      .mockImplementationOnce(function (this: Element) {
        const el = this;
        return new Promise<void>((resolve) => {
          resolveOld = () => {
            fullscreen = el;
            document.dispatchEvent(new Event('fullscreenchange'));
            resolve();
          };
        });
      })
      .mockRejectedValueOnce(new Error('Synthetic second request rejection'));
    const wrapper = mount(BSubmissionPane, {
      props: { fullscreenEnabled: true, artifact: { previewUrl: '/fixture.html' } },
      attachTo: document.body,
    });
    try {
      await wrapper.find('.tool-expand').trigger('click');
      await flushPromises();
      await wrapper.find('.fs-exit').trigger('click');
      await wrapper.find('.tool-expand').trigger('click');
      await flushPromises();
      expect(wrapper.classes()).toContain('fs-fallback');
      resolveOld();
      await flushPromises();
      expect(wrapper.classes()).not.toContain('fs-fallback');
      fullscreen = null;
      document.dispatchEvent(new Event('fullscreenchange'));
      await flushPromises();
      expect(wrapper.classes()).not.toContain('fs-open');
      expect(paneFullscreenActive.value).toBe(false);
      expect(document.body.style.overflow).toBe('');
    } finally {
      fullscreen = null;
      wrapper.unmount();
    }
  });
});
