/** 作品：创建（幂等键）、发布、详情。已发布内容不可覆盖，修改须新建提交。 */
import { idempotencyKey, request } from '../client';
import type { BodyOf, QueryOf } from '../client';

export type SubmissionListQuery = QueryOf<'/api/v1/versions/{versionId}/submissions', 'get'>;

export const listSubmissions = (versionId: string, query?: SubmissionListQuery) =>
  request('get', '/api/v1/versions/{versionId}/submissions', { path: { versionId }, query });

/**
 * 同一次创建的重试必须复用完全相同的正文与幂等键；
 * 不传 key 时自动生成一个（调用方如需跨重试复用，请自行保存返回值之外传入的 key）。
 */
export const createSubmission = (
  versionId: string,
  body: BodyOf<'/api/v1/versions/{versionId}/submissions', 'post'>,
  idemKey: string = idempotencyKey(),
) =>
  request('post', '/api/v1/versions/{versionId}/submissions', {
    path: { versionId },
    body,
    headers: { 'Idempotency-Key': idemKey },
  });

export const getSubmission = (id: string) =>
  request('get', '/api/v1/submissions/{id}', { path: { id } });

/** 发布操作幂等；发布后公开。 */
export const sealSubmission = (id: string) =>
  request('post', '/api/v1/submissions/{id}/seal', { path: { id } });

export const updateSubmissionDraft = (id: string, body: BodyOf<'/api/v1/submissions/{id}', 'put'>) =>
  request('put', '/api/v1/submissions/{id}', { path: { id }, body });
export const deleteSubmissionDraft = (id: string) =>
  request('delete', '/api/v1/submissions/{id}', { path: { id } });
export const deleteSubmission = deleteSubmissionDraft;
export const hideSubmission = (id: string) =>
  request('post', '/api/v1/submissions/{id}/hide', { path: { id } });
export const restoreSubmission = (id: string) =>
  request('post', '/api/v1/submissions/{id}/restore', { path: { id } });
export const createDraftPreview = (id: string, entrypoint?: string) =>
  request('post', '/api/v1/submissions/{id}/preview-session', { path: { id }, body: { entrypoint } });

export const updateModelMetadata = (id: string, body: BodyOf<'/api/v1/submissions/{id}/model-metadata', 'put'>) =>
  request('put', '/api/v1/submissions/{id}/model-metadata', { path: { id }, body });
export const batchModelMetadata = (body: BodyOf<'/api/v1/me/submissions/model-metadata', 'post'>) =>
  request('post', '/api/v1/me/submissions/model-metadata', { body });
export const modelMetadataHistory = (id: string) =>
  request('get', '/api/v1/submissions/{id}/model-metadata/history', { path: { id } });
