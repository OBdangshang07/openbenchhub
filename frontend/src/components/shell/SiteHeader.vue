<script setup lang="ts">
/**
 * 刊头与索引条。
 * - 刊头（品牌 + 刊头注记）随页面滚走；索引条吸顶，吸附后左端出现小号品牌标记。
 * - 主导航当前项下方的朱砂墨线在导航项之间滑动。
 * - 工具区：全站搜索（Ctrl/⌘+K）、新建菜单、通知、账户菜单 / 登录注册。
 * - ≤900px：紧凑刊头（品牌 + 搜索 + 目录按钮），目录在侧边抽屉中打开。
 */
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { Bell, ChevronDown, Menu, Plus, Search } from 'lucide-vue-next';
import BrandMark from '@/components/BrandMark.vue';
import { BMenu, BMenuItem } from '@/components/bureau';
import { openPalette } from '@/lib/palette';
import { useInkIndicator } from '@/lib/ink-indicator';
import { useAuthStore } from '@/stores/auth';
import { useNotificationStore } from '@/stores/notifications';
import { useToastStore } from '@/stores/toast';
import { CREATE_NAV, PRIMARY_NAV, activePrimary } from './nav';

const emit = defineEmits<{ (e: 'open-drawer'): void }>();
defineProps<{ drawerOpen: boolean }>();

const route = useRoute();
const router = useRouter();
const auth = useAuthStore();
const notifications = useNotificationStore();
const toast = useToastStore();

const current = computed(() => activePrimary(route.path)?.to ?? '');
const shortcut = typeof navigator !== 'undefined' && /Mac|iPhone|iPad/.test(navigator.platform) ? '⌘K' : 'Ctrl K';

/* ---- 主导航墨线 ---- */
const navEl = ref<HTMLElement | null>(null);
const { style: inkStyle, visible: inkVisible } = useInkIndicator(navEl, 'a[aria-current="page"]', 'x', [current]);

/* ---- 吸顶检测 ---- */
const sentinel = ref<HTMLElement | null>(null);
const stuck = ref(false);
let io: IntersectionObserver | null = null;
onMounted(() => {
  if (typeof IntersectionObserver !== 'undefined' && sentinel.value) {
    io = new IntersectionObserver(([e]) => { stuck.value = !!e && !e.isIntersecting; });
    io.observe(sentinel.value);
  }
});
onBeforeUnmount(() => { io?.disconnect(); });

const initials = computed(() => {
  const name = auth.user?.displayName || auth.user?.login || '';
  return [...name][0]?.toUpperCase() ?? '我';
});
const roleLabel = computed(() => (auth.isSuperAdmin ? '超级管理员' : auth.isAdmin ? '管理员' : '用户'));
/** 登录后回到当前页（账户入口页本身除外）。 */
const loginTo = computed(() => {
  const name = String(route.name ?? '');
  if (['login', 'register', 'reset-password', 'email-confirm', 'not-found', 'forbidden'].includes(name)) return { name: 'login', query: name === 'login' ? route.query : {} };
  return { name: 'login', query: route.fullPath === '/' ? {} : { redirect: route.fullPath } };
});
const unread = computed(() => (notifications.unread > 99 ? '99+' : String(notifications.unread)));

/* 未读数增加时铃铛摆动一次（减弱动效时由全局规则取消） */
const bellRing = ref(false);
let bellTimer: ReturnType<typeof setTimeout> | undefined;
watch(() => notifications.unread, (n, o) => {
  if (n > (o ?? 0)) {
    bellRing.value = false;
    clearTimeout(bellTimer);
    requestAnimationFrame(() => { bellRing.value = true; bellTimer = setTimeout(() => { bellRing.value = false; }, 1000); });
  }
});

async function doLogout(): Promise<void> {
  try {
    await auth.logout();
    toast.ok('已退出，登录状态已清除。');
    void router.push({ name: 'explore' });
  } catch (e) {
    // 网络故障等：服务端未确认，本机仍保持登录，不伪称退出
    toast.error(e, '退出未确认：请检查网络后重试，本机仍保持登录');
  }
}
</script>

