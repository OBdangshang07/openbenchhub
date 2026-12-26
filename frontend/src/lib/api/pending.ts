/**
 * 浏览器会话 / 邮箱找回 / 存储管理 / 通知 / 管理工作台 API。
 * 类型全部取自生成契约 contracts/api-types.d.ts（本文件保留 pending.ts 路径以避免无意义改名）。
 */
import { request } from '../client';
import type { BodyOf, QueryOf, ResponseOf } from '../client';

/* ---- 浏览器会话（HttpOnly cookie，不返回 token） ---- */
export type BrowserSession = ResponseOf<'/api/v1/auth/browser/session', 'get'>;

export const browserLogin = (body: BodyOf<'/api/v1/auth/browser/login', 'post'>) =>
  request('post', '/api/v1/auth/browser/login', { body });

export const browserRegister = (body: BodyOf<'/api/v1/auth/browser/register', 'post'>) =>
  request('post', '/api/v1/auth/browser/register', { body });

export const browserSession = (signal?: AbortSignal) =>
  request('get', '/api/v1/auth/browser/session', { anonymousRetry: false, signal });

export const browserLogout = () => request('post', '/api/v1/auth/browser/logout');

export const emailCodeCapabilities = () => request('get', '/api/v1/auth/browser/email-code/capabilities', { anonymousRetry: false });
export const requestEmailCode = (body: BodyOf<'/api/v1/auth/browser/email-code/request', 'post'>) => request('post', '/api/v1/auth/browser/email-code/request', { body });
export const browserEmailCodeLogin = (body: BodyOf<'/api/v1/auth/browser/email-code/login', 'post'>) => request('post', '/api/v1/auth/browser/email-code/login', { body });

/* ---- 邮箱绑定与找回 ---- */
export type RecoveryCapabilities = ResponseOf<'/api/v1/auth/recovery/capabilities', 'get'>;
export type EmailView = ResponseOf<'/api/v1/auth/email', 'get'>;

/** 公开：站点是否配置了邮件发送（未配置时前端不提供假可用的发送按钮）。 */
export const recoveryCapabilities = () =>
  request('get', '/api/v1/auth/recovery/capabilities', { anonymousRetry: false });

export const getEmail = () => request('get', '/api/v1/auth/email', { anonymousRetry: false });

export const bindEmail = (body: BodyOf<'/api/v1/auth/email/bind', 'post'>) =>
  request('post', '/api/v1/auth/email/bind', { body });

export const confirmEmail = (body: BodyOf<'/api/v1/auth/email/confirm', 'post'>) =>
  request('post', '/api/v1/auth/email/confirm', { body });

export const deleteEmail = (body: BodyOf<'/api/v1/auth/email', 'delete'>) =>
  request('delete', '/api/v1/auth/email', { body });

/** 公开：无论账号是否存在都返回通用成功消息，不泄露账号存在性。 */
export const recoveryRequest = (body: BodyOf<'/api/v1/auth/recovery/request', 'post'>) =>
  request('post', '/api/v1/auth/recovery/request', { body });

/** 公开：重置成功后服务端使全部会话失效。 */
export const recoveryReset = (body: BodyOf<'/api/v1/auth/recovery/reset', 'post'>) =>
  request('post', '/api/v1/auth/recovery/reset', { body });

/* ---- 存储管理 ---- */
export type StorageUsage = ResponseOf<'/api/v1/assets/usage', 'get'>;
export type ManagedAsset = NonNullable<
  NonNullable<ResponseOf<'/api/v1/assets/manage', 'get'>>['items']
>[number];

export const assetUsage = () => request('get', '/api/v1/assets/usage', { anonymousRetry: false });

export const manageAssets = (query: QueryOf<'/api/v1/assets/manage', 'get'>) =>
  request('get', '/api/v1/assets/manage', { query, anonymousRetry: false });

/** 204；仅当前用户未引用且创建超过 1 小时的资产可删。 */
export const deleteAsset = (id: string) =>
  request('delete', '/api/v1/assets/{id}', { path: { id } });

/* ---- 通知 ---- */
export type NotificationItem = NonNullable<
  NonNullable<ResponseOf<'/api/v1/notifications', 'get'>>['items']
>[number];

export const listNotifications = (query: QueryOf<'/api/v1/notifications', 'get'>) =>
  request('get', '/api/v1/notifications', { query, anonymousRetry: false });

export const unreadCount = () =>
  request('get', '/api/v1/notifications/unread-count', { anonymousRetry: false });

export const markNotificationRead = (id: string) =>
  request('post', '/api/v1/notifications/{id}/read', { path: { id } });

export const markAllNotificationsRead = () => request('post', '/api/v1/notifications/read-all');

/* ---- 管理工作台 ---- */
export type AdminWorkbench = ResponseOf<'/api/v1/admin/workbench', 'get'>;
export type WorkbenchItem = NonNullable<NonNullable<AdminWorkbench>['items']>[number];

export const adminWorkbench = () =>
  request('get', '/api/v1/admin/workbench', { anonymousRetry: false });
