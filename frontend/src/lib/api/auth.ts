/** 认证：register / login / logout / logout-all / change-password / profile / me */
import { request } from '../client';
import type { BodyOf, ResponseOf } from '../client';

export type SessionResponse = ResponseOf<'/api/v1/auth/login', 'post'>;
export type MeResponse = ResponseOf<'/api/v1/auth/me', 'get'>;

export const register = (body: BodyOf<'/api/v1/auth/register', 'post'>) =>
  request('post', '/api/v1/auth/register', { body });

export const login = (body: BodyOf<'/api/v1/auth/login', 'post'>) =>
  request('post', '/api/v1/auth/login', { body });

export const logout = () => request('post', '/api/v1/auth/logout');

export const logoutAll = () => request('post', '/api/v1/auth/logout-all');

export const changePassword = (body: BodyOf<'/api/v1/auth/change-password', 'post'>) =>
  request('post', '/api/v1/auth/change-password', { body });

/** 更新显示名，返回最新 Actor；调用方负责更新 store。 */
export const updateProfile = (body: BodyOf<'/api/v1/auth/profile', 'put'>) =>
  request('put', '/api/v1/auth/profile', { body });

/** 从服务端确认当前会话与角色。 */
export const me = () => request('get', '/api/v1/auth/me');
