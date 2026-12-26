// @vitest-environment jsdom
// useLiveResource：单飞、过期响应丢弃、暂存（不打断核查）、退避与可见性。数据均为测试夹具。
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { effectScope, nextTick, ref } from 'vue';
import { useLiveResource } from '@/lib/live-resource';

interface Deferred<T> { promise: Promise<T>; resolve: (v: T) => void; reject: (e: unknown) => void }
function deferred<T>(): Deferred<T> {
  let resolve!: (v: T) => void; let reject!: (e: unknown) => void;
  const promise = new Promise<T>((a, b) => { resolve = a; reject = b; });
  return { promise, resolve, reject };
}
const flush = async () => { for (let i = 0; i < 5; i++) await Promise.resolve(); await nextTick(); };

let scope: ReturnType<typeof effectScope>;
beforeEach(() => { vi.useFakeTimers(); scope = effectScope(); });
afterEach(() => { scope.stop(); vi.useRealTimers(); });

function setup(opts: { fetch: (p: string, s: AbortSignal) => Promise<string>; hold?: () => boolean; intervalMs?: number; key?: ReturnType<typeof ref<string | null>> }) {
  const key = opts.key ?? ref<string | null>('fixture-a');
  const r = scope.run(() => useLiveResource<string, string>({
    params: () => key.value ?? null,
    fetch: opts.fetch,
    signature: (v) => v,
    hold: opts.hold,
    intervalMs: opts.intervalMs ?? 1000,
    staleMs: 500,
    maxBackoffMs: 8000,
  }))!;
  return { r, key };
}

describe('useLiveResource', () => {
  it('参数切换时丢弃旧口径的迟到响应并中止请求', async () => {
    const calls: { p: string; d: Deferred<string>; signal: AbortSignal }[] = [];
    const { r, key } = setup({ fetch: (p, signal) => { const d = deferred<string>(); calls.push({ p, d, signal }); return d.promise; } });
    expect(r.status.value).toBe('loading');
    key.value = 'fixture-b';
    await flush();
    expect(calls).toHaveLength(2);
    expect(calls[0].signal.aborted).toBe(true);
    calls[1].d.resolve('board-b');
    await flush();
    calls[0].d.resolve('board-a-late');
    await flush();
    expect(r.data.value).toBe('board-b');
  });

  it('单飞：后台请求在途时不再并发；手动刷新中止在途请求并只采用新结果', async () => {
    const calls: { d: Deferred<string>; signal: AbortSignal }[] = [];
    const fetch = vi.fn((_p: string, signal: AbortSignal) => { const d = deferred<string>(); calls.push({ d, signal }); return d.promise; });
    const { r } = setup({ fetch });
    void r.refresh({ manual: true }); // 前台读取在途：手动刷新不打断
    expect(fetch).toHaveBeenCalledTimes(1);
    calls[0].d.resolve('v1'); await flush();
    vi.advanceTimersByTime(1000); await flush();
    expect(fetch).toHaveBeenCalledTimes(2);
    vi.advanceTimersByTime(5000); await flush();
    window.dispatchEvent(new Event('focus')); await flush();
    void r.refresh();
    expect(fetch).toHaveBeenCalledTimes(2);
    expect(r.refreshing.value).toBe(true);
    void r.refresh({ manual: true });
    expect(fetch).toHaveBeenCalledTimes(3);
    expect(calls[1].signal.aborted).toBe(true);
    calls[2].d.resolve('v3'); await flush();
    calls[1].d.resolve('v2-late'); await flush();
    expect(r.data.value).toBe('v3');
    expect(r.refreshing.value).toBe(false);
  });

  it('核查中变化的后台结果先暂存，applyPending 后才替换并保留上一次读取', async () => {
    let n = 0;
    const holding = ref(false);
    const { r } = setup({ fetch: async () => `v${++n}`, hold: () => holding.value });
    await flush();
    expect(r.data.value).toBe('v1');
    holding.value = true;
    vi.advanceTimersByTime(1000); await flush();
    expect(r.data.value).toBe('v1');
    expect(r.pending.value).toBe('v2');
    r.applyPending();
    expect(r.data.value).toBe('v2');
    expect(r.previous.value).toBe('v1');
    expect(r.pending.value).toBeUndefined();
  });

  it('手动刷新即使在核查中也直接替换', async () => {
    let n = 0;
    const { r } = setup({ fetch: async () => `v${++n}`, hold: () => true });
    await flush();
    await r.refresh({ manual: true }); await flush();
    expect(r.data.value).toBe('v2');
    expect(r.pending.value).toBeUndefined();
  });

  it('后台失败保留数据并指数退避，成功后复位', async () => {
    let fail = false; let n = 0;
    const fetch = vi.fn(async () => { if (fail) throw new Error('offline'); return `v${++n}`; });
    const { r } = setup({ fetch });
    await flush();
    fail = true;
    vi.advanceTimersByTime(1000); await flush();
    expect(fetch).toHaveBeenCalledTimes(2);
    expect(r.data.value).toBe('v1');
    expect(r.backgroundError.value).toBeInstanceOf(Error);
    vi.advanceTimersByTime(1999); await flush();
    expect(fetch).toHaveBeenCalledTimes(2);
    vi.advanceTimersByTime(1); await flush();
    expect(fetch).toHaveBeenCalledTimes(3);
    fail = false;
    vi.advanceTimersByTime(4000); await flush();
    expect(fetch).toHaveBeenCalledTimes(4);
    expect(r.backgroundError.value).toBeUndefined();
    vi.advanceTimersByTime(1000); await flush();
    expect(fetch).toHaveBeenCalledTimes(5);
  });

  it('页面隐藏时停止计时，回到页面且数据过期时立即刷新', async () => {
    const fetch = vi.fn(async () => 'v');
    setup({ fetch });
    await flush();
    const state = vi.spyOn(document, 'visibilityState', 'get').mockReturnValue('hidden');
    document.dispatchEvent(new Event('visibilitychange'));
    vi.advanceTimersByTime(10_000); await flush();
    expect(fetch).toHaveBeenCalledTimes(1);
    state.mockReturnValue('visible');
    document.dispatchEvent(new Event('visibilitychange')); await flush();
    expect(fetch).toHaveBeenCalledTimes(2);
    state.mockRestore();
  });

  it('关闭自动刷新后不再定时读取；作用域销毁后不再更新', async () => {
    const fetch = vi.fn(async () => 'v');
    const { r } = setup({ fetch });
    await flush();
    r.auto.value = false; await flush();
    vi.advanceTimersByTime(10_000); await flush();
    expect(fetch).toHaveBeenCalledTimes(1);
    r.auto.value = true; await flush();
    scope.stop();
    vi.advanceTimersByTime(10_000); await flush();
    window.dispatchEvent(new Event('focus')); await flush();
    expect(fetch).toHaveBeenCalledTimes(1);
  });
});
