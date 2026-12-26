/** 内容举报：targetType=VERSION/SUBMISSION。resolve 不会自动隐藏被举报内容。 */
import { request } from '../client';
import type { BodyOf } from '../client';

export const submitReport = (body: BodyOf<'/api/v1/reports', 'post'>) =>
  request('post', '/api/v1/reports', { body });
