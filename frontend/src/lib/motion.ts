/**
 * 动效基础：减弱动效偏好、视口揭示、<details> 高度动画、数字滚动。
 * 所有动效只表达状态变化；prefers-reduced-motion 时一律直接到达终态。
 * 内容在无 JS / 无 IntersectionObserver 时始终可见（揭示类只由脚本添加）。
 */
import { ref, type Directive } from 'vue';

const query = typeof window !== 'undefined' && typeof window.matchMedia === 'function'
  ? window.matchMedia('(prefers-reduced-motion: reduce)')
  : null;

/** 响应式的减弱动效偏好（系统设置变化时同步）。 */
export const reducedMotion = ref(query?.matches ?? false);
query?.addEventListener?.('change', (e) => { reducedMotion.value = e.matches; });

export function prefersReducedMotion(): boolean {
  return reducedMotion.value;
}

/* ---------------------------------------------------------------
 * v-reveal：进入视口时淡入上移一次。绑定值为错峰序号（可选）。
 * 只在支持 IntersectionObserver 且未减弱动效时隐藏初始态；
 * 打印时由 CSS 强制可见。
 * ------------------------------------------------------------- */
let revealObserver: IntersectionObserver | null = null;
function observer(): IntersectionObserver | null {
  if (typeof IntersectionObserver === 'undefined') return null;
  revealObserver ??= new IntersectionObserver((entries) => {
    for (const entry of entries) {
      if (!entry.isIntersecting) continue;
      entry.target.classList.add('rv-in');
      revealObserver?.unobserve(entry.target);
    }
  }, { rootMargin: '0px 0px -6% 0px', threshold: 0.08 });
  return revealObserver;
}

export const vReveal: Directive<HTMLElement, number | undefined> = {
  mounted(el, binding) {
    const io = observer();
    if (!io || reducedMotion.value) return;
    el.style.setProperty('--rv-i', String(Math.min(binding.value ?? 0, 12)));
    el.classList.add('rv');
    io.observe(el);
  },
  unmounted(el) {
    revealObserver?.unobserve(el);
  },
};

/* ---------------------------------------------------------------
 * <details> 展开/收起高度动画（全局委托）。
 * 不改变原生语义：键盘（Enter/Space）触发的仍是 summary 的 click。
 * 不支持 Element.animate、减弱动效或 data-no-motion 时走原生切换。
 * ------------------------------------------------------------- */
const running = new WeakMap<HTMLDetailsElement, Animation>();

function contentHeight(details: HTMLDetailsElement, summary: HTMLElement): number {
  const cs = getComputedStyle(details);
  const chrome = parseFloat(cs.paddingTop) + parseFloat(cs.paddingBottom)
    + parseFloat(cs.borderTopWidth) + parseFloat(cs.borderBottomWidth);
  return summary.offsetHeight + chrome;
}

function onSummaryClick(e: MouseEvent): void {
  const summary = (e.target as Element | null)?.closest?.('summary');
  if (!summary) return;
  const details = summary.parentElement;
  if (!(details instanceof HTMLDetailsElement) || details.querySelector(':scope > summary') !== summary) return;
  if (reducedMotion.value || typeof details.animate !== 'function' || details.dataset.noMotion !== undefined) return;
  // 链接或表单控件放在 summary 里时保持原生行为
  const interactive = (e.target as Element).closest('a, button, input, select, textarea, label');
  if (interactive && interactive !== summary && summary.contains(interactive)) return;
  e.preventDefault();
  running.get(details)?.cancel();
  const start = details.offsetHeight;
  const opening = !details.open;
  if (opening) details.open = true;
  const end = opening ? details.offsetHeight : contentHeight(details, summary);
  details.style.overflow = 'hidden';
  const anim = details.animate(
    { height: [`${start}px`, `${end}px`] },
    { duration: Math.min(320, 140 + Math.abs(end - start) * 0.35), easing: 'cubic-bezier(.2,.8,.2,1)' },
  );
  running.set(details, anim);
  const done = (): void => {
    running.delete(details);
    details.style.overflow = '';
    if (!opening) details.open = false;
  };
  anim.onfinish = done;
  anim.oncancel = () => { running.delete(details); details.style.overflow = ''; };
}

let disclosureInstalled = false;
export function installDisclosureMotion(): void {
  if (disclosureInstalled || typeof document === 'undefined') return;
  disclosureInstalled = true;
  document.addEventListener('click', onSummaryClick);
}

/* ---------------------------------------------------------------
 * 数字滚动：从 0 到终值，easeOutCubic。减弱动效时直接回调终值。
 * 返回取消函数。
 * ------------------------------------------------------------- */
export function countUp(to: number, onFrame: (value: number) => void, duration = 700): () => void {
  if (reducedMotion.value || typeof requestAnimationFrame === 'undefined' || !Number.isFinite(to)) {
    onFrame(to);
    return () => {};
  }
  let raf = 0;
  const start = performance.now();
  const tick = (now: number): void => {
    const t = Math.min(1, (now - start) / duration);
    const eased = 1 - Math.pow(1 - t, 3);
    onFrame(to * eased);
    if (t < 1) raf = requestAnimationFrame(tick);
  };
  raf = requestAnimationFrame(tick);
  return () => cancelAnimationFrame(raf);
}

