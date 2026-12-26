<script setup lang="ts">
import { computed } from 'vue';

// 95% 区间刻度尺：band = [low, high]，needle = mean。mean 为 null 时无刻针（未评分时显示“—”）。
const props = withDefaults(defineProps<{
  mean?: number | null;
  low: number;
  high: number;
  min?: number;
  max?: number;
}>(), { mean: null, min: 0, max: 100 });

const span = computed(() => Math.max(props.max - props.min, 1e-9));
const pct = (v: number) => Math.min(100, Math.max(0, ((v - props.min) / span.value) * 100));

const bandStyle = computed(() => ({ left: pct(props.low) + '%', width: Math.max(0, pct(props.high) - pct(props.low)) + '%' }));
const needleStyle = computed(() => ({ left: pct(props.mean ?? 0) + '%' }));
const label = computed(() => `[${props.low.toFixed(1)}, ${props.high.toFixed(1)}]`);
</script>

<template>
  <div class="scale-cell">
    <div class="scale">
      <div class="band" :style="bandStyle"></div>
      <div v-if="mean !== null" class="needle" :style="needleStyle"></div>
    </div>
    <span class="mono" style="font-size:var(--text-meta);color:var(--ink-2)">{{ label }}</span>
  </div>
</template>
