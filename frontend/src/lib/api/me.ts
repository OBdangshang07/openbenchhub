/** 「个人中心」系列：全部为分页对象（page 从 0 开始）。 */
import { request } from '../client';
import type { QueryOf } from '../client';

type PageQuery = QueryOf<'/api/v1/me/versions', 'get'>;

export const myVersions = (query?: PageQuery) =>
  request('get', '/api/v1/me/versions', { query });

export const mySubmissions = (query?: QueryOf<'/api/v1/me/submissions', 'get'>) =>
  request('get', '/api/v1/me/submissions', { query });

export const myReviewAssignments = (query?: QueryOf<'/api/v1/me/review-assignments', 'get'>) =>
  request('get', '/api/v1/me/review-assignments', { query });

export const myJobs = (query?: QueryOf<'/api/v1/me/jobs', 'get'>) =>
  request('get', '/api/v1/me/jobs', { query });

export const myControlledRuns = (query?: QueryOf<'/api/v1/me/controlled-runs', 'get'>) =>
  request('get', '/api/v1/me/controlled-runs', { query });

export const myCollections = (query?: QueryOf<'/api/v1/me/collections', 'get'>) =>
  request('get', '/api/v1/me/collections', { query });

export const myReports = (query?: QueryOf<'/api/v1/me/reports', 'get'>) =>
  request('get', '/api/v1/me/reports', { query });
