/**
 * 提示队列：同类同文去重（服务中断时多处请求同时失败只留一条）、错误不自动消失、成功提示按时消失、同屏上限。
 */
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { createPinia, setActivePinia } from 'pinia';
import { ApiError } from '@/lib/client';
import { useToastStore } from '@/stores/toast';

beforeEach(() => { setActivePinia(createPinia()); vi.useFakeTimers(); });
afterEach(() => vi.useRealTimers());

describe('toast store', () => {
  it('同类同文的提示只保留最新一条（带最新 requestId）', () => {
    const t = useToastStore();
    t.error(new ApiError(500, 'HTTP_500', 'Internal Server Error', 'req-1'));
    t.error(new ApiError(500, 'HTTP_500', 'Internal Server Error', 'req-2'));
    t.error(new ApiError(500, 'HTTP_500', 'Internal Server Error', 'req-3'));
    expect(t.toasts).toHaveLength(1);
    expect(t.toasts[0]!.requestId).toBe('req-3');
  });

  it('不同文案或不同类别不合并', () => {
    const t = useToastStore();
    t.push('error', '甲');
    t.push('error', '乙');
    t.push('info', '甲');
    expect(t.toasts.map((x) => `${x.kind}:${x.message}`)).toEqual(['error:甲', 'error:乙', 'info:甲']);
  });

  it('错误提示须手动关闭；成功提示按时消失', () => {
    const t = useToastStore();
    t.push('error', '失败');
    t.ok('完成');
    vi.advanceTimersByTime(4001);
    expect(t.toasts.map((x) => x.message)).toEqual(['失败']);
  });

  it('同屏超过 5 条时最早的非错误提示先退出', () => {
    const t = useToastStore();
    t.push('info', 'i0');
    for (let i = 0; i < 5; i++) t.push('error', `e${i}`);
    expect(t.toasts).toHaveLength(5);
    expect(t.toasts.some((x) => x.message === 'i0')).toBe(false);
  });
});
