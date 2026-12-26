/** 模型目录（可以为空；社区声明字段不强制对应目录）。 */
import { request } from '../client';

export const listModels = () => request('get', '/api/v1/models');
