/**
 * client.ts 会话边界测试：
 * - 非 GET 请求带 X-OBH-Browser:1，GET 不带；鉴权请求 credentials:'include'；
 * - 401 仅在会话代次未变时清除（在途旧请求的 401 不得误清刚登录的新会话）；
 * - 匿名重试使用 credentials:'omit'（真正匿名，不依赖服务端清 cookie）。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { ApiError, bindSession, bindAdminConfirmation, requestRaw } from '@/lib/client';

interface MockState {
  token: string | null;
  hasSession: boolean;
  epoch: number;
  cleared: number;
}

let state: MockState;
let fetchMock: ReturnType<typeof vi.fn>;

function jsonResponse(status: number, body: unknown = {}): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  });
}

beforeEach(() => {
  bindAdminConfirmation(null);
  state = { token: null, hasSession: true, epoch: 1, cleared: 0 };
  bindSession(
    () => state.token,
    () => { state.cleared++; state.hasSession = false; state.epoch++; },
    () => state.hasSession,
    () => state.epoch,
  );
  fetchMock = vi.fn();
  vi.stubGlobal('fetch', fetchMock);
});

describe('requestRaw 会话语义', () => {
  it.each([
    ['put', '/api/v1/submissions/example/model-metadata'],
    ['post', '/api/v1/me/submissions/model-metadata'],
  ] as const)('supports administrator confirmation for metadata writes %s %s', async (method, path) => {
    const confirm = vi.fn().mockResolvedValue(undefined); bindAdminConfirmation(confirm);
    fetchMock.mockResolvedValueOnce(jsonResponse(403, { code: 'ADMIN_REAUTH_REQUIRED' })).mockResolvedValueOnce(jsonResponse(200, { revision: 2 }));
    await requestRaw(method, path, { body: { revision: 1, change: { modelStatus: 'UNKNOWN' } } });
    expect(confirm).toHaveBeenCalledTimes(1);
    expect(fetchMock).toHaveBeenCalledTimes(2);
    expect(fetchMock.mock.calls[0]![1].body).toBe(fetchMock.mock.calls[1]![1].body);
  });
  it('empty field errors retain the business error instead of displaying an empty toast', () => {
    expect(new ApiError(400, 'INVALID_REQUEST', 'Missing required output file: README.md', 'ref', {}).isFieldError).toBe(false);
    expect(new ApiError(400, 'VALIDATION_ERROR', 'invalid', 'ref', { 'run.model': 'required' }).isFieldError).toBe(true);
  });
  it('非 GET 带 X-OBH-Browser:1 与 credentials:include', async () => {
    fetchMock.mockResolvedValueOnce(jsonResponse(200, { ok: true }));
    await requestRaw('post', '/api/v1/x', { body: { a: 1 } });
    const [, init] = fetchMock.mock.calls[0]!;
    expect(init.headers['X-OBH-Browser']).toBe('1');
    expect(init.credentials).toBe('include');
  });

  it('GET 不带 X-OBH-Browser', async () => {
    fetchMock.mockResolvedValueOnce(jsonResponse(200, {}));
    await requestRaw('get', '/api/v1/x');
    const [, init] = fetchMock.mock.calls[0]!;
    expect(init.headers['X-OBH-Browser']).toBeUndefined();
    expect(init.credentials).toBe('include');
  });

  it('401 且代次未变：清会话；GET 匿名重试用 credentials:omit', async () => {
    fetchMock
      .mockResolvedValueOnce(jsonResponse(401, { code: 'UNAUTHORIZED', message: 'x' }))
      .mockResolvedValueOnce(jsonResponse(200, { public: true }));
    const res = await requestRaw<{ public: boolean }>('get', '/api/v1/x');
    expect(state.cleared).toBe(1);
    expect(res.public).toBe(true);
    const [, retryInit] = fetchMock.mock.calls[1]!;
    expect(retryInit.credentials).toBe('omit');
    expect(retryInit.headers?.Authorization).toBeUndefined();
  });

  it('竞态：请求发出后重新登录（代次变化），旧请求的 401 不得清新会话', async () => {
    // 请求发出后代次从 1 变为 2（用户重新登录建立新会话）
    fetchMock.mockImplementationOnce(async () => {
      state.epoch = 2;
      return jsonResponse(401, { code: 'UNAUTHORIZED', message: 'old' });
    }).mockResolvedValueOnce(jsonResponse(200, { public: true }));
    const res = await requestRaw<{ public: boolean }>('get', '/api/v1/x');
    expect(state.cleared).toBe(0); // 新会话未被误清
    expect(res.public).toBe(true); // 公共读取仍匿名重试成功
  });

  it('写请求 401 清会话后不做匿名重试', async () => {
    fetchMock.mockResolvedValueOnce(jsonResponse(401, { code: 'UNAUTHORIZED', message: 'x' }));
    await expect(requestRaw('post', '/api/v1/x', { body: {} })).rejects.toMatchObject({ status: 401 });
    expect(state.cleared).toBe(1);
    expect(fetchMock).toHaveBeenCalledTimes(1);
  });

  it('无会话时的 401 不触发清除', async () => {
    state.hasSession = false;
    fetchMock.mockResolvedValueOnce(jsonResponse(401, { code: 'UNAUTHORIZED', message: 'x' }));
    await expect(requestRaw('post', '/api/v1/x', { body: {} })).rejects.toMatchObject({ status: 401 });
    expect(state.cleared).toBe(0);
  });
});

describe('admin confirmation boundary', () => {
  it('retries only the server rejected pre-write confirmation once', async () => {
    const confirm = vi.fn().mockResolvedValue(undefined); bindAdminConfirmation(confirm);
    fetchMock.mockResolvedValueOnce(jsonResponse(403, {code:'ADMIN_REAUTH_REQUIRED'})).mockResolvedValueOnce(jsonResponse(200, {affected:1}));
    expect(await requestRaw('post','/api/v1/admin/security/actions',{body:{action:'SUSPEND'}})).toEqual({affected:1});
    expect(confirm).toHaveBeenCalledTimes(1); expect(fetchMock).toHaveBeenCalledTimes(2);
    expect(fetchMock.mock.calls[1]![1].body).toBe(fetchMock.mock.calls[0]![1].body);
  });
  it('never retries arbitrary permission denial', async () => {
    const confirm = vi.fn(); bindAdminConfirmation(confirm);
    fetchMock.mockResolvedValueOnce(jsonResponse(403, {code:'FORBIDDEN'}));
    await expect(requestRaw('post','/api/v1/admin/security/actions',{body:{}})).rejects.toMatchObject({status:403});
    expect(confirm).not.toHaveBeenCalled(); expect(fetchMock).toHaveBeenCalledTimes(1);
  });
  it('never retries a mutation if the session changes while confirming', async () => {
    bindAdminConfirmation(async () => { state.epoch++; });
    fetchMock.mockResolvedValueOnce(jsonResponse(403, {code:'ADMIN_REAUTH_REQUIRED'}));
    await expect(requestRaw('post','/api/v1/admin/security/actions',{body:{}})).rejects.toThrow();
    expect(fetchMock).toHaveBeenCalledTimes(1);
  });
});
