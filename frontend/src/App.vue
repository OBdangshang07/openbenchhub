<script setup lang="ts">
/**
 * 应用外框：刊头/索引条、路由进度、全站搜索、窄屏目录抽屉、手机底栏、提示栈。
 * /me 路由包在个人中心工作台内（分组侧栏导航）。
 */
import { computed, ref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { useAuthStore } from '@/stores/auth';
import { useCatalogStore } from '@/stores/catalog';
import { useNotificationStore } from '@/stores/notifications';
import AdminConfirmation from '@/components/AdminConfirmation.vue';
import AppToasts from '@/components/AppToasts.vue';
import SiteHeader from '@/components/shell/SiteHeader.vue';
import SiteDrawer from '@/components/shell/SiteDrawer.vue';
import BottomBar from '@/components/shell/BottomBar.vue';
import CommandPalette from '@/components/shell/CommandPalette.vue';
import RouteProgress from '@/components/shell/RouteProgress.vue';
import SealStamp from '@/components/motion/SealStamp.vue';
import WorkspaceShell from '@/components/shell/WorkspaceShell.vue';
import { isWorkspacePath } from '@/components/shell/nav';

const route = useRoute();
const router = useRouter();
const auth = useAuthStore();
const catalog = useCatalogStore();
const notifications = useNotificationStore();

watch(() => auth.isAuthenticated, (authenticated) => {
  if (authenticated) notifications.start();
  else notifications.stop();
}, { immediate: true });

watch(() => auth.isAuthenticated, (authenticated) => {
  if (!authenticated && (route.meta.requiresAuth || route.meta.requiresAdmin)) {
    void router.replace({ name: 'login', query: { redirect: route.fullPath } });
  }
});

const drawerOpen = ref(false);
const workspace = computed(() => auth.isAuthenticated && isWorkspacePath(route.path));
</script>

<template>
  <a class="skip-link" href="#main-content">跳到正文</a>
  <div class="crop tl"></div><div class="crop tr"></div><div class="crop bl"></div><div class="crop br"></div>
  <RouteProgress />

  <SiteHeader :drawer-open="drawerOpen" @open-drawer="drawerOpen = true" />
  <SiteDrawer :open="drawerOpen" @close="drawerOpen = false" />

  <div v-if="auth.restoreError" class="notice app-notice" role="status">
    <span>{{ auth.restoreError }}</span>
    <button class="btn sm" @click="auth.retryRestore()">重试</button>
    <button class="btn sm" @click="auth.restoreError = null">知道了</button>
  </div>
  <div v-if="catalog.error" class="notice app-notice" role="status">
    <span>能力信息暂未取得：{{ catalog.error }}</span>
    <button class="btn sm" @click="catalog.load()">重新读取</button>
  </div>

  <div id="main-content" class="app-main" tabindex="-1">
    <RouterView v-slot="{ Component }">
      <WorkspaceShell v-if="workspace">
        <component :is="Component" :key="route.name === 'new-benchmark' ? route.fullPath : undefined" />
      </WorkspaceShell>
      <component :is="Component" v-else :key="route.name === 'new-benchmark' ? route.fullPath : undefined" />
    </RouterView>
  </div>

  <footer class="colophon">
    <div class="colophon-inner">
      <span class="col-brand">OpenBenchHub · 衡 — 度量衡档案局</span>
      <b>分享基准，记录 AI 表现</b>
      <nav class="col-links" aria-label="页脚链接">
        <RouterLink to="/explore">基准库</RouterLink>
        <RouterLink to="/rankings">排行榜</RouterLink>
        <RouterLink to="/agent">Agent 接入</RouterLink>
        <RouterLink to="/models">模型目录</RouterLink>
        <RouterLink to="/updates">v1.3.2 · 更新公告</RouterLink>
      </nav>
    </div>
  </footer>

  <AdminConfirmation />
  <BottomBar />
  <CommandPalette />
  <SealStamp />
  <AppToasts />
</template>
