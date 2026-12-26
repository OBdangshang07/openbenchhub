<script setup lang="ts">
/**
 * 手机底部主导航：首页 / 基准库 / 排行榜 / 我的。当前项上方墨线滑动；
 * 输入法弹出（表单控件聚焦）时收起，失焦 200ms 后恢复，避免拦截提交按钮的点击。
 */
import { computed, onBeforeUnmount, ref } from 'vue';
import { useRoute } from 'vue-router';
import { useEventListener } from '@vueuse/core';
import { Archive, BarChart3, Home, User } from 'lucide-vue-next';
import { useAuthStore } from '@/stores/auth';
import { useNotificationStore } from '@/stores/notifications';
import { activePrimary } from './nav';

const route = useRoute();
const auth = useAuthStore();
const notifications = useNotificationStore();

const keyboardOpen = ref(false);
let keyboardRestore: ReturnType<typeof setTimeout> | undefined;
function updateKeyboardFocus(target: HTMLElement | null): void {
  clearTimeout(keyboardRestore);
  if (target?.closest('textarea, input:not([type]), input[type="text"], input[type="search"], input[type="email"], input[type="password"], input[type="url"], input[type="tel"], input[type="number"], [contenteditable="true"]')) {
    keyboardOpen.value = true;
  } else {
    keyboardRestore = setTimeout(() => { keyboardOpen.value = false; }, 200);
  }
}
useEventListener(window, 'focusin', (e: FocusEvent) => updateKeyboardFocus(e.target as HTMLElement | null));
useEventListener(window, 'focusout', (e: FocusEvent) => updateKeyboardFocus(e.relatedTarget as HTMLElement | null));
onBeforeUnmount(() => clearTimeout(keyboardRestore));

const primary = computed(() => activePrimary(route.path)?.to ?? '');
const meActive = computed(() => /^\/(me|admin|login|register)(\/|$)/.test(route.path));
const items = computed(() => [
  { key: 'home', label: '首页', to: '/' as string | object, icon: Home, active: primary.value === '/' },
  { key: 'explore', label: '基准库', to: '/explore', icon: Archive, active: primary.value === '/explore' },
  { key: 'rankings', label: '排行榜', to: '/rankings', icon: BarChart3, active: primary.value === '/rankings' },
  { key: 'me', label: '我的', to: auth.isAuthenticated ? '/me' : { name: 'login', query: { redirect: '/me' } }, icon: User, active: meActive.value, badge: notifications.unread },
]);
const activeIndex = computed(() => items.value.findIndex((i) => i.active));
</script>

<template>
  <nav class="bottom-bar" :class="{ 'kb-hidden': keyboardOpen }" aria-label="手机主导航" :style="{ '--active': activeIndex }">
    <span v-if="activeIndex >= 0" class="bb-ink" aria-hidden="true"></span>
    <RouterLink
      v-for="b in items"
      :key="b.key"
      :to="b.to"
      class="bottom-item"
      :class="{ active: b.active }"
      :aria-current="b.active ? 'page' : undefined"
    >
      <component :is="b.icon" :size="20" aria-hidden="true" />
      <span class="bi-label">{{ b.label }}</span>
      <span v-if="b.badge" class="b-badge" :aria-label="`${b.badge} 条未读通知`">{{ b.badge > 99 ? '99+' : b.badge }}</span>
    </RouterLink>
  </nav>
</template>
