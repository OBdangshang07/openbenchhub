/** 固定测试集与榜单。样本不足时 entries=[]；95% 区间为 Hoeffding 区间，重叠者不算显著优胜。 */
import { request } from '../client';
import type { QueryOf } from '../client';
import type { BodyOf } from '../client';

export const createSuite = (body: BodyOf<'/api/v1/suites', 'post'>, idemKey?: string) =>
  request('post', '/api/v1/suites', { body, ...(idemKey ? { headers: { 'Idempotency-Key': idemKey } } : {}) });
export const updateSuite = (id: string, body: BodyOf<'/api/v1/suites/{id}', 'put'>) => request('put', '/api/v1/suites/{id}', { path: { id }, body });
export const requestSuiteReview = (id: string) => request('post', '/api/v1/suites/{id}/request-review', { path: { id } });
export const suiteHistory = (id: string) => request('get', '/api/v1/suites/{id}/versions', { path: { id } });
export const mySuites = (page = 0) => request('get', '/api/v1/me/suites', { query: { page, size: 20 } });
export const suiteReviewQueue = (status = 'IN_REVIEW', page = 0) => request('get', '/api/v1/admin/suites', { query: { status, page, size: 20 } });
export const reviewSuite = (id: string, body: BodyOf<'/api/v1/admin/suites/{id}/review', 'post'>) => request('post', '/api/v1/admin/suites/{id}/review', { path: { id }, body });
export const withdrawSuite = (id: string, note: string) => request('post', '/api/v1/admin/suites/{id}/withdraw', { path: { id }, body: { note } });

export const listSuites = (query?: QueryOf<'/api/v1/suites', 'get'>) =>
  request('get', '/api/v1/suites', { query });

export const getSuite = (id: string) =>
  request('get', '/api/v1/suites/{id}', { path: { id } });

export const getLeaderboard = (id: string) =>
  request('get', '/api/v1/suites/{id}/leaderboard', { path: { id } });
