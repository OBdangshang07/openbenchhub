/**
 * 公开模型身份目录与模型档案。
 *
 * 数据源：
 * - GET /api/v1/model-identities            目录检索（默认隐藏 MERGED；status 可选 PENDING/CONFIRMED）
 * - GET /api/v1/model-identities/{id}       身份详情（合并旧 id 返回 MERGED + canonicalId）
 * - GET /api/v1/model-identities/{id}/profile   档案：配置选项 / 选定配置的榜单子集 / 历史固定批次
 *   （实时总榜位置见 lib/api/liveRankings.ts 的 modelLiveRanking）
 * - GET /api/v1/model-identities/{id}/results   实时全结果（按版本分页，保留全榜名次）
 * - GET /api/v1/model-identities/{id}/artifacts 产物清单（链接原作品页）
 * - GET /api/v1/model-identities/resolve    只读归名解析（无写入）
 *
 * 类型全部取自生成契约 contracts/api-types.d.ts，禁止手工猜测字段。
 */
import { request, type QueryOf } from '../client';
import type { components } from '../../../../contracts/api-types';

type S = components['schemas'];

export type ModelIdentityView = S['io.openbenchhub.model.ModelIdentityService.ModelIdentityView'];
export type ModelIdentityAlias = S['io.openbenchhub.model.ModelIdentityService.Alias'];
export type ModelIdentityResolution = S['io.openbenchhub.model.ModelIdentityService.Resolution'];
export type ModelIdentityPage = S['io.openbenchhub.common.PageResultIo.openbenchhub.model.ModelIdentityService.ModelIdentityView'];
export type ModelProfile = S['io.openbenchhub.model.ModelProfileService.Profile'];
export type ModelVersionResult = S['io.openbenchhub.model.ModelProfileService.ModelVersionResult'];
export type ModelVersionResultPage = S['io.openbenchhub.common.PageResultIo.openbenchhub.model.ModelProfileService.ModelVersionResult'];
export type ModelArtifact = S['io.openbenchhub.model.ModelProfileService.ModelArtifact'];
export type ModelArtifactPage = S['io.openbenchhub.common.PageResultIo.openbenchhub.model.ModelProfileService.ModelArtifact'];

export type ModelIdentityListQuery = QueryOf<'/api/v1/model-identities', 'get'>;
export type ModelProfileQuery = QueryOf<'/api/v1/model-identities/{id}/profile', 'get'>;
export type ModelResultsQuery = QueryOf<'/api/v1/model-identities/{id}/results', 'get'>;
export type ModelArtifactsQuery = QueryOf<'/api/v1/model-identities/{id}/artifacts', 'get'>;
export type ModelResolveQuery = QueryOf<'/api/v1/model-identities/resolve', 'get'>;

export const listModelIdentities = (query?: ModelIdentityListQuery) =>
  request('get', '/api/v1/model-identities', { query });

export const getModelIdentity = (id: string) =>
  request('get', '/api/v1/model-identities/{id}', { path: { id } });

export const getModelProfile = (id: string, query?: ModelProfileQuery) =>
  request('get', '/api/v1/model-identities/{id}/profile', { path: { id }, query });

export const listModelResults = (id: string, query?: ModelResultsQuery) =>
  request('get', '/api/v1/model-identities/{id}/results', { path: { id }, query });

export const listModelArtifacts = (id: string, query?: ModelArtifactsQuery) =>
  request('get', '/api/v1/model-identities/{id}/artifacts', { path: { id }, query });

/** 只读归名解析：不产生任何写入；RESOLVED/UNKNOWN/AMBIGUOUS/CONFLICT。 */
export const resolveModelIdentity = (query: ModelResolveQuery) =>
  request('get', '/api/v1/model-identities/resolve', { query });
