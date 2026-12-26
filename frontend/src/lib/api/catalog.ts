/** 启动目录：枚举与能力发现（codeExecution / controlledModelRuns / auxiliaryJudge …） */
import { request } from '../client';

export const getCatalog = () => request('get', '/api/v1/catalog');
