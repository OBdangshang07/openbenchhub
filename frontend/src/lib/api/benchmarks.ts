/** 基准目录与创建。列表仅含各基准的最近发布版本；tag 精确匹配。 */
import { request } from '../client';
import type { BodyOf, QueryOf } from '../client';

export type BenchmarkListQuery = QueryOf<'/api/v1/benchmarks', 'get'>;

export const listBenchmarks = (query?: BenchmarkListQuery) =>
  request('get', '/api/v1/benchmarks', { query });

export const createBenchmark = (body: BodyOf<'/api/v1/benchmarks', 'post'>, idempotencyKey?: string) =>
  request('post', '/api/v1/benchmarks', { body, ...(idempotencyKey ? { headers: { 'Idempotency-Key': idempotencyKey } } : {}) });

/** 版本历史（数组，非分页）。 */
export const versionHistory = (slug: string) =>
  request('get', '/api/v1/benchmarks/{slug}/versions', { path: { slug } });

export const addVersion = (slug: string, body: BodyOf<'/api/v1/benchmarks/{slug}/versions', 'post'>) =>
  request('post', '/api/v1/benchmarks/{slug}/versions', { path: { slug }, body });
