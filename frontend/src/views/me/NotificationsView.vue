<script setup lang="ts">
/**
 * 通知（/me/notifications）：分页列表 + 未读高亮 + 单条/全部已读 + 跳转。
 * 仅登录后请求（路由 requiresAuth）；点击通知先标记已读再按 href 站内跳转。
 */
import { computed, onUnmounted, ref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { ApiError, type Page } from '@/lib/client';
import { createRequestGate } from '@/lib/reqseq';
import {
  listNotifications,
  markAllNotificationsRead,
  markNotificationRead,
  type NotificationItem,
} from '@/lib/api/pending';
import { formatDateTime } from '@/lib/format';
import { useToastStore } from '@/stores/toast';
import { useNotificationStore } from '@/stores/notifications';
import { BEmptyPlate, BErrorPlate, BLoadingPlate, BPage, BPageHeader, BPager } from '@/components/bureau';

const route = useRoute();
const router = useRouter();
const toast = useToastStore();
const notifications = useNotificationStore();

const PAGE_SIZE = 20;
const page = computed(() => Number(route.query.page ?? 0) || 0);
function setPage(p: number): void {
  void router.push({ name: 'me-notifications', query: p > 0 ? { page: p } : {} });
}

const data = ref<Page<NotificationItem> | null>(null);
const loading = ref(true);
const error = ref<ApiError | null>(null);
const busy = ref(false);
const gate = createRequestGate();
onUnmounted(() => gate.invalidate());

async function load(): Promise<void> {
  const seq = gate.next();
  loading.value = true;
  error.value = null;
  try {
    const res = await listNotifications({ page: page.value, size: PAGE_SIZE });
    if (!gate.isCurrent(seq)) return;
    data.value = {
      items: res?.items ?? [],
      page: res?.page ?? 0,
      size: res?.size ?? PAGE_SIZE,
      totalElements: res?.totalElements ?? 0,
      totalPages: res?.totalPages ?? 0,
    };
  } catch (e) {
    if (!gate.isCurrent(seq)) return;
    error.value = e instanceof ApiError ? e : new ApiError(0, 'NETWORK', '暂时无法连接服务，请稍后重试。');
    data.value = null;
  } finally {
    if (gate.isCurrent(seq)) loading.value = false;
  }
}

watch(() => route.query.page, () => void load(), { immediate: true });

/** 点击通知：先标记已读（静默失败不阻塞跳转），再按站内 href 跳转。 */
async function open(n: NotificationItem): Promise<void> {
  if (!n.readAt && n.id) {
    try {
      await markNotificationRead(n.id);
      n.readAt = new Date().toISOString();
      void notifications.refresh();
    } catch {
      /* 已读标记失败不阻塞阅读 */
    }
  }
  if (n.href && n.href.startsWith('/') && !n.href.startsWith('//')) {
    void router.push(n.href);
  }
}

async function readAll(): Promise<void> {
  if (busy.value) return;
  busy.value = true;
  try {
    await markAllNotificationsRead();
    const now = new Date().toISOString();
    for (const n of data.value?.items ?? []) n.readAt = n.readAt ?? now;
    void notifications.refresh();
    toast.ok('全部通知已标记为已读。');
  } catch (e) {
    toast.error(e, '操作失败');
  } finally {
    busy.value = false;
  }
}

const hasUnread = computed(() => (data.value?.items ?? []).some((n) => !n.readAt));
</script>

<template>
  <BPage>
    <BPageHeader compact eyebrow="个人中心 · 概览" title="通知" lede="版本更新公告、审核结果、作品处理与账户变化提醒。点击条目查看详情。">
      <template #actions>
        <button v-if="hasUnread" type="button" class="btn" :class="{ busy }" :disabled="busy" @click="readAll">全部已读</button>
      </template>
    </BPageHeader>

    <BLoadingPlate v-if="loading" shape="rows" :count="4" label="正在读取通知" />

    <BErrorPlate v-else-if="error" :error="error" @retry="load" />

    <BEmptyPlate v-else-if="!data || data.items.length === 0" title="暂无通知">
      暂时没有新通知。
    </BEmptyPlate>

    <template v-else>
      <div class="notice-list">
        <button
          v-for="(n, i) in data.items"
          :key="n.id"
          type="button"
          class="notice-item enter-item"
          :class="{ unread: !n.readAt }"
          :style="{ '--i': i }"
          @click="open(n)"
        >
          <div class="notice-item-head">
            <span class="notice-item-title">{{ n.title }}</span>
            <span class="prov">{{ formatDateTime(n.createdAt) }}</span>
          </div>
          <div class="notice-item-body">{{ n.message }}</div>
        </button>
      </div>

      <template v-if="data.totalPages > 1">
        <BPager :page="page" :has-more="page + 1 < data.totalPages" :loading="loading" @update:page="setPage" />
        <p class="prov" style="text-align:center;margin-top:6px">共 {{ data.totalElements }} 条</p>
      </template>
    </template>
  </BPage>
</template>

<style scoped>
.notice-list { display: flex; flex-direction: column; gap: 0; border-top: 1px solid var(--hairline-dark); }
.notice-item {
  text-align: left; background: none; border: 0; cursor: pointer;
  padding: 14px 8px; border-bottom: 1px solid var(--hairline-dark);
  font: inherit; color: inherit; width: 100%;
}
.notice-item:hover { background: var(--seal-soft); }
.notice-item.unread .notice-item-title { font-weight: 700; }
.notice-item.unread .notice-item-title::before {
  content: ''; display: inline-block; width: 8px; height: 8px; border-radius: 50%;
  background: var(--seal); margin-right: 8px; vertical-align: 1px; animation: unread-pulse 2.4s ease-in-out 3;
}
.notice-item { transition: background var(--dur-fast), padding var(--dur-base) var(--ease-out-emphasis); border-left: 3px solid transparent; }
.notice-item.unread { border-left-color: var(--seal); background: linear-gradient(90deg, var(--seal-soft), transparent 40%); }
.notice-item:hover { padding-left: 14px; }
@keyframes unread-pulse { 0%, 100% { box-shadow: 0 0 0 0 rgba(174,58,32,.4); } 50% { box-shadow: 0 0 0 5px rgba(174,58,32,0); } }
.notice-item-head { display: flex; justify-content: space-between; gap: 12px; align-items: baseline; }
.notice-item-body { margin-top: 4px; color: var(--ink-2); font-size: var(--text-small); }
</style>
