import { idempotencyKey, request } from '../client';
import type { BodyOf, QueryOf } from '../client';

export const listDiscussions = (slug: string, query?: QueryOf<'/api/v1/benchmarks/{slug}/discussions', 'get'>) =>
  request('get', '/api/v1/benchmarks/{slug}/discussions', { path: { slug }, query });
export const postDiscussion = (slug: string, body: BodyOf<'/api/v1/benchmarks/{slug}/discussions', 'post'>, key = idempotencyKey()) =>
  request('post', '/api/v1/benchmarks/{slug}/discussions', { path: { slug }, body, headers: { 'Idempotency-Key': key } });
export const deleteDiscussion = (id: string) =>
  request('delete', '/api/v1/discussions/{id}', { path: { id } });
