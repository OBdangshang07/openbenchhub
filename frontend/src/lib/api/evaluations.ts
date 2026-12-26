/** 评测：结果历史、人工评分、纠错（current/supersedesId 语义）、辅助评语。 */
import { request } from '../client';
import type { BodyOf } from '../client';

/** 评测历史（数组）；取 current=true 为最新意见，历史保留展示，不重复平均。 */
export const listEvaluations = (submissionId: string) =>
  request('get', '/api/v1/submissions/{id}/evaluations', { path: { id: submissionId } });

/** 获分配的评审人提交量表；UNVERIFIABLE 必须 ratings={}、score=null。 */
export const submitReview = (submissionId: string, body: BodyOf<'/api/v1/submissions/{id}/reviews', 'post'>) =>
  request('post', '/api/v1/submissions/{id}/reviews', { path: { id: submissionId }, body });

/** 原评审人纠错：提交新的 RubricInput，旧记录保留。 */
export const correctEvaluation = (evaluationId: string, body: BodyOf<'/api/v1/evaluations/{id}/corrections', 'post'>) =>
  request('post', '/api/v1/evaluations/{id}/corrections', { path: { id: evaluationId }, body });

/** 辅助模型评语：仅建议文字，不作为正式 score 或已核实引用。 */
export const listAuxiliaryJudgements = (submissionId: string) =>
  request('get', '/api/v1/submissions/{id}/auxiliary-judgements', { path: { id: submissionId } });
