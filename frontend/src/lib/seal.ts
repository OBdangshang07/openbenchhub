/**
 * 落印（Seal press）：已确认、已记录的动作在页面上盖一方朱印。
 * stampSeal() 只负责视觉；文字说明仍由 toast / 页面状态提供（印章对读屏隐藏）。
 * 印章落在 anchor 元素中心（钳制在视口内），否则落在视口中央；被盖的元素轻微回弹。
 */
import { ref } from 'vue';
import { reducedMotion } from './motion';

export type SealTone = 'seal' | 'olive' | 'ink';

export interface SealImpression {
  id: number;
  text: string;
  sub: string;
  tone: SealTone;
  x: number;
  y: number;
  size: number;
  reduced: boolean;
}

export const impressions = ref<SealImpression[]>([]);
let seq = 0;

export const SEAL_DURATION = 1500;

/** 计算印章中心：锚点中心，钳制到视口内留出半个印章的边距。 */
export function sealCenter(rect: { left: number; top: number; width: number; height: number } | null, viewport: { width: number; height: number }, size: number): { x: number; y: number } {
  const half = size / 2 + 8;
  const cx = rect ? rect.left + rect.width / 2 : viewport.width / 2;
  const cy = rect ? rect.top + rect.height / 2 : viewport.height / 2;
  return {
    x: Math.min(Math.max(cx, half), Math.max(half, viewport.width - half)),
    y: Math.min(Math.max(cy, half), Math.max(half, viewport.height - half)),
  };
}

export function stampSeal(opts: { text: string; sub?: string; anchor?: Element | null; tone?: SealTone; size?: number }): void {
  // 减弱动效：不叠加印章（结果已由提示与页面状态说明）
  if (typeof window === 'undefined' || reducedMotion.value) return;
  const size = opts.size ?? (window.innerWidth < 560 ? 112 : 132);
  const rect = opts.anchor?.isConnected ? opts.anchor.getBoundingClientRect() : null;
  const { x, y } = sealCenter(rect, { width: window.innerWidth, height: window.innerHeight }, size);
  const id = ++seq;
  impressions.value = [...impressions.value.slice(-2), { id, text: opts.text, sub: opts.sub ?? '', tone: opts.tone ?? 'seal', x, y, size, reduced: reducedMotion.value }];
  const anchor = opts.anchor as HTMLElement | null | undefined;
  if (anchor && !reducedMotion.value) {
    // 冲击瞬间（约 38% 处）让被盖的纸面轻微下沉回弹
    setTimeout(() => {
      anchor.classList.remove('seal-recoil');
      void anchor.offsetWidth;
      anchor.classList.add('seal-recoil');
      setTimeout(() => anchor.classList.remove('seal-recoil'), 420);
    }, SEAL_DURATION * 0.36);
  }
  setTimeout(() => { impressions.value = impressions.value.filter((s) => s.id !== id); }, reducedMotion.value ? 900 : SEAL_DURATION);
}
