<script setup lang="ts">
/**
 * 路由切换进度：页面块按需加载或守卫等待超过 150ms 时，顶部出现朱砂细线，
 * 逐渐推进到 80%，导航完成后走满并淡出。快速导航不闪现。
 */
import { onBeforeUnmount, ref } from 'vue';
import { useRouter } from 'vue-router';

const router = useRouter();
const state = ref<'idle' | 'running' | 'done'>('idle');
let delay: ReturnType<typeof setTimeout> | undefined;
let hide: ReturnType<typeof setTimeout> | undefined;
let pending = false;

function start(): void {
  pending = true;
  clearTimeout(delay);
  clearTimeout(hide);
  delay = setTimeout(() => { if (pending) state.value = 'running'; }, 150);
}
function finish(): void {
  pending = false;
  clearTimeout(delay);
  if (state.value !== 'running') { state.value = 'idle'; return; }
  state.value = 'done';
  hide = setTimeout(() => { state.value = 'idle'; }, 360);
}

const offBefore = router.beforeEach((to, from) => { if (to.fullPath !== from.fullPath && to.path !== from.path) start(); });
const offAfter = router.afterEach(() => finish());
const offError = router.onError(() => finish());
onBeforeUnmount(() => { offBefore(); offAfter(); offError(); clearTimeout(delay); clearTimeout(hide); });
</script>

<template>
  <div class="route-progress" :class="`rp-${state}`" aria-hidden="true"><span class="rp-bar"></span></div>
</template>
