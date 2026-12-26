/** 时间与展示格式化。时间在服务端为 UTC ISO 8601，这里转本地。 */

export function formatDate(iso: string | null | undefined): string {
  if (!iso) return '—';
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return '—';
  const p = (n: number) => String(n).padStart(2, '0');
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}`;
}

export function formatDateTime(iso: string | null | undefined): string {
  if (!iso) return '—';
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return '—';
  const p = (n: number) => String(n).padStart(2, '0');
  return `${formatDate(iso)} ${p(d.getHours())}:${p(d.getMinutes())}`;
}

/** 标识：slug 大写，如 algo-bipartite-matching → ALGO-BIPARTITE-MATCHING */
export function callno(slug: string | null | undefined): string {
  return (slug ?? '').toUpperCase();
}

/** 短哈希展示：sha256:8c4e…f21a */
export function shortHash(hash: string | null | undefined): string {
  if (!hash) return '—';
  const bare = hash.replace(/^sha256:/, '');
  if (bare.length <= 10) return `sha256:${bare}`;
  return `sha256:${bare.slice(0, 4)}…${bare.slice(-4)}`;
}

/** 作品 ID短码：sub_9f2c…a1 */
export function shortId(id: string | null | undefined): string {
  if (!id) return '—';
  if (id.length <= 12) return id;
  return `${id.slice(0, 8)}…${id.slice(-2)}`;
}

const CN_NUM = ['零', '壹', '贰', '叁', '肆', '伍', '陆', '柒', '捌', '玖'];
export function cnNum(n: number): string {
  return n >= 0 && n <= 9 ? CN_NUM[n]! : String(n);
}
