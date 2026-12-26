/**
 * 模型身份管理（全部要求 admin 角色；服务端强制鉴权，操作均入审计日志）。
 * 类型取自生成契约 contracts/api-types.d.ts；公开目录列表走同一匿名可读的
 * GET /api/v1/model-identities（管理员可见全部状态，含未被作品引用的待确认条目）。
 */
import { request, type Page } from '../client';
import type { BodyOf, QueryOf } from '../client';
import type { components } from '../types';

type S = components['schemas'];
export type ModelIdentityView = S['io.openbenchhub.model.ModelIdentityService.ModelIdentityView'];
export type ModelIdentityInput = S['io.openbenchhub.model.ModelIdentityService.Input'];
export type ModelAlias = S['io.openbenchhub.model.ModelIdentityService.Alias'];
export type ModelAliasInput = S['io.openbenchhub.model.ModelIdentityService.AliasInput'];
export type ModelAssignmentInput = S['io.openbenchhub.model.ModelIdentityService.AssignmentInput'];
export type ModelMergeInput = S['io.openbenchhub.model.ModelIdentityService.MergeInput'];
export type ModelMergePreview = S['io.openbenchhub.model.ModelIdentityService.MergePreview'];
export type ModelBackfillInput = S['io.openbenchhub.model.ModelIdentityService.BackfillInput'];
export type ModelBackfillItem = S['io.openbenchhub.model.ModelIdentityService.BackfillItem'];
export type ModelBackfillPreview = S['io.openbenchhub.model.ModelIdentityService.BackfillPreview'];
export type ModelResolution = S['io.openbenchhub.model.ModelIdentityService.Resolution'];

export type ModelIdentityPage = Page<ModelIdentityView>;

/* ---- 目录查询（匿名可读；status 省略时隐藏 MERGED） ---- */
export const listModelIdentities = (query?: QueryOf<'/api/v1/model-identities', 'get'>) =>
  request('get', '/api/v1/model-identities', { query });

export const modelIdentityDetail = (id: string) =>
  request('get', '/api/v1/model-identities/{id}', { path: { id } });

/* ---- 创建与编辑（note 必填，入审计日志） ---- */
export const adminCreateModelIdentity = (body: BodyOf<'/api/v1/admin/model-identities', 'post'>) =>
  request('post', '/api/v1/admin/model-identities', { body });

export const adminUpdateModelIdentity = (id: string, body: BodyOf<'/api/v1/admin/model-identities/{id}', 'put'>) =>
  request('put', '/api/v1/admin/model-identities/{id}', { path: { id }, body });

/* ---- 别名（scope 为可选厂商命名空间，空代表全球；允许歧义） ---- */
export const adminModelAliases = (id: string) =>
  request('get', '/api/v1/admin/model-identities/{id}/aliases', { path: { id } });

export const adminAddModelAlias = (id: string, body: BodyOf<'/api/v1/admin/model-identities/{id}/aliases', 'post'>) =>
  request('post', '/api/v1/admin/model-identities/{id}/aliases', { path: { id }, body });

export const adminRevokeModelAlias = (id: string, aliasId: string, note: string) =>
  request('delete', '/api/v1/admin/model-identities/{id}/aliases/{aliasId}', {
    path: { id, aliasId },
    query: { note },
  });

/* ---- 合并（先预览再执行；revision 须与预览一致，防止期间映射变动） ---- */
export const adminModelMergePreview = (id: string, targetId: string) =>
  request('get', '/api/v1/admin/model-identities/{id}/merge-preview', {
    path: { id },
    query: { targetId },
  });

export const adminMergeModelIdentity = (id: string, body: BodyOf<'/api/v1/admin/model-identities/{id}/merge', 'post'>) =>
  request('post', '/api/v1/admin/model-identities/{id}/merge', { path: { id }, body });

export const adminUndoMergeModelIdentity = (id: string, body: BodyOf<'/api/v1/admin/model-identities/{id}/undo-merge', 'post'>) =>
  request('post', '/api/v1/admin/model-identities/{id}/undo-merge', { path: { id }, body });

/* ---- 归属更正与受控目录关联 ---- */
export const adminCorrectSubmissionModel = (id: string, body: BodyOf<'/api/v1/admin/submissions/{id}/model-identity', 'put'>) =>
  request('put', '/api/v1/admin/submissions/{id}/model-identity', { path: { id }, body });

export const adminLinkCatalogIdentity = (id: string, body: BodyOf<'/api/v1/admin/models/{id}/identity', 'put'>) =>
  request('put', '/api/v1/admin/models/{id}/identity', { path: { id }, body });

/* ---- 回填（预览返回剩余量与样本；执行分批，limit 1–100，不自动执行） ---- */
export const adminModelBackfillPreview = () =>
  request('get', '/api/v1/admin/model-identities/backfill');

export const adminModelBackfill = (body: BodyOf<'/api/v1/admin/model-identities/backfill', 'post'>) =>
  request('post', '/api/v1/admin/model-identities/backfill', { body });