<template>
  <header class="site-head" :class="{ stuck }">
    <div class="masthead">
      <div class="masthead-inner">
        <RouterLink to="/" class="brand" aria-label="OpenBenchHub 首页">
          <BrandMark />
          <span class="brand-text">
            <span class="brand-name">OpenBenchHub</span>
            <span class="brand-sub">The Bureau of Measures · 度量衡档案局</span>
          </span>
        </RouterLink>
        <p class="masthead-meta">社区共建的 AI 评测平台<br>固定版本 · 公开规则 · 多维评价</p>
        <div class="masthead-actions">
          <button type="button" class="head-icon-btn" aria-label="搜索" @click="openPalette()"><Search :size="20" aria-hidden="true" /></button>
          <button
            type="button"
            class="head-icon-btn menu-btn"
            aria-controls="site-drawer"
            :aria-expanded="drawerOpen"
            aria-label="打开目录"
            @click="emit('open-drawer')"
          ><Menu :size="20" aria-hidden="true" /><span class="menu-btn-text">目录</span><span v-if="auth.isAuthenticated && notifications.unread > 0" class="dot-badge" aria-hidden="true"></span></button>
        </div>
      </div>
    </div>
    <span ref="sentinel" class="index-sentinel" aria-hidden="true"></span>
    <div class="index-bar">
      <div class="index-inner">
        <RouterLink to="/" class="mini-brand" :tabindex="stuck ? 0 : -1" :aria-hidden="!stuck" aria-label="OpenBenchHub 首页"><BrandMark /></RouterLink>
        <nav ref="navEl" class="primary-nav" aria-label="主导航">
          <RouterLink
            v-for="n in PRIMARY_NAV"
            :key="n.to"
            :to="n.to"
            class="nav-item"
            :class="{ active: current === n.to }"
            :aria-current="current === n.to ? 'page' : undefined"
          ><span class="no" aria-hidden="true">{{ n.no }}</span>{{ n.label }}</RouterLink>
          <span class="nav-ink brush-ink" :class="{ show: inkVisible }" :style="inkStyle" aria-hidden="true"></span>
        </nav>
        <div class="bar-tools">
          <button type="button" class="search-trigger" @click="openPalette()">
            <Search :size="18" aria-hidden="true" />
            <span class="st-text">搜索基准、模型或页面</span>
            <kbd class="st-kbd" aria-hidden="true">{{ shortcut }}</kbd>
          </button>
          <BMenu button-class="btn seal create-btn" align="end" width="300px">
            <template #button><Plus :size="16" aria-hidden="true" /><span>新建</span><ChevronDown class="chev" :size="14" aria-hidden="true" /></template>
            <BMenuItem v-for="c in CREATE_NAV" :key="c.to" :to="c.to" :hint="c.hint">{{ c.label }}</BMenuItem>
          </BMenu>
          <template v-if="auth.isAuthenticated">
            <RouterLink to="/me/notifications" class="bell" :class="{ ring: bellRing }" :aria-label="notifications.unread > 0 ? `通知，${unread} 条未读` : '通知'" title="通知">
              <Bell :size="19" aria-hidden="true" />
              <Transition name="badge-pop"><span v-if="notifications.unread > 0" :key="unread" class="bell-badge" aria-hidden="true">{{ unread }}</span></Transition>
            </RouterLink>
            <BMenu button-class="account-btn" align="end" width="260px" :label="`账户：${auth.user?.displayName || auth.user?.login}`">
              <template #button>
                <span class="avatar" aria-hidden="true">{{ initials }}</span>
                <span class="account-name">{{ auth.user?.displayName || auth.user?.login }}</span>
                <ChevronDown class="chev" :size="14" aria-hidden="true" />
              </template>
              <div class="menu-who" role="presentation">
                <b>{{ auth.user?.displayName || auth.user?.login }}</b>
                <span>@{{ auth.user?.login }} · {{ roleLabel }}</span>
              </div>
              <BMenuItem to="/me">个人中心</BMenuItem>
              <BMenuItem to="/me/versions">我的基准</BMenuItem>
              <BMenuItem to="/me/submissions">我的作品</BMenuItem>
              <BMenuItem to="/me/notifications" :hint="notifications.unread > 0 ? `${unread} 条未读` : ''">通知</BMenuItem>
              <BMenuItem to="/me/agents">Agent 授权</BMenuItem>
              <BMenuItem v-if="auth.isAdmin" to="/admin">管理后台</BMenuItem>
              <div class="menu-sep" role="separator"></div>
              <BMenuItem danger @select="doLogout">退出登录</BMenuItem>
            </BMenu>
          </template>
          <template v-else>
            <RouterLink :to="loginTo" class="btn">登录</RouterLink>
            <RouterLink to="/register" class="text-link">注册</RouterLink>
          </template>
        </div>
      </div>
    </div>
  </header>
</template>
