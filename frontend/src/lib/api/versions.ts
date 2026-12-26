/** 版本：详情、草稿编辑（expectedRevision）、私有配置、送审。 */
import { request } from '../client';
import type { BodyOf } from '../client';

export const getVersion = (id: string) =>
  request('get', '/api/v1/versions/{id}', { path: { id } });

/** 编辑草稿必须携带 expectedRevision；编辑会清除既有答案与 grader。 */
export const updateVersion = (id: string, body: BodyOf<'/api/v1/versions/{id}', 'put'>) =>
  request('put', '/api/v1/versions/{id}', { path: { id }, body });

/** 以下两项私有配置仅作者/管理员可见，不得塞进公开页数据。 */
export const getNumericKey = (id: string) =>
  request('get', '/api/v1/versions/{id}/numeric-key', { path: { id } });

export const putNumericKey = (id: string, body: BodyOf<'/api/v1/versions/{id}/numeric-key', 'put'>) =>
  request('put', '/api/v1/versions/{id}/numeric-key', { path: { id }, body });

export const getGrader = (id: string) =>
  request('get', '/api/v1/versions/{id}/grader', { path: { id } });

export const putGrader = (id: string, body: BodyOf<'/api/v1/versions/{id}/grader', 'put'>) =>
  request('put', '/api/v1/versions/{id}/grader', { path: { id }, body });

export const getGraderPrivate = (id: string) =>
  request('get', '/api/v1/versions/{id}/grader/private', { path: { id } });

export const requestReview = (id: string) =>
  request('post', '/api/v1/versions/{id}/request-review', { path: { id } });
