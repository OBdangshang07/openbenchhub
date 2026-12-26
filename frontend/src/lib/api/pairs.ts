/**
 * 匿名/社区对比轮次（comparison rounds）API，契约见 docs/ANONYMOUS_ROUNDS.md，
 * 类型全部取自生成契约 contracts/api-types.d.ts。
 *
 * 纪律：投票/推进前响应绝不包含模型名与作品 ID；仅在显式 reveal 后
 * RoundView.results 才有 RevealedArtifact。GET/POST 轮次响应为 no-store。
 */
import { request } from '../client';
import type { BodyOf } from '../client';
import type { ComparisonMode, RoundView } from '../types';

/** Account-wide selection and allocation in one request; no implicit community fallback. */
export const quickStartComparison = (avoidVersionId?: string, signal?: AbortSignal) =>
  request('post', '/api/v1/comparisons/quick-start', { body: { avoidVersionId }, signal });

/** 开始/恢复该版本某模式的进行中轮次。无可投候选时返回 ACTIVE 且 pair=null 的空轮次（不抛错）。 */
export const startRound = (versionId: string, mode: ComparisonMode) =>
  request('post', '/api/v1/versions/{id}/comparison-rounds', {
    path: { id: versionId },
    body: { mode },
  });

/** 只读轮次状态（owner）；用于跨标签页冲突等场景的服务端真值同步。 */
export const getRound = (id: string) =>
  request('get', '/api/v1/comparison-rounds/{id}', { path: { id } });

/** 推进到下一组；也用于替换过期/不可用配对（410 后可续发同一组，不保证换新作品）。 */
export const nextRound = (id: string) =>
  request('post', '/api/v1/comparison-rounds/{id}/next', { path: { id } });

/** 结束本轮并揭晓身份；幂等。允许提前结束（当前组可未投票，记为「未投票」）。 */
export const revealRound = (id: string) =>
  request('post', '/api/v1/comparison-rounds/{id}/reveal', { path: { id } });

/** Read-only eligibility and reason; does not allocate a pair. */
export const getComparisonStatus = (versionId: string, mode?: ComparisonMode) =>
  request('get', '/api/v1/versions/{id}/comparison-status', {
    path: { id: versionId },
    query: { mode },
  });

/** 旧「抽一对」包装（轮次感知）。新界面走 startRound，此函数仅保留给旧入口。 */
export const issuePair = (versionId: string, mode?: ComparisonMode) =>
  request('post', '/api/v1/versions/{id}/pairs', {
    path: { id: versionId },
    query: { mode },
  });

export const getPair = (id: string) =>
  request('get', '/api/v1/pairs/{id}', { path: { id } });

/** 投票端点不变；同 choice 重试幂等，409 PAIR_SOURCE_KNOWN / ROUND_CLOSED 由调用方恢复。 */
export const votePair = (id: string, body: BodyOf<'/api/v1/pairs/{id}/vote', 'post'>) =>
  request('post', '/api/v1/pairs/{id}/vote', { path: { id }, body });

export type { RoundView };
