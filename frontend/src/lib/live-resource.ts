/**
 * 实时读取：参数驱动的单一数据源，供实时总榜、基准集榜、模型档案与管理池复用。
 *
 * - 参数变化 = 前台读取：中止在途请求、清空旧数据（不让旧口径的数据挂在新标签下）。
 * - 后台刷新：单飞（同时最多一个请求；手动刷新会中止在途的后台请求）；页面可见时按间隔刷新，隐藏即暂停；
 *   回到页面或窗口获得焦点时，若距上次读取超过 staleMs 立即刷新。
 * - 失败退避：interval × 2^n，封顶 maxBackoffMs；成功即复位。后台失败保留上次数据。
 * - hold()：用户正在核查某行或在输入框中时，变化的结果先暂存为 pending，不打断阅读；
 *   applyPending() 或手动刷新时才替换。内容无变化（签名相同）时静默更新读取时间。
 * - 过期响应一律由请求闸丢弃；作用域销毁时全部失效。
 */
import { getCurrentScope, onScopeDispose, ref, shallowRef, watch, type Ref, type ShallowRef } from 'vue';
import { createRequestGate } from './reqseq';

export interface LiveResourceOptions<T, P> {
  /** 返回 null 表示暂不读取（例如缺少必要参数）。 */
  params: () => P | null;
  fetch: (params: P, signal: AbortSignal) => Promise<T>;
  /** 判断两次读取是否有可见变化；缺省时每次都视为变化。 */
  signature?: (value: T) => string;
  /** 为 true 时，变化的后台结果先暂存。 */
  hold?: () => boolean;
  /** 自动刷新间隔；0 关闭自动刷新。默认 60 秒。 */
  intervalMs?: number;
  staleMs?: number;
  maxBackoffMs?: number;
}

export type LiveStatus = 'idle' | 'loading' | 'ready' | 'error';

export interface LiveResource<T> {
  data: ShallowRef<T | undefined>;
  /** 上一次被替换前的数据（用于「较上次读取」的名次移动）；前台读取时清空。 */
  previous: ShallowRef<T | undefined>;
  pending: ShallowRef<T | undefined>;
  status: Ref<LiveStatus>;
  /** 后台刷新进行中（不遮挡已显示数据） */
  refreshing: Ref<boolean>;
  error: ShallowRef<unknown>;
  backgroundError: ShallowRef<unknown>;
  lastReadAt: Ref<number | null>;
  auto: Ref<boolean>;
  refresh: (opts?: { manual?: boolean }) => Promise<void>;
  reload: () => Promise<void>;
  applyPending: () => void;
}

const visible = () => typeof document === 'undefined' || document.visibilityState !== 'hidden';

