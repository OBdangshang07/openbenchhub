/**
 * 会话状态：浏览器持久登录走 HttpOnly cookie（POST /auth/browser/*），
 * 不写 localStorage；内存 Bearer 令牌仅保留给旧 API/CLI 兼容路径。
 *
 * - 启动时 restore() 通过 GET /auth/browser/session 恢复会话，路由守卫等待其完成；
 * - 401 清除本地状态；网络故障不伪称注销（restoreError 仅提示，不清状态）；
 * - 跨标签注销经 BroadcastChannel('obh-auth') 同步。
 */
import { computed, ref } from 'vue';
import { defineStore } from 'pinia';
import { ApiError, bindSession } from '@/lib/client';
import * as authApi from '@/lib/api/auth';
import * as pending from '@/lib/api/pending';
import type { Actor } from '@/lib/types';

const AUTH_CHANNEL = 'obh-auth';

export const useAuthStore = defineStore('auth', () => {
  const token = ref<string | null>(null);
  const user = ref<Actor | null>(null);
  const expiresAt = ref<string | null>(null);
  /** 会话代次：每次建立/清除递增；client 据此防止在途旧请求的 401 误清新会话。 */
  const sessionEpoch = ref(0);
  /** 启动会话恢复是否已完成（路由守卫等待）。 */
  const restored = ref(false);
  /** 恢复遇网络故障时给出提示；不代表已注销。 */
  const restoreError = ref<string | null>(null);

  const isAuthenticated = computed(() => !!user.value);
  const isSuperAdmin = computed(() => user.value?.role === 'SUPER_ADMIN');
  const isAdmin = computed(() => isSuperAdmin.value || user.value?.role === 'ADMIN');

  function setSession(session: { accessToken?: string; expiresAt?: string; user?: Actor }): void {
    token.value = session.accessToken ?? null;
    expiresAt.value = session.expiresAt ?? null;
    user.value = session.user ?? null;
    sessionEpoch.value++;
  }

  /** 清除本地会话（401 时由 client 自动调用，也可手动）。 */
  function clearSession(): void {
    token.value = null;
    expiresAt.value = null;
    user.value = null;
    sessionEpoch.value++;
  }

  /* ---- 跨标签注销：本标签退出后，其他标签收到消息同步清除 ---- */
  let channel: BroadcastChannel | null = null;
  try {
    channel = new BroadcastChannel(AUTH_CHANNEL);
    channel.onmessage = (ev) => {
      if (ev.data === 'logout') clearSession();
    };
  } catch {
    channel = null; // 旧浏览器无 BroadcastChannel：退化为单标签语义
  }
  function broadcastLogout(): void {
    try { channel?.postMessage('logout'); } catch { /* 忽略 */ }
  }

  /* ---- 启动恢复：GET /session；401 视为未登录，网络故障/超时不清状态 ----
     有界等待 8 秒：AbortController 实际取消请求，超时/迟到响应不得覆盖状态；
     超时不当成注销、不清 cookie，只给出可重试的连接提示。
     代次防护：请求开始记下 sessionEpoch；成功后 200/401/其他错误写状态前
     必须代次未变——retryRestore 后用户可在登录页完成新登录，旧请求的迟到
     响应（200 覆盖新账号、401 误清新会话）一律作废。 ---- */
  const RESTORE_TIMEOUT_MS = 8_000;
  let restorePromise: Promise<void> | null = null;
  function restore(): Promise<void> {
    if (!restorePromise) {
      const epochAtStart = sessionEpoch.value;
      const current = () => sessionEpoch.value === epochAtStart;
      restorePromise = (async () => {
        const controller = new AbortController();
        const timer = setTimeout(() => controller.abort(), RESTORE_TIMEOUT_MS);
        try {
          const s = await pending.browserSession(controller.signal);
          if (!current()) return; // 迟到响应：会话已换代，作废
          if (s?.user) setSession({ user: s.user, expiresAt: s.expiresAt });
          restoreError.value = null;
        } catch (e) {
          if (!current()) return; // 迟到错误：不得误清新会话或覆盖提示
          if (e instanceof ApiError && e.isUnauthorized) {
            clearSession(); // 无有效 cookie：确定的未登录
            restoreError.value = null;
          } else {
            // 网络故障/超时（AbortError）：不伪称注销，仅记录可重试提示
            restoreError.value = '暂时无法连接服务确认登录状态；已登录的会话不会被清除。';
          }
        } finally {
          clearTimeout(timer);
          restored.value = true;
        }
      })();
    }
    return restorePromise;
  }

  /** 连接提示上的「重试」：重置后重新发起有界恢复。 */
  function retryRestore(): Promise<void> {
    restorePromise = null;
    restored.value = false;
    restoreError.value = null;
    return restore();
  }

  async function login(credentials: { login: string; password: string }): Promise<void> {
    const s = await pending.browserLogin(credentials);
    setSession({ user: s?.user, expiresAt: s?.expiresAt });
  }

  async function emailCodeLogin(input: { email: string; code: string }): Promise<void> {
    const s = await pending.browserEmailCodeLogin(input);
    setSession({ user: s?.user, expiresAt: s?.expiresAt });
  }

  async function register(input: { login: string; password: string; displayName?: string; challengeToken?: string }): Promise<void> {
    const s = await pending.browserRegister(input);
    setSession({ user: s?.user, expiresAt: s?.expiresAt });
  }

  /** 更新显示名：服务端返回最新 Actor，直接同步到本地会话。 */
  async function updateProfile(displayName: string): Promise<void> {
    const actor = await authApi.updateProfile({ displayName });
    if (actor) user.value = actor;
  }

  /**
   * 退出登录：仅在服务端确认（成功，或 401 表明会话本已失效）后才清本地状态并广播；
   * 网络故障等不清状态、不伪称退出，错误抛给调用方提示重试。
   */
  async function logout(): Promise<void> {
    try {
      await pending.browserLogout();
    } catch (e) {
      if (!(e instanceof ApiError && e.isUnauthorized)) throw e;
    }
    clearSession();
    broadcastLogout();
  }

  async function logoutAll(): Promise<void> {
    try {
      await authApi.logoutAll();
    } catch (e) {
      if (!(e instanceof ApiError && e.isUnauthorized)) throw e;
    }
    clearSession();
    broadcastLogout();
  }

  /** 成功后所有会话立即失效：清空并需重新登录。 */
  async function changePassword(currentPassword: string, newPassword: string): Promise<void> {
    await authApi.changePassword({ currentPassword, newPassword });
    clearSession();
    broadcastLogout();
  }

  /** 找回密码重置成功：服务端已使全部会话失效，本地同步清除。 */
  function onPasswordReset(): void {
    clearSession();
    broadcastLogout();
  }

  /** 需要时从服务端确认角色；401 视为会话过期，网络故障不清状态。 */
  async function fetchMe(): Promise<void> {
    try {
      const s = await pending.browserSession();
      if (s?.user) {
        user.value = s.user;
        expiresAt.value = s.expiresAt ?? null;
      }
    } catch (e) {
      if (e instanceof ApiError && e.isUnauthorized) clearSession();
      else throw e;
    }
  }

  // 让 client 能读令牌、判断会话与代次、在 401 时清会话（避免 client → store 循环依赖）
  bindSession(() => token.value, clearSession, () => !!user.value, () => sessionEpoch.value);

  return {
    token, user, expiresAt, restored, restoreError, sessionEpoch,
    isAuthenticated, isAdmin, isSuperAdmin,
    restore, retryRestore, login, emailCodeLogin, register, logout, logoutAll, changePassword, updateProfile, fetchMe,
    clearSession, onPasswordReset,
  };
});
