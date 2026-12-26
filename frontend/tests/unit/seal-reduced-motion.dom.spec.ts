// @vitest-environment jsdom
/**
 * 落印与减弱动效：开启「减弱动效」时不叠加印章；否则印章入队并在动画时长后移除，最多同时保留 3 枚。
 */
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { reducedMotion } from '@/lib/motion';
import { impressions, SEAL_DURATION, stampSeal } from '@/lib/seal';

beforeEach(() => { vi.useFakeTimers(); impressions.value = []; });
afterEach(() => { vi.useRealTimers(); reducedMotion.value = false; impressions.value = []; });

describe('落印（stampSeal）', () => {
  it('减弱动效下不叠加印章', () => {
    reducedMotion.value = true;
    stampSeal({ text: '已收藏' });
    expect(impressions.value).toHaveLength(0);
  });

  it('正常动效下印章入队，动画结束后移除', () => {
    reducedMotion.value = false;
    stampSeal({ text: '已记录', sub: 'RECORDED', tone: 'ink' });
    expect(impressions.value).toHaveLength(1);
    expect(impressions.value[0]).toMatchObject({ text: '已记录', sub: 'RECORDED', tone: 'ink', reduced: false });
    vi.advanceTimersByTime(SEAL_DURATION + 1);
    expect(impressions.value).toHaveLength(0);
  });

  it('连续落印最多同时保留 3 枚', () => {
    reducedMotion.value = false;
    for (let i = 0; i < 5; i++) stampSeal({ text: `印${i}` });
    expect(impressions.value.map((s) => s.text)).toEqual(['印2', '印3', '印4']);
  });

  it('锚点在冲击时刻获得回弹样式，随后移除', () => {
    reducedMotion.value = false;
    const btn = document.createElement('button');
    document.body.appendChild(btn);
    stampSeal({ text: '已收藏', anchor: btn });
    vi.advanceTimersByTime(SEAL_DURATION * 0.36 + 1);
    expect(btn.classList.contains('seal-recoil')).toBe(true);
    vi.advanceTimersByTime(421);
    expect(btn.classList.contains('seal-recoil')).toBe(false);
    btn.remove();
  });
});
