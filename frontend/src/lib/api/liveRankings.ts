/**
 * 自动实时总榜（docs/LIVE_RANKING_FRONTEND_CONTRACT.en.md）。
 *
 * 类型全部取自生成契约 contracts/api-types.d.ts（LiveRankingService.*），这里只起别名。
 * 本文件只做网络读写，不计算任何分数、名次或收录资格。
 */
import { request } from '../client';
import type { components } from '../types';

type S = components['schemas'];

export type LiveScope = NonNullable<S['io.openbenchhub.ranking.LiveRankingService.LiveBoard']['scope']>;
export type LiveTrack = NonNullable<S['io.openbenchhub.ranking.LiveRankingService.LiveBoard']['track']>;
export type LiveMetric = NonNullable<S['io.openbenchhub.ranking.LiveRankingService.LiveBoard']['metric']>;
export type LiveSource = NonNullable<S['io.openbenchhub.ranking.LiveRankingService.LiveBoard']['source']>;

export type RankingIdentity = S['io.openbenchhub.ranking.RankingService.Identity'];
export type LiveMember = S['io.openbenchhub.ranking.RankingService.Member'];
export type LiveDomain = S['io.openbenchhub.ranking.RankingService.Domain'];
export type LivePart = S['io.openbenchhub.ranking.LiveRankingService.LivePart'];
export type LiveRow = S['io.openbenchhub.ranking.LiveRankingService.LiveRow'];
export type LiveBoard = S['io.openbenchhub.ranking.LiveRankingService.LiveBoard'];
export type LivePoolState = S['io.openbenchhub.ranking.LiveRankingService.PoolState'];
export type LiveExclusionInput = S['io.openbenchhub.ranking.LiveRankingService.ExclusionInput'];

export interface LiveQuery {
  track: LiveTrack;
  metric: LiveMetric;
  /** 仅 PREFERENCE 有意义；RULE_SCORE 时不发送。 */
  source: LiveSource;
}

export interface LiveBoardQuery extends LiveQuery {
  scope: LiveScope;
  scopeId?: string;
}

interface CallOptions {
  signal?: AbortSignal;
}

function params(q: LiveQuery): { track: LiveTrack; metric: LiveMetric; source?: LiveSource } {
  return q.metric === 'PREFERENCE' ? { track: q.track, metric: q.metric, source: q.source } : { track: q.track, metric: q.metric };
}

export function liveBoard(q: LiveBoardQuery, opts: CallOptions = {}): Promise<LiveBoard | undefined> {
  return request('get', '/api/v1/rankings/live', {
    query: { scope: q.scope, ...(q.scope === 'SUITE' ? { scopeId: q.scopeId } : {}), ...params(q) },
    signal: opts.signal,
  });
}

export function modelLiveRanking(id: string, q: LiveQuery, opts: CallOptions = {}): Promise<LiveBoard | undefined> {
  return request('get', '/api/v1/model-identities/{id}/live-ranking', { path: { id }, query: params(q), signal: opts.signal });
}

export function livePool(q: LiveQuery, opts: CallOptions = {}): Promise<LivePoolState[] | undefined> {
  return request('get', '/api/v1/admin/rankings/live/pool', { query: params(q), signal: opts.signal });
}

export function setLiveExclusion(benchmarkId: string, body: LiveExclusionInput): Promise<unknown> {
  return request('put', '/api/v1/admin/rankings/live/exclusions/{benchmarkId}', { path: { benchmarkId }, body });
}
