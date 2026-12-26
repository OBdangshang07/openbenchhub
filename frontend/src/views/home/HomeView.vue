<script setup lang="ts">
/**
 * 首页「开卷 · 度量」—— 滚动叙事五幕。
 * 静态完整版优先：任何降级（reduced-motion / 移动端 / 无 WebGL）下
 * 内容与功能保持完整，动画只是呈现层（scrollDirector 负责挂载）。
 */
import { onMounted, onUnmounted } from 'vue';
import { useRoute } from 'vue-router';
import ActSeal from './ActSeal.vue';
import ActMeasure from './ActMeasure.vue';
import ActArchive from './ActArchive.vue';
import ActScale from './ActScale.vue';
import ActFinale from './ActFinale.vue';
import { setupScrollNarrative } from './scrollDirector';
import './home.css';

const route = useRoute();
let teardown: (() => void) | null = null;

onMounted(() => {
  teardown = setupScrollNarrative();
  if (route.hash) {
    document.querySelector(route.hash)?.scrollIntoView();
  }
});
onUnmounted(() => { teardown?.(); teardown = null; });
</script>

<template>
  <main class="home">
    <ActSeal />
    <ActMeasure />
    <ActArchive />
    <ActScale />
    <ActFinale />
  </main>
</template>
