/** Harness 目录。 */
import { request } from '../client';

export const listHarnesses = () => request('get', '/api/v1/harnesses');
