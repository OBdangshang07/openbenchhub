/**
 * 上传（XHR 真实字节进度）：fetch 没有 upload 进度事件，这里用 XMLHttpRequest。
 *
 * - 与 client.ts 相同的鉴权语义：withCredentials（HttpOnly cookie）+ X-OBH-Browser 防 CSRF 标记，
 *   内存中有 Bearer 令牌时附 Authorization；
 * - onProgress(percent, status)：status 为 'uploading'（字节在途）或 'processing'
 *   （100% 已发出、等待服务端响应——界面应显示「服务器处理中…」而非停滞的 100%）；
 * - 返回 { promise, cancel }：cancel() 调用 xhr.abort()，promise 以 UploadCancelledError 拒绝。
 *   调用方用 isUploadCancelled 区分取消与失败：取消不得当作成功，也不弹错误 toast；
 *   注意取消时请求可能已到达服务器，文案不得承诺「服务器未收到」。
 * - 错误体 {code,message,requestId,fields} 解析为 ApiError（复用 client.ts）；
 *   413 统一改写为超限说明；429 读取 Retry-After 秒数；网络层失败为 ApiError(0,'NETWORK')；
 * - 401 走 client 的会话代次失效处理：仅在请求发出后会话代次未变时清除，
 *   不误清刚登录的新会话；
 * - 展示文件名一律取服务端返回的 asset.filename，不以 file.name 为准。
 */
import { ApiError, browserCsrfHeaders, expireSessionIfCurrent, sessionEpoch, sessionToken, type ErrorBody } from './client';
import type { AssetView } from './types';

export type UploadPurpose = 'RESOURCE' | 'SUBMISSION';

/** 上传状态机：字节在途 → 等待服务端处理响应。 */
export type UploadStatus = 'uploading' | 'processing';

/** 上传超时：5 分钟（单文件上限 50 MiB，慢速链路亦足够）。 */
const UPLOAD_TIMEOUT_MS = 5 * 60 * 1000;

export interface UploadHandlers {
  onProgress?: (percent: number, status: UploadStatus) => void;
  signal?: AbortSignal;
  entrypoint?: string;
}

export interface UploadHandle {
  promise: Promise<AssetView>;
  cancel: () => void;
}

/** 用户主动取消：name 固定 'AbortError'，用 isUploadCancelled 判定。 */
export class UploadCancelledError extends Error {
  readonly cancelled = true;
  constructor() {
    super('已取消上传');
    this.name = 'AbortError';
  }
}

export function isUploadCancelled(e: unknown): e is UploadCancelledError {
  return e instanceof UploadCancelledError;
}

/** 413 统一说明：单文件 ≤50 MiB；ZIP ≤256 项、展开 ≤50 MiB。 */
export const UPLOAD_TOO_LARGE_MESSAGE = '文件超限（≤50 MiB；ZIP ≤256 项、展开 ≤50 MiB）';

function parseRetryAfter(xhr: XMLHttpRequest): number | undefined {
  const raw = xhr.getResponseHeader('Retry-After');
  if (raw === null) return undefined;
  const seconds = Number.parseInt(raw, 10);
  return Number.isFinite(seconds) && seconds > 0 ? seconds : undefined;
}

/** 与 client.ts parseError 相同的语义：保留服务端 code/message/requestId/fields。 */
function toApiError(xhr: XMLHttpRequest): ApiError {
  let body: ErrorBody = {};
  try {
    body = JSON.parse(xhr.responseText) as ErrorBody;
  } catch {
    /* 非 JSON 错误体 */
  }
  const message = xhr.status === 413
    ? UPLOAD_TOO_LARGE_MESSAGE
    : (body.message ?? `请求失败（HTTP ${xhr.status}）`);
  return new ApiError(
    xhr.status,
    body.code ?? `HTTP_${xhr.status}`,
    message,
    body.requestId,
    body.fields,
    xhr.status === 429 ? parseRetryAfter(xhr) : undefined,
  );
}

export function uploadWithProgress(file: File, purpose: UploadPurpose, handlers: UploadHandlers = {}): UploadHandle {
  /* 已中止的 signal：立即拒绝，绝不发送请求。 */
  if (handlers.signal?.aborted) {
    return { promise: Promise.reject(new UploadCancelledError()), cancel: () => {} };
  }
  const xhr = new XMLHttpRequest();
  /* 请求发出前的会话代次：401 时仅当代次未变才清会话，不误清刚登录的新会话。 */
  const epoch = sessionEpoch();
  const onSignalAbort = () => xhr.abort();
  const promise = new Promise<AssetView>((resolve, reject) => {
    const cleanup = () => handlers.signal?.removeEventListener('abort', onSignalAbort);
    xhr.open('POST', '/api/v1/assets');
    xhr.withCredentials = true;
    xhr.timeout = UPLOAD_TIMEOUT_MS;
    for (const [k, v] of Object.entries(browserCsrfHeaders('post'))) xhr.setRequestHeader(k, v);
    const token = sessionToken();
    if (token) xhr.setRequestHeader('Authorization', `Bearer ${token}`);

    xhr.upload.onprogress = (ev) => {
      if (!ev.lengthComputable || ev.total <= 0) return;
      const percent = Math.min(100, Math.round((ev.loaded / ev.total) * 100));
      handlers.onProgress?.(percent, percent >= 100 ? 'processing' : 'uploading');
    };
    /* 字节全部发出、开始等待响应：无论 progress 是否报过 100%，都进入「服务器处理中」状态。 */
    xhr.upload.onload = () => handlers.onProgress?.(100, 'processing');

    xhr.onload = () => {
      cleanup();
      if (xhr.status >= 200 && xhr.status < 300) {
        try {
          resolve(JSON.parse(xhr.responseText) as AssetView);
        } catch {
          reject(new ApiError(0, 'INVALID_RESPONSE', '服务端响应无法解析，请重试。'));
        }
      } else {
        if (xhr.status === 401) expireSessionIfCurrent(epoch);
        reject(toApiError(xhr));
      }
    };
    xhr.onerror = () => { cleanup(); reject(new ApiError(0, 'NETWORK', '暂时无法连接服务，请检查网络后重试。')); };
    xhr.ontimeout = () => { cleanup(); reject(new ApiError(0, 'NETWORK', '上传超时，请检查网络后重试。')); };
    xhr.onabort = () => { cleanup(); reject(new UploadCancelledError()); };

    handlers.signal?.addEventListener('abort', onSignalAbort, { once: true });

    // 浏览器自带 multipart boundary，勿设 Content-Type
    const formData = new FormData();
    formData.set('purpose', purpose);
    formData.set('file', file);
    if (handlers.entrypoint) formData.set('entrypoint', handlers.entrypoint);
    xhr.send(formData);
  });
  return { promise, cancel: () => xhr.abort() };
}
