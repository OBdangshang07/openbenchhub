/**
 * 客户端导航的文档头管理：title / description / canonical / robots。
 *
 * - 仅负责 SPA 导航后的更新；公开分享页的服务端 head 由后端注入，此处不重复实现，
 *   也不伪造 OG 评分等结构化内容；
 * - 私有页（requiresAuth/requiresAdmin 或 meta.noindex）写 robots=noindex，
 *   公共页移除该标记；
 * - canonical 取 origin + 路径（不含 query/hash），避免把筛选态固化为规范地址。
 */
import type { RouteMeta } from 'vue-router';

const DEFAULT_DESCRIPTION = 'OpenBenchHub · 衡 — 社区共建的 AI 评测平台：固定版本、公开规则、多维评价。';

function upsertMeta(selector: string, create: () => HTMLMetaElement, content: string): void {
  let el = document.head.querySelector<HTMLMetaElement>(selector);
  if (!el) {
    el = create();
    document.head.appendChild(el);
  }
  el.content = content;
}

function removeMeta(selector: string): void {
  document.head.querySelector(selector)?.remove();
}

export function applyRouteHead(meta: RouteMeta, path: string): void {
  const title = meta.title as string | undefined;
  document.title = title ? `${title} · OpenBenchHub 衡` : 'OpenBenchHub · 衡';

  upsertMeta(
    'meta[name="description"]',
    () => {
      const el = document.createElement('meta');
      el.name = 'description';
      return el;
    },
    (meta.description as string | undefined) ?? DEFAULT_DESCRIPTION,
  );

  const noindex = !!(meta.noindex || meta.requiresAuth || meta.requiresAdmin);
  if (noindex) {
    upsertMeta(
      'meta[name="robots"]',
      () => {
        const el = document.createElement('meta');
        el.name = 'robots';
        return el;
      },
      'noindex, nofollow',
    );
  } else {
    removeMeta('meta[name="robots"]');
  }

  let canonical = document.head.querySelector<HTMLLinkElement>('link[rel="canonical"]');
  if (!canonical) {
    canonical = document.createElement('link');
    canonical.rel = 'canonical';
    document.head.appendChild(canonical);
  }
  canonical.href = `${window.location.origin}${path}`;
}

/**
 * 公共详情页异步数据到达后，用实际名称更新标题/描述。
 * 下一次客户端导航由 router.afterEach 按路由 meta 重置，不会遗留本页元数据。
 */
export function setDetailHead(title: string, description?: string): void {
  if (!title) return;
  document.title = `${title} · OpenBenchHub 衡`;
  if (description) {
    upsertMeta(
      'meta[name="description"]',
      () => {
        const el = document.createElement('meta');
        el.name = 'description';
        return el;
      },
      description,
    );
  }
}
