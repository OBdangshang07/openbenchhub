/**
 * 启动会话恢复的有界等待（最后验收项）：
 * - 成功/401 语义不变；超时 8s 实际中止请求，不当成注销、不覆盖既有状态；
 * - 超时后可重试（retryRestore 重新发起）。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { createPinia, setActivePinia } from 'pinia';
import { ApiError } from '@/lib/client';

const browserSessionMock = vi.fn();
const browserLoginMock = vi.fn();
vi.mock('@/lib/api/pending', () => ({
  browserSession: (signal?: AbortSignal) => browserSessionMock(signal),
  browserLogin: (body: unknown) => browserLoginMock(body),
  browserRegister: vi.fn(),
  browserLogout: vi.fn(),
}));
vi.mock('@/lib/api/auth', () => ({
  logoutAll: vi.fn(),
  changePassword: vi.fn(),
  updateProfile: vi.fn(),
}));

import { useAuthStore } from '@/stores/auth';

const USER = { id: 'u1', login: 'u1', displayName: 'u1', role: 'USER' };

beforeEach(() => {
  setActivePinia(createPinia());
  browserSessionMock.mockReset();
  browserLoginMock.mockReset();
});

describe('auth.restore 有界等待', () => {
  it('成功恢复会话并清除连接提示', async () => {
    browserSessionMock.mockResolvedValueOnce({ user: USER, expiresAt: '2026-10-02T00:00:00Z' });
    const auth = useAuthStore();
    await auth.restore();
    expect(auth.isAuthenticated).toBe(true);
    expect(auth.user?.login).toBe('u1');
    expect(auth.restoreError).toBeNull();
    expect(auth.restored).toBe(true);
  });

  it('401：确定的未登录，清除状态且无连接提示', async () => {
    browserSessionMock.mockRejectedValueOnce(new ApiError(401, 'UNAUTHENTICATED', 'x'));
    const auth = useAuthStore();
    await auth.restore();
    expect(auth.isAuthenticated).toBe(false);
    expect(auth.restoreError).toBeNull();
  });

  it('超时 8s 中止请求：不伪称注销、保留既有状态、给出可重试提示', async () => {
    vi.useFakeTimers();
    browserSessionMock.mockImplementationOnce(
      (signal?: AbortSignal) =>
        new Promise((_, reject) => {
          signal?.addEventListener('abort', () => reject(new DOMException('Aborted', 'AbortError')));
        }),
    );
    const auth = useAuthStore();
    // @ts-expect-error 测试预置既有会话，验证超时不得清除
    auth.user = USER;
    const p = auth.restore();
    await vi.advanceTimersByTimeAsync(8100);
    await p;
    expect(auth.restored).toBe(true);
    expect(auth.restoreError).toContain('无法连接服务');
    expect(auth.user?.login).toBe('u1'); // 状态未被覆盖/清除
    expect(browserSessionMock.mock.calls[0]![0]).toBeInstanceOf(AbortSignal); // 实际传入中止信号
    vi.useRealTimers();
  });

  it('超时后 retryRestore 重新发起并可成功', async () => {
    browserSessionMock.mockRejectedValueOnce(new TypeError('network'));
    const auth = useAuthStore();
    await auth.restore();
    expect(auth.restoreError).not.toBeNull();
    browserSessionMock.mockResolvedValueOnce({ user: USER, expiresAt: '2026-10-02T00:00:00Z' });
    await auth.retryRestore();
    expect(auth.restoreError).toBeNull();
    expect(auth.isAuthenticated).toBe(true);
    expect(browserSessionMock).toHaveBeenCalledTimes(2);
  });
});

/* ---- 代次竞态：恢复请求在途时用户完成新登录，旧响应一律作废 ---- */
const OLD_USER = { id: 'u-old', login: 'old', displayName: 'old', role: 'USER' };
const NEW_USER = { id: 'u-new', login: 'new', displayName: 'new', role: 'USER' };

function deferred<T>(): { promise: Promise<T>; resolve: (v: T) => void; reject: (e: unknown) => void } {
  let resolve!: (v: T) => void;
  let reject!: (e: unknown) => void;
  const promise = new Promise<T>((res, rej) => { resolve = res; reject = rej; });
  return { promise, resolve, reject };
}

describe('auth.restore 代次竞态', () => {
  it('旧 200 迟到：不得覆盖刚登录的新账号', async () => {
    const pending = deferred<unknown>();
    browserSessionMock.mockReturnValueOnce(pending.promise);
    const auth = useAuthStore();
    const restoring = auth.restore();
    // 恢复在途：用户在登录页完成新登录（代次 +1）
    browserLoginMock.mockResolvedValueOnce({ user: NEW_USER, expiresAt: '2026-10-02T00:00:00Z' });
    await auth.login({ login: 'new', password: 'secret1' });
    expect(auth.user?.login).toBe('new');
    // 旧 session 请求迟到返回旧账号
    pending.resolve({ user: OLD_USER, expiresAt: '2026-10-01T00:00:00Z' });
    await restoring;
    expect(auth.user?.login).toBe('new'); // 未被旧响应覆盖
    expect(auth.restoreError).toBeNull();
    expect(auth.restored).toBe(true);
  });

  it('旧 401 迟到：不得清掉刚登录的新会话', async () => {
    const pending = deferred<unknown>();
    browserSessionMock.mockReturnValueOnce(pending.promise);
    const auth = useAuthStore();
    const restoring = auth.restore();
    browserLoginMock.mockResolvedValueOnce({ user: NEW_USER, expiresAt: '2026-10-02T00:00:00Z' });
    await auth.login({ login: 'new', password: 'secret1' });
    pending.reject(new ApiError(401, 'UNAUTHENTICATED', 'old session expired'));
    await restoring;
    expect(auth.isAuthenticated).toBe(true); // 新会话完好
    expect(auth.user?.login).toBe('new');
    expect(auth.restoreError).toBeNull();
  });

  it('旧网络错误迟到：不在新会话上遗留连接提示', async () => {
    const pending = deferred<unknown>();
    browserSessionMock.mockReturnValueOnce(pending.promise);
    const auth = useAuthStore();
    const restoring = auth.restore();
    browserLoginMock.mockResolvedValueOnce({ user: NEW_USER, expiresAt: '2026-10-02T00:00:00Z' });
    await auth.login({ login: 'new', password: 'secret1' });
    pending.reject(new TypeError('network'));
    await restoring;
    expect(auth.user?.login).toBe('new');
    expect(auth.restoreError).toBeNull(); // 旧失败不污染新会话
  });

  it('代次未变的正常 401 仍清状态（不退化原语义）', async () => {
    const pending = deferred<unknown>();
    browserSessionMock.mockReturnValueOnce(pending.promise);
    const auth = useAuthStore();
    const restoring = auth.restore();
    pending.reject(new ApiError(401, 'UNAUTHENTICATED', 'x'));
    await restoring;
    expect(auth.isAuthenticated).toBe(false);
    expect(auth.restoreError).toBeNull();
  });
});
