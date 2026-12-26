import 'vue-router';

declare module 'vue-router' {
  interface RouteMeta {
    title?: string;
    /** 客户端导航时写入 <meta name="description"> 的页面描述。 */
    description?: string;
    requiresAuth?: boolean;
    requiresAdmin?: boolean;
    /** 显式标记禁止索引（私有页默认按 requiresAuth/requiresAdmin 自动 noindex）。 */
    noindex?: boolean;
  }
}
