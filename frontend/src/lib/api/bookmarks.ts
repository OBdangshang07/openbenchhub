/** 收藏（收藏）。列表为数组（收藏 slug 列表），非分页对象。 */
import { request } from '../client';

export const listBookmarks = () => request('get', '/api/v1/me/bookmarks');

export const bookmark = (slug: string) =>
  request('put', '/api/v1/benchmarks/{slug}/bookmark', { path: { slug } });

export const unbookmark = (slug: string) =>
  request('delete', '/api/v1/benchmarks/{slug}/bookmark', { path: { slug } });
