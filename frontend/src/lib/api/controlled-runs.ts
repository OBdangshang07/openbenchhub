/** 平台运行：详情与取消。发起见 admin.ts（仅管理员，附幂等键）。 */
import { request } from '../client';

export const getControlledRun = (id: string) =>
  request('get', '/api/v1/controlled-runs/{id}', { path: { id } });

export const cancelControlledRun = (id: string) =>
  request('post', '/api/v1/controlled-runs/{id}/cancel', { path: { id } });