export function useLiveResource<T, P>(opts: LiveResourceOptions<T, P>): LiveResource<T> {
  const interval = opts.intervalMs ?? 60_000;
  const staleMs = opts.staleMs ?? 15_000;
  const maxBackoff = opts.maxBackoffMs ?? 600_000;

  const data = shallowRef<T>();
  const previous = shallowRef<T>();
  const pending = shallowRef<T>();
  const status = ref<LiveStatus>('idle');
  const refreshing = ref(false);
  const error = shallowRef<unknown>();
  const backgroundError = shallowRef<unknown>();
  const lastReadAt = ref<number | null>(null);
  const auto = ref(interval > 0);

  const gate = createRequestGate();
  let controller: AbortController | null = null;
  let inflight = false;
  let failures = 0;
  let timer: ReturnType<typeof setTimeout> | null = null;
  let disposed = false;
  let currentKey = '';

  const sig = (v: T | undefined) => (v === undefined ? '' : opts.signature ? opts.signature(v) : String(Math.random()));

  function clearTimer() {
    if (timer) clearTimeout(timer);
    timer = null;
  }
  function schedule() {
    clearTimer();
    if (disposed || !auto.value || interval <= 0 || !visible() || status.value === 'loading') return;
    if (opts.params() == null) return;
    const delay = Math.min(interval * 2 ** failures, maxBackoff);
    timer = setTimeout(() => { timer = null; void refresh(); }, delay);
  }

  function apply(next: T) {
    if (data.value !== undefined) previous.value = data.value;
    data.value = next;
    pending.value = undefined;
  }

  async function run(params: P, mode: 'foreground' | 'background' | 'manual'): Promise<void> {
    controller?.abort();
    const ctl = new AbortController();
    controller = ctl;
    const seq = gate.next();
    inflight = true;
    clearTimer();
    if (mode === 'foreground') {
      status.value = 'loading';
      error.value = undefined;
      backgroundError.value = undefined;
      data.value = undefined;
      previous.value = undefined;
      pending.value = undefined;
      refreshing.value = false;
    } else {
      refreshing.value = true;
    }
    try {
      const res = await opts.fetch(params, ctl.signal);
      if (!gate.isCurrent(seq) || disposed) return;
      failures = 0;
      backgroundError.value = undefined;
      lastReadAt.value = Date.now();
      if (mode === 'foreground' || data.value === undefined) {
        data.value = res;
      } else if (sig(res) === sig(data.value)) {
        data.value = res; // 只有读取时间等元数据变化
        pending.value = undefined;
      } else if (mode === 'background' && opts.hold?.()) {
        pending.value = res;
      } else {
        apply(res);
      }
      status.value = 'ready';
    } catch (e) {
      if (!gate.isCurrent(seq) || disposed) return;
      failures += 1;
      if (mode === 'foreground' || data.value === undefined) {
        error.value = e;
        status.value = 'error';
      } else {
        backgroundError.value = e;
      }
    } finally {
      if (gate.isCurrent(seq) && !disposed) {
        inflight = false;
        refreshing.value = false;
        controller = null;
        schedule();
      }
    }
  }

  async function refresh(o: { manual?: boolean } = {}): Promise<void> {
    const p = opts.params();
    if (p == null || disposed) return;
    // 单飞：后台请求在途时不再并发；手动刷新（如管理员排除后）中止在途的后台请求重新读取，前台读取不被打断。
    if (inflight && (!o.manual || status.value === 'loading')) return;
    if (status.value === 'error' && data.value === undefined) return run(p, 'foreground');
    await run(p, o.manual ? 'manual' : 'background');
  }

  async function reload(): Promise<void> {
    const p = opts.params();
    if (p == null || disposed) return;
    await run(p, 'foreground');
  }

  function applyPending() {
    if (pending.value !== undefined) apply(pending.value);
  }

  watch(
    () => {
      const p = opts.params();
      return p == null ? '' : JSON.stringify(p);
    },
    (key) => {
      currentKey = key;
      if (!key) {
        controller?.abort();
        gate.invalidate();
        inflight = false;
        clearTimer();
        data.value = undefined;
        status.value = 'idle';
        return;
      }
      void run(opts.params() as P, 'foreground');
    },
    { immediate: true },
  );

  watch(auto, (on) => { if (on) schedule(); else clearTimer(); });

  function onVisibility() {
    if (!visible()) { clearTimer(); return; }
    wake();
  }
  function wake() {
    if (!currentKey || !auto.value || disposed) return;
    const age = lastReadAt.value == null ? Infinity : Date.now() - lastReadAt.value;
    if (age >= staleMs) void refresh();
    else schedule();
  }
  if (typeof document !== 'undefined') document.addEventListener('visibilitychange', onVisibility);
  if (typeof window !== 'undefined') window.addEventListener('focus', wake);

  const dispose = () => {
    disposed = true;
    controller?.abort();
    gate.invalidate();
    clearTimer();
    if (typeof document !== 'undefined') document.removeEventListener('visibilitychange', onVisibility);
    if (typeof window !== 'undefined') window.removeEventListener('focus', wake);
  };
  if (getCurrentScope()) onScopeDispose(dispose);

  return { data, previous, pending, status, refreshing, error, backgroundError, lastReadAt, auto, refresh, reload, applyPending };
}
