/** 管理后台接口（全部要求 admin 角色；服务端强制鉴权）。 */
import { idempotencyKey, request } from '../client';
import type { BodyOf, QueryOf } from '../client';

/* ---- 基准审核 ---- */
export const adminContentSummary = () => request('get', '/api/v1/admin/content/summary');
export const adminContentVersions = (query?: QueryOf<'/api/v1/admin/content/versions', 'get'>) => request('get', '/api/v1/admin/content/versions', { query });
export const adminContentVersion = (id: string) => request('get', '/api/v1/admin/content/versions/{id}', { path: { id } });
export const adminContentSubmissions = (query?: QueryOf<'/api/v1/admin/content/submissions', 'get'>) => request('get', '/api/v1/admin/content/submissions', { query });
export const adminContentSubmission = (id: string) => request('get', '/api/v1/admin/content/submissions/{id}', { path: { id } });
export const adminRestoreSubmission = (id: string, body: BodyOf<'/api/v1/admin/submissions/{id}/restore', 'post'>) => request('post', '/api/v1/admin/submissions/{id}/restore', { path: { id }, body });
export const adminPendingReviews = () => request('get', '/api/v1/admin/reviews');

export const adminReviewVersion = (id: string, body: BodyOf<'/api/v1/admin/versions/{id}/review', 'post'>) =>
  request('post', '/api/v1/admin/versions/{id}/review', { path: { id }, body });

export const adminWithdrawVersion = (id: string, body: BodyOf<'/api/v1/admin/versions/{id}/withdraw', 'post'>) =>
  request('post', '/api/v1/admin/versions/{id}/withdraw', { path: { id }, body });

/* ---- 合集 ---- */
export const adminCollections = (query?: QueryOf<'/api/v1/admin/collections', 'get'>) =>
  request('get', '/api/v1/admin/collections', { query });

export const adminPublishCollection = (id: string) =>
  request('post', '/api/v1/admin/collections/{id}/publish', { path: { id } });

export const adminWithdrawCollection = (id: string, body: BodyOf<'/api/v1/admin/collections/{id}/withdraw', 'post'>) =>
  request('post', '/api/v1/admin/collections/{id}/withdraw', { path: { id }, body });

/* ---- 举报 ---- */
export const adminReports = (query?: QueryOf<'/api/v1/admin/reports', 'get'>) =>
  request('get', '/api/v1/admin/reports', { query });

export const adminResolveReport = (id: string, body: BodyOf<'/api/v1/admin/reports/{id}/resolve', 'post'>) =>
  request('post', '/api/v1/admin/reports/{id}/resolve', { path: { id }, body });

/* ---- 作品与评审 ---- */
export const adminHideSubmission = (id: string, body: BodyOf<'/api/v1/admin/submissions/{id}/hide', 'post'>) =>
  request('post', '/api/v1/admin/submissions/{id}/hide', { path: { id }, body });

export const adminRubricReview = (id: string, body: BodyOf<'/api/v1/admin/submissions/{id}/rubric-reviews', 'post'>) =>
  request('post', '/api/v1/admin/submissions/{id}/rubric-reviews', { path: { id }, body });

export const adminAuxiliaryJudgement = (id: string, body: BodyOf<'/api/v1/admin/submissions/{id}/auxiliary-judgements', 'post'>) =>
  request('post', '/api/v1/admin/submissions/{id}/auxiliary-judgements', { path: { id }, body });

export const adminAssignReview = (body: BodyOf<'/api/v1/admin/review-assignments', 'post'>) =>
  request('post', '/api/v1/admin/review-assignments', { body });

export const adminCancelAssignment = (id: string) =>
  request('post', '/api/v1/admin/review-assignments/{id}/cancel', { path: { id } });

/* ---- 账户（不能通过此接口禁用管理员） ---- */
export const adminUsers = (query?: QueryOf<'/api/v1/admin/users', 'get'>) =>
  request('get', '/api/v1/admin/users', { query });

export const adminDisableUser = (id: string, body: BodyOf<'/api/v1/admin/users/{id}/disable', 'post'>) =>
  request('post', '/api/v1/admin/users/{id}/disable', { path: { id }, body });

export const adminSetUserRole = (id: string, body: BodyOf<'/api/v1/admin/users/{id}/role', 'post'>) =>
  request('post', '/api/v1/admin/users/{id}/role', { path: { id }, body });

/* ---- 目录注册（注册后不可覆盖，变更创建新 revision） ---- */
export const adminCreateModel = (body: BodyOf<'/api/v1/admin/models', 'post'>) =>
  request('post', '/api/v1/admin/models', { body });

export const adminCreateHarness = (body: BodyOf<'/api/v1/admin/harnesses', 'post'>) =>
  request('post', '/api/v1/admin/harnesses', { body });

/* ---- 测试集 ---- */
export const adminCreateSuite = (body: BodyOf<'/api/v1/admin/suites', 'post'>) =>
  request('post', '/api/v1/admin/suites', { body });

export const adminPublishSuite = (id: string) =>
  request('post', '/api/v1/admin/suites/{id}/publish', { path: { id } });

/* ---- 执行节点（token 只在创建响应出现一次） ---- */
export const adminWorkers = () => request('get', '/api/v1/admin/workers');

export const adminRegisterWorker = (body: BodyOf<'/api/v1/admin/workers', 'post'>) =>
  request('post', '/api/v1/admin/workers', { body });

export const adminRevokeWorker = (id: string) =>
  request('delete', '/api/v1/admin/workers/{id}', { path: { id } });

/* ---- 平台运行（附幂等键；不自动重试可能已计费的模型请求） ---- */
export const adminStartControlledRun = (
  body: BodyOf<'/api/v1/admin/controlled-runs', 'post'>,
  idemKey: string = idempotencyKey(),
) =>
  request('post', '/api/v1/admin/controlled-runs', {
    body,
    headers: { 'Idempotency-Key': idemKey },
  });

/* ---- 审计 ---- */
export const adminAudit = (query?: QueryOf<'/api/v1/admin/audit', 'get'>) =>
  request('get', '/api/v1/admin/audit', { query });
