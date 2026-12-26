/** 社区票数统计：作品计数，不是模型 Elo。 */
import { request } from '../client';

export const getStatistics = (versionId: string) =>
  request('get', '/api/v1/versions/{id}/statistics', { path: { id: versionId } });
