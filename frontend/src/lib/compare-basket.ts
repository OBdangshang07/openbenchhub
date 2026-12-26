/**
 * 作品对比篮：sessionStorage 暂存（键 obh:compareBasket），按版本隔离，至多 4 份。
 * 对比页打开后由 CompareView 负责清空；读写失败（私密模式等）一律静默降级为空篮。
 */
export const COMPARE_BASKET_KEY = 'obh:compareBasket';
export const COMPARE_MAX = 4;

export interface CompareBasketItem {
  id: string;
  versionId: string;
  label: string;
}

export function readCompareBasket(): CompareBasketItem[] {
  try {
    const raw = sessionStorage.getItem(COMPARE_BASKET_KEY);
    if (!raw) return [];
    const parsed: unknown = JSON.parse(raw);
    if (!Array.isArray(parsed)) return [];
    return parsed.filter(
      (x): x is CompareBasketItem =>
        !!x && typeof x === 'object'
        && typeof (x as CompareBasketItem).id === 'string'
        && typeof (x as CompareBasketItem).versionId === 'string',
    );
  } catch {
    return [];
  }
}

export function writeCompareBasket(items: CompareBasketItem[]): void {
  try {
    if (items.length) sessionStorage.setItem(COMPARE_BASKET_KEY, JSON.stringify(items));
    else sessionStorage.removeItem(COMPARE_BASKET_KEY);
  } catch {
    /* 私密模式等场景下忽略 */
  }
}

export function clearCompareBasket(): void {
  try {
    sessionStorage.removeItem(COMPARE_BASKET_KEY);
  } catch {
    /* 同上 */
  }
}
