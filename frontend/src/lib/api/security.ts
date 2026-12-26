import { requestRaw, type Page } from '../client';
export interface RegistrationCapability { enabled: boolean; challenge: { required: boolean; siteKey: string } }
export interface SecurityAccount { id: string; login: string; displayName: string; role: string; disabled: boolean; trustLevel: string; votesExcluded: boolean; createdAt: string; registrationIp: string | null; submissions: number; votes: number }
export type SecurityAction = 'SUSPEND' | 'ENABLE' | 'EXCLUDE_VOTES' | 'RESTORE_VOTES' | 'TRUST' | 'RESTRICT' | 'QUARANTINE';
export const registrationCapabilities = () => requestRaw<RegistrationCapability>('get', '/api/v1/auth/registration/capabilities');
export const securityAccounts = (q: string, page: number) => requestRaw<Page<SecurityAccount>>('get', '/api/v1/admin/security/accounts', { query: { q, page, size: 20 }, anonymousRetry: false });
export const securityAction = (accountIds: string[], action: SecurityAction, note: string) => requestRaw<{affected: number}>('post', '/api/v1/admin/security/actions', { body: { accountIds, action, note } });
export const adminConfirmation = (currentPassword: string) => requestRaw<{ expiresAt: string }>('post', '/api/v1/auth/admin/step-up', { body: { currentPassword } });
