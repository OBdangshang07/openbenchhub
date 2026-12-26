import { request } from '../client';
import type { components } from '../types';

export type EngagementStats = components['schemas']['io.openbenchhub.community.EngagementService.Stats'];
export type EngagementType = NonNullable<EngagementStats['type']>;
export const getEngagement = (type: EngagementType, id: string) =>
  request('get', '/api/v1/engagement/{type}/{id}', { path: { type, id } });
export const recordView = (type: EngagementType, id: string) =>
  request('post', '/api/v1/engagement/{type}/{id}/view', { path: { type, id } });
export const likeContent = (type: EngagementType, id: string) =>
  request('put', '/api/v1/engagement/{type}/{id}/like', { path: { type, id } });
export const unlikeContent = (type: EngagementType, id: string) =>
  request('delete', '/api/v1/engagement/{type}/{id}/like', { path: { type, id } });
