/**
 * 邮箱确认 token 的限时内存保管（模块级，SPA 导航往返有效）。
 *
 * - 从 URL fragment 取出的 token 在此暂存，供登录往返后取回完成确认；
 * - 绝不写入 localStorage/sessionStorage，绝不编码进路由 query（访问日志泄露风险）；
 * - 限时 30 分钟，取用后即清除；整页刷新后丢失，用户需重新打开邮件链接。
 */
const TTL_MS = 30 * 60 * 1000;

let held: { token: string; expiresAt: number } | null = null;

export function holdEmailToken(token: string): void {
  held = token ? { token, expiresAt: Date.now() + TTL_MS } : null;
}

/** 取回并清除；过期或不存在返回空串。 */
export function takeEmailToken(): string {
  if (!held) return '';
  if (Date.now() > held.expiresAt) {
    held = null;
    return '';
  }
  const token = held.token;
  held = null;
  return token;
}

/** 不透出地检查是否有未过期 token。 */
export function hasEmailToken(): boolean {
  if (!held) return false;
  if (Date.now() > held.expiresAt) {
    held = null;
    return false;
  }
  return true;
}

export function clearEmailToken(): void {
  held = null;
}

/** Remove secrets from the address bar and Vue's history pointers while retaining navigation state. */
export function clearEmailTokenFragment(): void {
  const current = window.location.pathname + window.location.search;
  const stored = window.history.state;
  const state = stored && typeof stored === 'object' ? { ...stored } : null;
  if (state) {
    for (const key of ['back', 'current', 'forward']) {
      const value = state[key];
      if (typeof value === 'string' && value.includes('#') && new URLSearchParams(value.slice(value.indexOf('#') + 1)).has('token')) state[key] = value.slice(0, value.indexOf('#'));
    }
    state.current = current;
  }
  window.history.replaceState(state, '', current);
}
