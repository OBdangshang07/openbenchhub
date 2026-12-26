/** 执行任务：QUEUED → RUNNING → SUCCEEDED/FAILED/CANCELLED。活动页面 3–5s 轮询，完成即停。 */
import { request } from '../client';

export const getJob = (id: string) =>
  request('get', '/api/v1/jobs/{id}', { path: { id } });

export const cancelJob = (id: string) =>
  request('post', '/api/v1/jobs/{id}/cancel', { path: { id } });
