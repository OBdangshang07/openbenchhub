/**
 * 页码条：0 基页码。总页数 ≤ 7 时全部列出；否则保留首尾、当前页左右各一页，
 * 中间以 'gap' 表示省略。返回值保证升序、无重复。
 */
export type PageToken = number | 'gap';

export function pageTokens(current: number, total: number): PageToken[] {
  if (total <= 0) return [];
  const last = total - 1;
  const cur = Math.min(Math.max(current, 0), last);
  if (total <= 7) return Array.from({ length: total }, (_, i) => i);
  const set = new Set<number>([0, last, cur, cur - 1, cur + 1]);
  // 靠近两端时多展示一页，避免出现「1 … 3」这种只省略一页的情况
  if (cur <= 3) [1, 2, 3, 4].forEach((p) => set.add(p));
  if (cur >= last - 3) [last - 1, last - 2, last - 3, last - 4].forEach((p) => set.add(p));
  const pages = [...set].filter((p) => p >= 0 && p <= last).sort((a, b) => a - b);
  const out: PageToken[] = [];
  pages.forEach((p, i) => {
    const prev = pages[i - 1];
    if (prev !== undefined && p - prev === 2) out.push(prev + 1);
    else if (prev !== undefined && p - prev > 2) out.push('gap');
    out.push(p);
  });
  return out;
}
