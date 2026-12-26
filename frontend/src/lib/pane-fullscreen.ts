/**
 * 作品栏全屏查看的页面级协调（docs/COMPARISON_FULLSCREEN.md）：
 * - 页面可能有多份作品栏（对比左右侧、对比页各列），最多一份处于展开态，
 *   新展开的栏先让上一份收起；
 * - paneFullscreenActive 供父页在展开期间暂停方向键/S 快捷投票，
 *   退出后自动恢复，避免全屏预览时的键盘误投；
 * - 背景锁（body 滚动锁 + 动画禁用 class + 沿祖先链的 inert 标记）带所有权：
 *   只有当前持有者可以释放。异步收尾（原生全屏退出）与快速交接（A 未收完
 *   B 已展开）时，旧栏的迟到清理不会撤销新栏已接管的锁。
 */
import { ref } from 'vue';

/** 当前是否有作品栏处于全屏/页面覆盖查看态。 */
export const paneFullscreenActive = ref(false);

export interface PaneFullscreenHandle {
  collapse(): void;
}

let current: PaneFullscreenHandle | null = null;

let bgOwner: PaneFullscreenHandle | null = null;
let savedOverflow: string | null = null;
let inerted: { el: HTMLElement; had: boolean }[] = [];

/** 进入展开态前登记；若已有其他栏展开，先令其收起（可能异步收尾，见 lockBackground 接管）。 */
export function claimPaneFullscreen(pane: PaneFullscreenHandle): void {
  if (current && current !== pane) current.collapse();
  current = pane;
  paneFullscreenActive.value = true;
}

/** 本栏是否仍是当前展开栏（迟到的异步收尾不应归还焦点/释放锁）。 */
export function isCurrentPane(pane: PaneFullscreenHandle): boolean {
  return current === pane;
}

/** 退出展开态后注销；仅当前登记的栏可清除全局标记。 */
export function releasePaneFullscreen(pane: PaneFullscreenHandle): void {
  if (current === pane) {
    current = null;
    paneFullscreenActive.value = false;
  }
}

/**
 * 接管背景锁：滚动锁 / pane-fs-open（禁用 BPage 进入动画的 transform）/
 * 沿 rootEl 祖先链把「不含本栏」的兄弟元素置为 inert（保留原值，退出时恢复）。
 * 若旧栏仍是持有者（异步收尾未完成），原地替换其 inert 集合，滚动锁保持不中断。
 */
export function lockBackground(pane: PaneFullscreenHandle, rootEl: HTMLElement): void {
  if (bgOwner === pane) return;
  if (bgOwner) {
    clearInert();
  } else {
    savedOverflow = document.body.style.overflow;
    document.body.style.overflow = 'hidden';
    document.body.classList.add('pane-fs-open');
  }
  bgOwner = pane;
  let node: HTMLElement | null = rootEl;
  while (node && node.parentElement) {
    for (const sib of Array.from(node.parentElement.children)) {
      if (sib === node || !(sib instanceof HTMLElement)) continue;
      inerted.push({ el: sib, had: sib.hasAttribute('inert') });
      sib.setAttribute('inert', '');
    }
    node = node.parentElement;
  }
}

/** 释放背景锁；仅持有者可释放，迟到的旧栏收尾不会撤销新栏的锁。 */
export function unlockBackground(pane: PaneFullscreenHandle): void {
  if (bgOwner !== pane) return;
  clearInert();
  bgOwner = null;
  document.body.style.overflow = savedOverflow ?? '';
  document.body.classList.remove('pane-fs-open');
  savedOverflow = null;
}

function clearInert(): void {
  for (const { el, had } of inerted) {
    if (!had) el.removeAttribute('inert');
  }
  inerted = [];
}
