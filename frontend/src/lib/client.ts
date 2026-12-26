/**
 * fetch 封装：全站唯一的 HTTP 出口。
 *
 * - URL 即契约路径（含 /api/v1 前缀），开发环境经 Vite proxy 转发到 :18080。
 * - 浏览器会话走 HttpOnly cookie：所有请求 credentials:'include'，
 *   非 GET 请求携带 X-OBH-Browser:1 防 CSRF 标记；无 Authorization 时由 cookie 鉴权。
 * - Bearer 令牌只保存在内存（auth store），不持久化，保留给 CLI/旧 API；
 *   401 时清除会话，公共 GET 读取在清除后匿名重试一次。
 * - 错误体 {code,message,requestId,timestamp,fields} 解析为 ApiError 抛出。
 */
import type { paths } from '../../../contracts/api-types';

export type HttpMethod = 'get' | 'put' | 'post' | 'delete';
export type ApiPath = keyof paths;
export type MethodOf<P extends ApiPath> = Extract<keyof paths[P], HttpMethod>;

type OpOf<P extends ApiPath, M extends HttpMethod> = paths[P] extends Record<M, infer O> ? O : never;
export type QueryOf<P extends ApiPath, M extends HttpMethod> =
  OpOf<P, M> extends { parameters: { query?: infer Q } } ? Q : never;
export type PathParamsOf<P extends ApiPath, M extends HttpMethod> =
  OpOf<P, M> extends { parameters: { path?: infer PP } } ? PP : never;
export type BodyOf<P extends ApiPath, M extends HttpMethod> =
  OpOf<P, M> extends { requestBody: { content: { 'application/json': infer B } } } ? B : never;
export type ResponseOf<P extends ApiPath, M extends HttpMethod> =
  OpOf<P, M> extends { responses: infer R }
    ? { [S in keyof R]: R[S] extends { content: infer C } ? C[keyof C] : undefined }[keyof R]
    : undefined;

