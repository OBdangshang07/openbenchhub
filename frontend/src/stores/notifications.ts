/**
 * 通知未读数：仅登录后请求；页面可见时 60 秒轮询一次，不可见即暂停。
 * 列表数据由 NotificationsView 自行分页加载，这里只维护角标计数。
 */
import { ref } from 'vue';
import { defineStore } from 'pinia';
import { ApiError } from '@/lib/client';
import { unreadCount } from '@/lib/api/pending';
import { useAuthStore } from './auth';

const POLL_MS = 60_000;

export const useNotificationStore = defineStore('notifications', () => {
  const unread = ref(0);
  /** 拉取失败时不显错误，仅静默保持当前计数。 */
  const available = ref(true);

  let timer: ReturnType<typeof setInterval> | undefined;
  let started = false;

  async function refresh(): Promise<void> {
    const auth = useAuthStore();
    if (!auth.isAuthenticated) {
      unread.value = 0;
      return;
    }
    try {
      const res = await unreadCount();
      unread.value = res?.count ?? 0;
      available.value = true;
    } catch (e) {
      // 401 由 client 清会话；其余失败静默保持，不打扰用户。
      if (e instanceof ApiError && (e.isNotFound || e.status === 405)) available.value = false;
    }
  }

  function onVisibility(): void {
    if (document.visibilityState === 'visible') void refresh();
  }

  function start(): void {
    if (started) return;
    started = true;
    void refresh();
    timer = setInterval(() => {
      if (document.visibilityState === 'visible') void refresh();
    }, POLL_MS);
    document.addEventListener('visibilitychange', onVisibility);
  }

  function stop(): void {
    if (!started) return;
    started = false;
    clearInterval(timer);
    timer = undefined;
    document.removeEventListener('visibilitychange', onVisibility);
    unread.value = 0;
  }

  return { unread, available, refresh, start, stop };
});
