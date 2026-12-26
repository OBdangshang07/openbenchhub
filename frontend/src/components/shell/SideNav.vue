<script setup lang="ts">
/**
 * 分组侧栏导航（个人中心与管理后台共用）。
 * 宽屏：吸附竖栏，朱砂竖线在当前项之间滑动；窄屏（≤900px）：横向滚动的导航条，当前项自动滚入视野。
 */
import { computed, nextTick, onMounted, ref, watch } from 'vue';
import { useInkIndicator } from '@/lib/ink-indicator';

export interface SideLink { label: string; to: string; sub?: string; no?: string; badge?: number | string | null }
export interface SideGroup { label: string; links: SideLink[] }

const props = defineProps<{
  groups: SideGroup[];
  active?: string;
  label: string;
}>();

const root = ref<HTMLElement | null>(null);
const flat = computed(() => props.groups.flatMap((g) => g.links));

function revealRail(): void {
  const rail = root.value?.querySelector<HTMLElement>('.sn-rail');
  const el = rail?.querySelector<HTMLElement>('a[aria-current="page"]');
  if (!rail || !el || rail.scrollWidth <= rail.clientWidth) return;
  rail.scrollLeft = Math.max(0, el.offsetLeft - rail.clientWidth / 2 + el.offsetWidth / 2);
}

const listEl = ref<HTMLElement | null>(null);
const { style: inkStyle, visible: inkVisible } = useInkIndicator(listEl, 'a[aria-current="page"]', 'y', [() => props.active]);
onMounted(() => { void nextTick(revealRail); });
watch(() => props.active, async () => { await nextTick(); revealRail(); });
</script>

<template>
  <nav ref="root" class="side-nav" :aria-label="label">
    <div class="sn-head"><slot name="head" /></div>
    <div ref="listEl" class="sn-list">
      <span class="sn-ink brush-ink-v" :class="{ show: inkVisible }" :style="inkStyle" aria-hidden="true"></span>
      <div v-for="g in groups" :key="g.label" class="sn-group">
        <h2 class="sn-label">{{ g.label }}</h2>
        <RouterLink
          v-for="l in g.links"
          :key="l.to"
          :to="l.to"
          class="sn-link"
          :class="{ active: active === l.to }"
          :aria-current="active === l.to ? 'page' : undefined"
        >
          <span v-if="l.no" class="sn-no" aria-hidden="true">{{ l.no }}</span>
          <span class="sn-text"><span class="sn-name">{{ l.label }}</span><span v-if="l.sub" class="sn-sub">{{ l.sub }}</span></span>
          <span v-if="l.badge" class="count-badge" :aria-label="`${l.badge} 条未读`">{{ l.badge }}</span>
        </RouterLink>
      </div>
    </div>
    <!-- 窄屏横向导航条：同一组链接，单行滚动 -->
    <div class="sn-rail">
      <RouterLink
        v-for="l in flat"
        :key="l.to"
        :to="l.to"
        class="sn-chip"
        :class="{ active: active === l.to }"
        :aria-current="active === l.to ? 'page' : undefined"
      >{{ l.label }}<span v-if="l.badge" class="count-badge">{{ l.badge }}</span></RouterLink>
    </div>
  </nav>
</template>
