<script setup lang="ts">
/**
 * 计数轮读数：每一位数字是一条 0–9 的竖向字轮，数值变化时各位滚动到位（低位转得更久，像机械计数器）。
 * 挂载时若在视口内，从 0 滚到真实值；不在视口内直接显示真实值——绝不停在占位的 0 上。
 * null 显示「—」。读屏读到终值（字轮 aria-hidden）。
 */
import { computed, nextTick, onMounted, ref, watch } from 'vue';
import { reducedMotion } from '@/lib/motion';
import { odometerCells } from '@/lib/odometer';

const props = withDefaults(defineProps<{
  value: number | null | undefined;
  decimals?: number;
}>(), { decimals: 0 });

const root = ref<HTMLElement | null>(null);
const text = computed(() => (props.value == null || !Number.isFinite(props.value) ? '—' : props.value.toFixed(props.decimals)));
/** 正在显示的字符串（初次可能是全 0 版本，下一帧换成真实值以触发滚动）。 */
const shown = ref(text.value);
const cells = computed(() => odometerCells(shown.value));

function visible(): boolean {
  const r = root.value?.getBoundingClientRect?.();
  if (!r || (r.width === 0 && r.height === 0)) return false;
  return r.top < window.innerHeight && r.bottom > 0;
}

onMounted(async () => {
  if (reducedMotion.value || text.value === '—' || !visible()) return;
  shown.value = text.value.replace(/\d/g, '0');
  await nextTick();
  requestAnimationFrame(() => requestAnimationFrame(() => { shown.value = text.value; }));
});
watch(text, (t) => { shown.value = t; });
</script>

<template>
  <span ref="root" class="b-odometer" :class="{ still: reducedMotion }">
    <span class="odo-cells" aria-hidden="true">
      <span v-for="c in cells" :key="c.key" class="odo-cell" :class="{ digit: c.digit !== null }">
        <span v-if="c.digit !== null" class="odo-strip" :style="{ transform: `translateY(${-c.digit * 10}%)`, transitionDelay: `${c.delay}ms`, transitionDuration: `${c.duration}ms` }">
          <span v-for="n in 10" :key="n">{{ n - 1 }}</span>
        </span>
        <template v-else>{{ c.char }}</template>
      </span>
    </span>
    <span class="sr-only">{{ text }}</span>
  </span>
</template>
