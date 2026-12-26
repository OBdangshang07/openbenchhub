<script setup lang="ts">
/**
 * 吸底操作条：长表单的主要操作始终可达。吸附时显示上边线与投影（哨兵检测）。
 * 手机端位于底部主导航之上。
 */
import { onBeforeUnmount, onMounted, ref } from 'vue';

defineProps<{ label?: string }>();

const sentinel = ref<HTMLElement | null>(null);
const stuck = ref(false);
let io: IntersectionObserver | null = null;

onMounted(() => {
  if (typeof IntersectionObserver === 'undefined' || !sentinel.value) return;
  io = new IntersectionObserver(([e]) => { stuck.value = !!e && !e.isIntersecting; });
  io.observe(sentinel.value);
});
onBeforeUnmount(() => io?.disconnect());
</script>

<template>
  <div class="b-action-bar" :class="{ stuck }" role="group" :aria-label="label ?? '操作'">
    <div class="ab-inner"><slot /></div>
  </div>
  <span ref="sentinel" class="b-action-sentinel" aria-hidden="true"></span>
</template>