/* ---------------------------------------------------------------
 * 印章落下：给元素加一次性 is-pressed 类（CSS 关键帧负责外观）。
 * ------------------------------------------------------------- */
export function pressSeal(el: Element | null | undefined): void {
  if (!el || reducedMotion.value) return;
  el.classList.remove('is-pressed');
  // 强制回流以便重复触发
  void (el as HTMLElement).offsetWidth;
  el.classList.add('is-pressed');
}

/** 下一帧回调；无 requestAnimationFrame 的环境（测试）退回 setTimeout。 */
export function nextFrame(cb: () => void): void {
  if (typeof requestAnimationFrame === 'function') requestAnimationFrame(() => cb());
  else setTimeout(cb, 16);
}

/* ---------------------------------------------------------------
 * 墨晕（ink bloom）：按下按钮时，墨从指针处渗入纸面并迅速淡去。
 * 全局委托，作用于按钮类控件；键盘激活（无指针坐标）时从中心晕开。
 * ------------------------------------------------------------- */
const BLOOM_TARGETS = '.btn, .b-tab, .b-seg, .tab-chip, .pager-num, .sn-link, .b-menu-item, .finale-card, .cli-card';
let bloomInstalled = false;

export function bloomAt(target: HTMLElement, clientX: number | null, clientY: number | null): void {
  if (reducedMotion.value) return;
  const rect = target.getBoundingClientRect();
  const x = clientX == null ? rect.width / 2 : clientX - rect.left;
  const y = clientY == null ? rect.height / 2 : clientY - rect.top;
  const d = Math.max(rect.width, rect.height) * 2.2;
  const span = document.createElement('span');
  span.className = 'ink-bloom';
  span.setAttribute('aria-hidden', 'true');
  span.style.width = `${d}px`;
  span.style.height = `${d}px`;
  span.style.left = `${x - d / 2}px`;
  span.style.top = `${y - d / 2}px`;
  span.style.setProperty('--bloom-rot', `${Math.round(Math.random() * 360)}deg`);
  target.appendChild(span);
  span.addEventListener('animationend', () => span.remove(), { once: true });
  setTimeout(() => span.remove(), 900);
}

export function installInkBloom(): void {
  if (bloomInstalled || typeof document === 'undefined') return;
  bloomInstalled = true;
  document.addEventListener('pointerdown', (e) => {
    if (e.button !== 0) return;
    const t = (e.target as Element | null)?.closest?.(BLOOM_TARGETS) as HTMLElement | null;
    if (!t || (t as HTMLButtonElement).disabled || t.getAttribute('aria-disabled') === 'true') return;
    bloomAt(t, e.clientX, e.clientY);
  }, { passive: true });
  document.addEventListener('keydown', (e) => {
    if (e.key !== 'Enter' && e.key !== ' ') return;
    const t = (e.target as Element | null)?.closest?.(BLOOM_TARGETS) as HTMLElement | null;
    if (t && !(t as HTMLButtonElement).disabled) bloomAt(t, null, null);
  });
}

/* ---------------------------------------------------------------
 * v-tilt：精确指针下，纸卡朝指针方向微倾（≤3°），并有一道随指针移动的纸面反光。
 * 触屏、粗指针与减弱动效时不启用。
 * ------------------------------------------------------------- */
const finePointer = typeof window !== 'undefined' && typeof window.matchMedia === 'function'
  ? window.matchMedia('(hover: hover) and (pointer: fine)').matches
  : false;

type TiltEl = HTMLElement & { _tiltOff?: () => void };

export const vTilt: Directive<TiltEl, number | undefined> = {
  mounted(el, binding) {
    if (!finePointer) return;
    const max = binding.value ?? 3;
    let raf = 0;
    const move = (e: PointerEvent): void => {
      if (reducedMotion.value) return;
      cancelAnimationFrame(raf);
      raf = requestAnimationFrame(() => {
        const r = el.getBoundingClientRect();
        const px = (e.clientX - r.left) / r.width;
        const py = (e.clientY - r.top) / r.height;
        el.style.setProperty('--tilt-x', `${((0.5 - py) * max * 2).toFixed(2)}deg`);
        el.style.setProperty('--tilt-y', `${((px - 0.5) * max * 2).toFixed(2)}deg`);
        el.style.setProperty('--sheen-x', `${(px * 100).toFixed(1)}%`);
        el.style.setProperty('--sheen-y', `${(py * 100).toFixed(1)}%`);
        el.classList.add('tilting');
      });
    };
    const leave = (): void => {
      cancelAnimationFrame(raf);
      el.classList.remove('tilting');
      el.style.removeProperty('--tilt-x');
      el.style.removeProperty('--tilt-y');
    };
    el.addEventListener('pointermove', move);
    el.addEventListener('pointerleave', leave);
    el._tiltOff = () => {
      el.removeEventListener('pointermove', move);
      el.removeEventListener('pointerleave', leave);
    };
  },
  unmounted(el) {
    el._tiltOff?.();
  },
};
