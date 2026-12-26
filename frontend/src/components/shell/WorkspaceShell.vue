<script setup lang="ts">
/**
 * 个人中心工作台外框：左侧分组导航 + 右侧页面。所有 /me 路由共用，
 * 在「我的作品」「通知」「Agent 授权」等之间切换不必先回到个人中心。
 */
import { computed } from 'vue';
import { useRoute } from 'vue-router';
import { useAuthStore } from '@/stores/auth';
import { useNotificationStore } from '@/stores/notifications';
import SideNav, { type SideGroup } from './SideNav.vue';
import { WORKSPACE_NAV, activeWorkspace } from './nav';

const route = useRoute();
const auth = useAuthStore();
const notifications = useNotificationStore();

const groups = computed<SideGroup[]>(() => WORKSPACE_NAV.map((g) => ({
  label: g.label,
  links: g.links.map((l) => ({
    label: l.label,
    to: l.to,
    badge: l.badge === 'unread' && notifications.unread > 0 ? (notifications.unread > 99 ? '99+' : notifications.unread) : null,
  })),
})));
const active = computed(() => activeWorkspace(route.path));
const initials = computed(() => [...(auth.user?.displayName || auth.user?.login || '我')][0]?.toUpperCase());
</script>

<template>
  <div class="workspace-shell">
    <SideNav :groups="groups" :active="active" label="个人中心导航">
      <template #head>
        <RouterLink to="/me" class="ws-who">
          <span class="avatar lg" aria-hidden="true">{{ initials }}</span>
          <span class="ws-who-text"><b>{{ auth.user?.displayName || auth.user?.login }}</b><small>@{{ auth.user?.login }}</small></span>
        </RouterLink>
      </template>
    </SideNav>
    <div class="workspace-body"><slot /></div>
  </div>
</template>
