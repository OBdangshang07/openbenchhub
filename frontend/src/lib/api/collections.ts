/** 专题合集：创建为草稿，管理员发布；成员绑定固定 versionId；已发布不可编辑。 */
import { request } from '../client';
import type { BodyOf, QueryOf } from '../client';

export const listCollections = (query?: QueryOf<'/api/v1/collections', 'get'>) =>
  request('get', '/api/v1/collections', { query });

export const getCollection = (id: string) =>
  request('get', '/api/v1/collections/{id}', { path: { id } });

export const createCollection = (body: BodyOf<'/api/v1/collections', 'post'>) =>
  request('post', '/api/v1/collections', { body });
