/** 提示（toast）：错误消息展示，附 requestId 供排查。 */
import { ref } from 'vue';
import { defineStore } from 'pinia';
import { ApiError } from '@/lib/client';
import { describeError } from '@/lib/errors';

export interface Toast {
  id: number;
  kind: 'error' | 'ok' | 'info';
  message: string;
  requestId?: string;
  /** 自动消失时长（毫秒）；0 表示须手动关闭 */
  ttl: number;
  /** 悬停/聚焦时暂停计时 */
  paused: boolean;
}

let seq = 0;

export const useToastStore = defineStore('toast', () => {
  const toasts = ref<Toast[]>([]);
  const timers = new Map<number, { handle: ReturnType<typeof setTimeout>; endsAt: number; remaining: number }>();

  function dismiss(id: number): void {
    const t = timers.get(id);
    if (t) clearTimeout(t.handle);
    timers.delete(id);
    toasts.value = toasts.value.filter((x) => x.id !== id);
  }

  function schedule(id: number, ms: number): void {
    timers.set(id, { handle: setTimeout(() => dismiss(id), ms), endsAt: Date.now() + ms, remaining: ms });
  }

  function push(kind: Toast['kind'], message: string, requestId?: string, ttl = 6000): void {
    const id = ++seq;
    // 同类同文的提示已在屏（例如服务中断时多处请求同时失败）：移除旧条，只保留最新一条（带最新 requestId）
    for (const dup of toasts.value.filter((x) => x.kind === kind && x.message === message)) dismiss(dup.id);
    // 错误提示不自动消失，须手动关闭，以免遗漏批回信息
    const timeout = kind === 'error' ? 0 : ttl;
    toasts.value.push({ id, kind, message, requestId, ttl: timeout, paused: false });
    // 同屏最多保留 5 条，最早的非错误提示先退出
    if (toasts.value.length > 5) {
      const oldest = toasts.value.find((x) => x.kind !== 'error');
      if (oldest) dismiss(oldest.id);
    }
    if (timeout > 0) schedule(id, timeout);
  }

  function pause(id: number): void {
    const t = timers.get(id);
    const toast = toasts.value.find((x) => x.id === id);
    if (!t || !toast || toast.paused) return;
    clearTimeout(t.handle);
    t.remaining = Math.max(0, t.endsAt - Date.now());
    toast.paused = true;
  }

  function resume(id: number): void {
    const t = timers.get(id);
    const toast = toasts.value.find((x) => x.id === id);
    if (!t || !toast || !toast.paused) return;
    toast.paused = false;
    schedule(id, Math.max(800, t.remaining));
  }

  /** 统一错误入口：中文操作建议（429 含等待秒数），ApiError 附 requestId；不泛化成「网络错误」。 */
  function error(e: unknown, fallback = '操作失败'): void {
    push('error', describeError(e, fallback), e instanceof ApiError ? e.requestId : undefined);
  }

  function ok(message: string): void {
    push('ok', message, undefined, 4000);
  }

  return { toasts, dismiss, push, pause, resume, error, ok };
});
