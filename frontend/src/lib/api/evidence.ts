/** 研究证据：发布后提交一次，绑定 contentHash，不可覆盖；引用核查可用 supersedesId 修正评分。 */
import { request } from '../client';
import type { BodyOf } from '../client';

export const getEvidence = (submissionId: string) =>
  request('get', '/api/v1/submissions/{id}/evidence', { path: { id: submissionId } });

export const submitEvidence = (submissionId: string, body: BodyOf<'/api/v1/submissions/{id}/evidence', 'post'>) =>
  request('post', '/api/v1/submissions/{id}/evidence', { path: { id: submissionId }, body });

export const submitCitationCheck = (submissionId: string, body: BodyOf<'/api/v1/submissions/{id}/citation-checks', 'post'>) =>
  request('post', '/api/v1/submissions/{id}/citation-checks', { path: { id: submissionId }, body });