/** 分页对象（page 从 0 开始，size 1–100）。 */
export interface Page<T> {
  items: T[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}

export interface ErrorBody {
  code?: string;
  message?: string;
  requestId?: string;
  timestamp?: string;
  fields?: Record<string, string>;
}

export class ApiError extends Error {
  constructor(
    public readonly status: number,
    public readonly code: string,
    message: string,
    public readonly requestId?: string,
    public readonly fields?: Record<string, string>,
    /** 429 限流时服务端给出的等待秒数（Retry-After，整数秒）；缺失或无法解析时为 undefined。 */
    public readonly retryAfterSeconds?: number,
  ) {
    super(message);
    this.name = 'ApiError';
  }
  /** 400 字段级错误 */
  get isFieldError() { return this.status === 400 && !!this.fields && Object.keys(this.fields).length > 0; }
  get isUnauthorized() { return this.status === 401; }
  get isForbidden() { return this.status === 403; }
  get isNotFound() { return this.status === 404; }
  /** 409 版本 / 幂等键 / 状态冲突 */
  get isConflict() { return this.status === 409; }
  /** 410 配对过期 */
  get isGone() { return this.status === 410; }
  /** 413 文件太大 */
  get isTooLarge() { return this.status === 413; }
  /** 429 限流 */
  get isRateLimited() { return this.status === 429; }
}

export function idempotencyKey(): string {
  return crypto.randomUUID();
}

/* ---- 会话钩子：由 auth store 在启动时绑定，避免 client → store 循环依赖 ---- */
let tokenGetter: () => string | null = () => null;
let sessionClearer: () => void = () => {};
let sessionChecker: () => boolean = () => false;
let epochGetter: () => number = () => 0;
export function bindSession(
  getter: () => string | null,
  clearer: () => void,
  checker?: () => boolean,
  epoch?: () => number,
): void {
  tokenGetter = getter;
  sessionClearer = clearer;
  sessionChecker = checker ?? (() => !!getter());
  epochGetter = epoch ?? (() => 0);
}

/** 当前内存中的 Bearer 令牌（供 XHR 上传等非 fetch 出口复用）；无令牌时由 cookie 鉴权。 */
export function sessionToken(): string | null {
  return tokenGetter();
}

/** 会话代次：每次登录/清除递增。请求开始时快照，401 时仅当代次未变才清除——
 *  防止在途旧请求的 401 误清刚登录的新 cookie 会话。 */
export function sessionEpoch(): number {
  return epochGetter();
}

/** 401 会话失效处理：仅当请求发出后会话代次未变化才清除（供 XHR 上传等非 fetch 出口复用）。 */
export function expireSessionIfCurrent(epoch: number): boolean {
  if (!sessionChecker() || epochGetter() !== epoch) return false;
  sessionClearer();
  return true;
}

/** 非 GET 请求的浏览器防 CSRF 标记头（服务端据此确认浏览器表单请求意图）。 */
export const BROWSER_CSRF_HEADER = 'X-OBH-Browser';
export function browserCsrfHeaders(method: HttpMethod): Record<string, string> {
  return method === 'get' ? {} : { [BROWSER_CSRF_HEADER]: '1' };
}

export interface RequestOptions<P extends ApiPath, M extends HttpMethod> {
  path?: PathParamsOf<P, M>;
  query?: QueryOf<P, M> | null;
  body?: BodyOf<P, M>;
  /** 覆盖/附加请求头（如 Idempotency-Key） */
  headers?: Record<string, string>;
  /** multipart 上传（assets）；设置后忽略 body */
  formData?: FormData;
  /** 默认 true：GET 在 401 清会话后匿名重试一次 */
  anonymousRetry?: boolean;
  /** 中止信号（启动会话恢复等有界等待使用） */
  signal?: AbortSignal;
}

function buildUrl(path: string, pathParams: unknown, query: unknown): string {
  let url = path;
  if (pathParams && typeof pathParams === 'object') {
    for (const [k, v] of Object.entries(pathParams as Record<string, string | number>)) {
      url = url.replace(`{${k}}`, encodeURIComponent(String(v)));
    }
  }
  if (query && typeof query === 'object') {
    const sp = new URLSearchParams();
    for (const [k, v] of Object.entries(query as Record<string, unknown>)) {
      if (v === undefined || v === null || v === '') continue;
      sp.set(k, String(v));
    }
    const qs = sp.toString();
    if (qs) url += `?${qs}`;
  }
  return url;
}

async function parseError(res: Response): Promise<ApiError> {
  let body: ErrorBody = {};
  try {
    body = (await res.json()) as ErrorBody;
  } catch {
    /* 非 JSON 错误体 */
  }
  // 429 限流：读取 Retry-After（整数秒，CORS 已暴露）。解析失败保持 undefined，
  // 由提示层按「请稍后再试」处理，不得误显示为无限等待。
  let retryAfterSeconds: number | undefined;
  const retryAfter = res.headers.get('Retry-After');
  if (retryAfter !== null) {
    const seconds = Number.parseInt(retryAfter, 10);
    if (Number.isFinite(seconds) && seconds > 0) retryAfterSeconds = seconds;
  }
  return new ApiError(
    res.status,
    body.code ?? `HTTP_${res.status}`,
    body.message ?? res.statusText ?? '请求失败',
    body.requestId,
    body.fields,
    retryAfterSeconds,
  );
}

let adminConfirmationHandler: (() => Promise<void>) | null = null;
export function bindAdminConfirmation(handler: (() => Promise<void>) | null): void { adminConfirmationHandler = handler; }
async function confirmAdminIfRequired(res: Response, path: string, method: string): Promise<boolean> {
  const metadataWrite = path === '/api/v1/me/submissions/model-metadata' || /^\/api\/v1\/submissions\/[^/]+\/model-metadata$/.test(path);
  if (res.status !== 403 || method === 'get' || !(path.startsWith('/api/v1/admin/') || metadataWrite) || !adminConfirmationHandler) return false;
  let body: ErrorBody; try { body = await res.clone().json() as ErrorBody; } catch { return false; }
  if (body.code !== 'ADMIN_REAUTH_REQUIRED') return false;
  await adminConfirmationHandler(); return true;
}

export async function request<P extends ApiPath, M extends MethodOf<P>>(
  method: M & HttpMethod,
  path: P,
  opts: RequestOptions<P, M & HttpMethod> = {},
): Promise<ResponseOf<P, M & HttpMethod>> {
  const url = buildUrl(path as string, opts.path, opts.query);
  const doFetch = async (withAuth: boolean): Promise<Response> => {
    const headers: Record<string, string> = { ...browserCsrfHeaders(method), ...(opts.headers ?? {}) };
    if (opts.formData) {
      // 浏览器自带 multipart boundary，勿设 Content-Type
    } else if (opts.body !== undefined) {
      headers['Content-Type'] = 'application/json';
    }
    const token = withAuth ? tokenGetter() : null;
    if (token) headers['Authorization'] = `Bearer ${token}`;
    return fetch(url, {
      method: method.toUpperCase(),
      headers,
      // 匿名重试必须真正匿名：不带 cookie（credentials:'omit'），不依赖服务端清 HttpOnly cookie
      credentials: withAuth ? 'include' : 'omit',
      signal: opts.signal,
      body: opts.formData ?? (opts.body !== undefined ? JSON.stringify(opts.body) : undefined),
    });
  };

  const hadSession = sessionChecker();
  const epoch = epochGetter();
  let res = await doFetch(true);
  if (res.status === 401 && hadSession) {
    // 会话失效（cookie 或令牌）：仅当请求发出后会话代次未变才清除，
    // 避免在途旧请求的 401 误清刚登录的新会话。
    expireSessionIfCurrent(epoch);
    if (method === 'get' && (opts.anonymousRetry ?? true)) {
      res = await doFetch(false);
    }
  }
  if (await confirmAdminIfRequired(res, path, method)) {
    if (epochGetter() !== epoch || opts.signal?.aborted) throw new Error('会话或请求已变更，请重新操作。');
    res = await doFetch(true);
  }
  if (!res.ok) throw await parseError(res);
  if (res.status === 204) return undefined as ResponseOf<P, M & HttpMethod>;
  // Spring 的 void 操作也可能返回 200 + 空正文。
  const text = await res.text();
  return (text.trim() ? JSON.parse(text) : undefined) as ResponseOf<P, M & HttpMethod>;
}

/** 二进制下载（assets）。返回 Blob；鉴权同上。 */
export async function download(path: string, pathParams?: Record<string, string>): Promise<Blob> {
  const url = buildUrl(path, pathParams, undefined);
  const token = tokenGetter();
  const epoch = epochGetter();
  let res = await fetch(url, {
    credentials: 'include',
    headers: token ? { Authorization: `Bearer ${token}` } : {},
  });
  if (res.status === 401 && sessionChecker()) {
    expireSessionIfCurrent(epoch);
    res = await fetch(url, { credentials: 'omit' });
  }
  if (!res.ok) throw await parseError(res);
  return res.blob();
}

/* ---- 手工线路：供契约之外的原始路径请求（当前 pending.ts 已全部迁入生成契约，保留备用） ---- */
export interface RawRequestOptions {
  query?: Record<string, unknown> | null;
  body?: unknown;
  headers?: Record<string, string>;
  /** 默认 true：GET 在 401 清会话后匿名重试一次 */
  anonymousRetry?: boolean;
  /** 中止信号（参数切换时取消过期读取） */
  signal?: AbortSignal;
}

/** 与 request 相同的鉴权/错误语义，但路径与类型由调用方手工保证。 */
export async function requestRaw<T>(method: HttpMethod, path: string, opts: RawRequestOptions = {}): Promise<T> {
  const url = buildUrl(path, undefined, opts.query ?? undefined);
  const doFetch = async (withAuth: boolean): Promise<Response> => {
    const headers: Record<string, string> = { ...browserCsrfHeaders(method), ...(opts.headers ?? {}) };
    if (opts.body !== undefined) headers['Content-Type'] = 'application/json';
    const token = withAuth ? tokenGetter() : null;
    if (token) headers['Authorization'] = `Bearer ${token}`;
    return fetch(url, {
      method: method.toUpperCase(),
      headers,
      credentials: withAuth ? 'include' : 'omit',
      signal: opts.signal,
      body: opts.body !== undefined ? JSON.stringify(opts.body) : undefined,
    });
  };

  const hadSession = sessionChecker();
  const epoch = epochGetter();
  let res = await doFetch(true);
  if (res.status === 401 && hadSession) {
    expireSessionIfCurrent(epoch);
    if (method === 'get' && (opts.anonymousRetry ?? true)) {
      res = await doFetch(false);
    }
  }
  if (await confirmAdminIfRequired(res, path, method)) {
    if (epochGetter() !== epoch || opts.signal?.aborted) throw new Error('会话或请求已变更，请重新操作。');
    res = await doFetch(true);
  }
  if (!res.ok) throw await parseError(res);
  if (res.status === 204) return undefined as T;
  const text = await res.text();
  return (text.trim() ? JSON.parse(text) : undefined) as T;
}
