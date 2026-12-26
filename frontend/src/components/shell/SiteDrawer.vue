<script setup lang="ts">
/**
 * 窄屏目录抽屉：自右侧滑入的纸面，含搜索入口、主导航、新建入口与账户区。
 * 模态对话框语义：打开时锁定滚动、焦点进入首项并在抽屉内循环；Escape / 遮罩 / 选路后关闭并还原焦点。
 */
import { computed, nextTick, ref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { Search, X } from 'lucide-vue-next';
import BrandMark from '@/components/BrandMark.vue';
import { openPalette } from '@/lib/palette';
import { useAuthStore } from '@/stores/auth';
import { useNotificationStore } from '@/stores/notifications';
import { useToastStore } from '@/stores/toast';
import { CREATE_NAV, PRIMARY_NAV, activePrimary } from './nav';

const props = defineProps<{ open: boolean }>();
const emit = defineEmits<{ (e: 'close'): void }>();

const route = useRoute();
const router = useRouter();
const auth = useAuthStore();
const notifications = useNotificationStore();
const toast = useToastStore();

const panel = ref<HTMLElement | null>(null);
let returnFocus: HTMLElement | null = null;
let previousOverflow = '';

const current = computed(() => activePrimary(route.path)?.to ?? '');

function focusables(): HTMLElement[] {
  return [...(panel.value?.querySelectorAll<HTMLElement>('a[href], button:not(:disabled), input:not(:disabled)') ?? [])]
    .filter((el) => el.getClientRects().length > 0);
}

watch(() => props.open, async (open) => {
  if (open) {
    returnFocus = document.activeElement instanceof HTMLElement ? document.activeElement : null;
    previousOverflow = document.body.style.overflow;
    document.body.style.overflow = 'hidden';
    await nextTick();
    (panel.value?.querySelector<HTMLElement>('[aria-current="page"]') ?? focusables()[0])?.focus();
  } else {
    document.body.style.overflow = previousOverflow;
    if (returnFocus?.isConnected) returnFocus.focus();
    returnFocus = null;
  }
});

watch(() => route.fullPath, () => { if (props.open) emit('close'); });

function onKey(e: KeyboardEvent): void {
  if (e.key === 'Escape') { e.preventDefault(); emit('close'); return; }
  if (e.key !== 'Tab') return;
  const list = focusables();
  if (!list.length) return;
  if (e.shiftKey && document.activeElement === list[0]) { e.preventDefault(); list.at(-1)?.focus(); }
  else if (!e.shiftKey && document.activeElement === list.at(-1)) { e.preventDefault(); list[0]?.focus(); }
}

function search(): void {
  emit('close');
  void nextTick(() => openPalette());
}

async function doLogout(): Promise<void> {
  try {
    await auth.logout();
    emit('close');
    toast.ok('已退出，登录状态已清除。');
    void router.push({ name: 'explore' });
  } catch (e) {
    toast.error(e, '退出未确认：请检查网络后重试，本机仍保持登录');
  }
}
</script>

<template>
  <Teleport to="body">
    <Transition name="drawer">
      <div v-if="open" class="drawer-overlay" @mousedown.self="emit('close')">
        <div id="site-drawer" ref="panel" class="site-drawer" role="dialog" aria-modal="true" aria-label="目录" @keydown="onKey">
          <div class="sd-head">
            <BrandMark />
            <span class="sd-title">目录</span>
            <button type="button" class="head-icon-btn" aria-label="关闭目录" @click="emit('close')"><X :size="20" aria-hidden="true" /></button>
          </div>
          <button type="button" class="sd-search" @click="search"><Search :size="18" aria-hidden="true" />搜索基准、模型或页面</button>
          <nav class="sd-nav" aria-label="主导航">
            <RouterLink
              v-for="(n, i) in PRIMARY_NAV"
              :key="n.to"
              :to="n.to"
              class="sd-link"
              :class="{ active: current === n.to }"
              :aria-current="current === n.to ? 'page' : undefined"
              :style="{ '--i': i }"
            ><span class="no" aria-hidden="true">{{ n.no }}</span>{{ n.label }}</RouterLink>
          </nav>
          <section class="sd-section" aria-label="新建">
            <h2 class="sd-label">新建</h2>
            <RouterLink v-for="c in CREATE_NAV" :key="c.to" :to="c.to" class="sd-create"><b>{{ c.label }}</b><span>{{ c.hint }}</span></RouterLink>
          </section>
          <section class="sd-section" aria-label="账户">
            <h2 class="sd-label">账户</h2>
            <template v-if="auth.isAuthenticated">
              <p class="sd-who"><b>{{ auth.user?.displayName || auth.user?.login }}</b><span>@{{ auth.user?.login }}</span></p>
              <div class="sd-account">
                <RouterLink to="/me" class="btn">个人中心</RouterLink>
                <RouterLink to="/me/notifications" class="btn">通知<span v-if="notifications.unread > 0" class="count-badge">{{ notifications.unread > 99 ? '99+' : notifications.unread }}</span></RouterLink>
                <RouterLink v-if="auth.isAdmin" to="/admin" class="btn">管理后台</RouterLink>
                <button type="button" class="btn" @click="doLogout">退出登录</button>
              </div>
            </template>
            <div v-else class="sd-account">
              <RouterLink :to="{ name: 'login', query: { redirect: route.fullPath } }" class="btn seal">登录</RouterLink>
              <RouterLink to="/register" class="btn">注册</RouterLink>
            </div>
          </section>
        </div>
      </div>
    </Transition>
  </Teleport>
</template>
