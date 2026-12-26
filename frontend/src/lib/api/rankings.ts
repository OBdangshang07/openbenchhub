import { request, type BodyOf, type QueryOf } from '../client';
export type Track = 'COMMUNITY' | 'PLATFORM';
/** 偏好榜来源筛选：ALL 默认 / ANONYMOUS（按 comparison_rounds.mode 识别）/ COMMUNITY。取自生成契约。 */
export type PreferenceSource = NonNullable<QueryOf<'/api/v1/rankings/versions/{id}/preferences', 'get'>['source']>;
export const versionRanking = (id: string, track: Track) => request('get', '/api/v1/rankings/versions/{id}', { path: { id }, query: { track } });
/**
 * 实时作品偏好榜（docs/PREFERENCE_RANKING_V2.md，policy=LIVE_ARTIFACT_PREFERENCE_V2）。
 * 与对比支持范围一致（TEXT/STATIC_SITE 等），不按评测方式（HUMAN_PAIRWISE）门控；
 * supported=false 时前端保留原成绩页。
 */
export const versionPreferences = (id: string, track: Track, source: PreferenceSource = 'ALL') =>
  request('get', '/api/v1/rankings/versions/{id}/preferences', { path: { id }, query: { track, source } });
export const suiteRanking = (id: string, track: Track) => request('get', '/api/v1/rankings/suites/{id}', { path: { id }, query: { track } });
export const globalRanking = (track: Track, snapshotId?: string) => request('get', '/api/v1/rankings/global', { query: { track, snapshotId } });
export const globalRankingDiagnostics = (track: Track, snapshotId?: string) => request('get', '/api/v1/rankings/global/diagnostics', { query: { track, snapshotId } });
export const rankingSnapshots = (page = 0) => request('get', '/api/v1/rankings/snapshots', { query: { page, size: 20 } });
export const rankingPool = () => request('get', '/api/v1/admin/rankings/pool');
export const admitRanking = (versionId: string, body: BodyOf<'/api/v1/admin/rankings/pool/{versionId}', 'put'>) => request('put', '/api/v1/admin/rankings/pool/{versionId}', { path: { versionId }, body });
export const removeRanking = (versionId: string) => request('delete', '/api/v1/admin/rankings/pool/{versionId}', { path: { versionId } });
export const previewRanking = (minimumSamples: number) => request('get', '/api/v1/admin/rankings/preview', { query: { minimumSamples } });
export const publishRanking = (body: BodyOf<'/api/v1/admin/rankings/snapshots', 'post'>) => request('post', '/api/v1/admin/rankings/snapshots', { body });
