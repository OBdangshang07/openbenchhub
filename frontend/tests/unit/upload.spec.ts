/**
 * upload.ts 边界测试：已中止 signal 不发送、取消语义、超时设置、
 * 401 会话代次（不误清新会话）、监听器清理。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { bindSession } from '@/lib/client';
import { isUploadCancelled, uploadWithProgress } from '@/lib/upload';

class FakeXHR {
  static instances: FakeXHR[] = [];
  method = '';
  url = '';
  headers: Record<string, string> = {};
  withCredentials = false;
  timeout = 0;
  status = 0;
  responseText = '';
  sent = false;
  upload: { onprogress: ((ev: ProgressEvent) => void) | null; onload: (() => void) | null } = {
    onprogress: null,
    onload: null,
  };
  onload: (() => void) | null = null;
  onerror: (() => void) | null = null;
  ontimeout: (() => void) | null = null;
  onabort: (() => void) | null = null;

  constructor() {
    FakeXHR.instances.push(this);
  }
  open(method: string, url: string): void { this.method = method; this.url = url; }
  setRequestHeader(k: string, v: string): void { this.headers[k] = v; }
  send(): void { this.sent = true; }
  abort(): void { this.onabort?.(); }
  getResponseHeader(): string | null { return null; }
}

let state: { hasSession: boolean; epoch: number; cleared: number };

beforeEach(() => {
  FakeXHR.instances = [];
  vi.stubGlobal('XMLHttpRequest', FakeXHR);
  state = { hasSession: true, epoch: 1, cleared: 0 };
  bindSession(
    () => null,
    () => { state.cleared++; state.hasSession = false; state.epoch++; },
    () => state.hasSession,
    () => state.epoch,
  );
});

const file = new File(['x'], '测试.txt', { type: 'text/plain' });

describe('uploadWithProgress', () => {
  it('已中止的 signal：立即拒绝且不发送请求', async () => {
    const controller = new AbortController();
    controller.abort();
    const handle = uploadWithProgress(file, 'RESOURCE', { signal: controller.signal });
    await expect(handle.promise).rejects.toSatisfy(isUploadCancelled);
    expect(FakeXHR.instances.length).toBe(0); // 未创建/未发送任何请求
  });

  it('cancel() 中止请求并以 UploadCancelledError 拒绝（非成功、非错误）', async () => {
    const handle = uploadWithProgress(file, 'SUBMISSION');
    const xhr = FakeXHR.instances[0]!;
    expect(xhr.sent).toBe(true);
    expect(xhr.withCredentials).toBe(true);
    expect(xhr.headers['X-OBH-Browser']).toBe('1');
    expect(xhr.timeout).toBeGreaterThan(0);
    handle.cancel();
    await expect(handle.promise).rejects.toSatisfy(isUploadCancelled);
  });

  it('上传进度到 100% 后进入 processing 状态', async () => {
    const seen: Array<[number, string]> = [];
    const handle = uploadWithProgress(file, 'RESOURCE', {
      onProgress: (p, s) => seen.push([p, s]),
    });
    const xhr = FakeXHR.instances[0]!;
    xhr.upload.onprogress?.({ lengthComputable: true, loaded: 50, total: 100 } as ProgressEvent);
    xhr.upload.onload?.();
    xhr.status = 200;
    xhr.responseText = JSON.stringify({ id: 'a1', filename: '测试.txt' });
    xhr.onload?.();
    const asset = await handle.promise;
    expect(asset.filename).toBe('测试.txt');
    expect(seen).toContainEqual([50, 'uploading']);
    expect(seen[seen.length - 1]).toEqual([100, 'processing']);
  });

  it('401 且代次未变：清除会话', async () => {
    const handle = uploadWithProgress(file, 'RESOURCE');
    const xhr = FakeXHR.instances[0]!;
    xhr.status = 401;
    xhr.responseText = JSON.stringify({ code: 'UNAUTHORIZED', message: 'x' });
    xhr.onload?.();
    await expect(handle.promise).rejects.toMatchObject({ status: 401 });
    expect(state.cleared).toBe(1);
  });

  it('竞态：上传在途时重新登录（代次变化），401 不误清新会话', async () => {
    const handle = uploadWithProgress(file, 'RESOURCE');
    const xhr = FakeXHR.instances[0]!;
    state.epoch = 2; // 模拟上传在途期间用户重新登录
    xhr.status = 401;
    xhr.responseText = JSON.stringify({ code: 'UNAUTHORIZED', message: 'x' });
    xhr.onload?.();
    await expect(handle.promise).rejects.toMatchObject({ status: 401 });
    expect(state.cleared).toBe(0);
  });

  it('413 返回统一超限说明', async () => {
    const handle = uploadWithProgress(file, 'RESOURCE');
    const xhr = FakeXHR.instances[0]!;
    xhr.status = 413;
    xhr.responseText = JSON.stringify({ code: 'UPLOAD_TOO_LARGE', message: 'raw' });
    xhr.onload?.();
    await expect(handle.promise).rejects.toMatchObject({ status: 413, message: expect.stringContaining('50 MiB') });
  });

  it('signal 监听在结束后移除', async () => {
    const controller = new AbortController();
    const removeSpy = vi.spyOn(controller.signal, 'removeEventListener');
    const handle = uploadWithProgress(file, 'RESOURCE', { signal: controller.signal });
    const xhr = FakeXHR.instances[0]!;
    xhr.status = 200;
    xhr.responseText = JSON.stringify({ id: 'a1', filename: '测试.txt' });
    xhr.onload?.();
    await handle.promise;
    expect(removeSpy).toHaveBeenCalledWith('abort', expect.any(Function));
  });
});
