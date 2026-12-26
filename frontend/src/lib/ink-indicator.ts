/**
 * 笔触指示器：当前项下方（或侧旁）的墨线由两条独立的边缘组成。
 * 移动时前缘先走、后缘随后追上（同一笔的起落），墨线在途中被拉长再收拢。
 * 纯布局逻辑 edgeTargets / edgeTiming 可单测；动画用 GSAP 驱动两个数值并写入 left/width（或 top/height）。
 * 减弱动效或首次定位时直接跳到终点。
 */
import { onBeforeUnmount, onMounted, ref, watch, type Ref, type WatchSource } from 'vue';
import gsap from 'gsap';
import { reducedMotion } from './motion';

export type Axis = 'x' | 'y';

export interface Edges { start: number; end: number }

/** 目标元素在容器坐标系中的起止边（容器须为 offsetParent，即 position: relative）。 */
export function edgeTargets(el: { offsetLeft: number; offsetTop: number; offsetWidth: number; offsetHeight: number }, axis: Axis): Edges {
  return axis === 'x'
    ? { start: el.offsetLeft, end: el.offsetLeft + el.offsetWidth }
    : { start: el.offsetTop, end: el.offsetTop + el.offsetHeight };
}

/**
 * 两条边的时序：朝前移动时 end 为前缘，先动；朝后移动时 start 为前缘。
 * 距离越远拖尾越明显（延迟 40–110ms），但总时长有上限，保证操作不被拖慢。
 */
export function edgeTiming(from: Edges, to: Edges): { start: { delay: number; duration: number }; end: { delay: number; duration: number } } {
  const forward = to.start >= from.start;
  const distance = Math.abs(to.start - from.start) + Math.abs(to.end - from.end);
  const lag = Math.min(0.11, 0.04 + distance / 4000);
  const lead = { delay: 0, duration: 0.3 };
  const trail = { delay: lag, duration: 0.36 };
  return forward ? { start: trail, end: lead } : { start: lead, end: trail };
}

export function useInkIndicator(
  container: Ref<HTMLElement | null>,
  selector: string,
  axis: Axis,
  deps: WatchSource[],
) {
  const style = ref<Record<string, string>>({});
  const visible = ref(false);
  const current: Edges = { start: 0, end: 0 };
  let placed = false;
  let tween: gsap.core.Timeline | null = null;
  let ro: ResizeObserver | null = null;

  function write(): void {
    const len = Math.max(0, current.end - current.start);
    style.value = axis === 'x'
      ? { left: `${current.start}px`, width: `${len}px` }
      : { top: `${current.start}px`, height: `${len}px` };
  }

  function update(animate: boolean): void {
    const el = container.value?.querySelector<HTMLElement>(selector);
    if (!el || el.offsetParent === null) { visible.value = false; return; }
    const to = edgeTargets(el, axis);
    visible.value = true;
    tween?.kill();
    if (!animate || !placed || reducedMotion.value) {
      current.start = to.start;
      current.end = to.end;
      placed = true;
      write();
      return;
    }
    const t = edgeTiming({ ...current }, to);
    tween = gsap.timeline({ onUpdate: write })
      .to(current, { end: to.end, duration: t.end.duration, delay: t.end.delay, ease: 'power3.out' }, 0)
      .to(current, { start: to.start, duration: t.start.duration, delay: t.start.delay, ease: 'power3.out' }, 0);
  }

  onMounted(() => {
    update(false);
    void document.fonts?.ready.then(() => update(false)).catch(() => {});
    if (typeof ResizeObserver !== 'undefined' && container.value) {
      ro = new ResizeObserver(() => update(false));
      ro.observe(container.value);
    }
  });
  onBeforeUnmount(() => { ro?.disconnect(); tween?.kill(); });
  watch(deps, () => { requestAnimationFrameSafe(() => update(true)); }, { flush: 'post' });

  return { style, visible, update };
}

function requestAnimationFrameSafe(cb: () => void): void {
  if (typeof requestAnimationFrame === 'function') requestAnimationFrame(() => cb());
  else setTimeout(cb, 0);
}
