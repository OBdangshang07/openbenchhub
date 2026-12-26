<script setup lang="ts">
/**
 * 计量条：value 在 [min, max] 内按比例填充，进入时从零生长。
 * value 为 null 时只画空刻度并显示「—」，绝不以零充数。
 */
import { computed, onMounted, ref } from 'vue';
import { nextFrame } from '@/lib/motion';

const props = withDefaults(defineProps<{
  value: number | null | undefined;
  min?: number;
  max?: number;
  label?: string;
  /** 数字显示格式：小数位；percent 时显示为百分比 */
  decimals?: number;
  percent?: boolean;
  showValue?: boolean;
  tone?: 'seal' | 'ink' | 'olive' | 'amber';
  size?: 'sm' | 'md';
}>(), { min: 0, max: 100, label: '', decimals: 2, percent: false, showValue: true, tone: 'seal', size: 'md' });

const grown = ref(false);
onMounted(() => nextFrame(() => { grown.value = true; }));

const ratio = computed(() => {
  if (props.value == null || !Number.isFinite(props.value)) return null;
  const span = Math.max(props.max - props.min, 1e-9);
  return Math.min(1, Math.max(0, (props.value - props.min) / span));
});
const text = computed(() => {
  if (props.value == null || !Number.isFinite(props.value)) return '—';
  return props.percent ? `${Math.round(props.value * 100)}%` : props.value.toFixed(props.decimals);
});
</script>

<template>
  <div
    class="b-meter"
    :class="[`t-${tone}`, `m-${size}`, { empty: ratio === null }]"
    role="meter"
    :aria-label="label || undefined"
    :aria-valuemin="min"
    :aria-valuemax="max"
    :aria-valuenow="ratio === null ? undefined : value ?? undefined"
    :aria-valuetext="text"
  >
    <span class="bm-track">
      <span class="bm-fill" :style="{ transform: `scaleX(${grown && ratio !== null ? ratio : 0})` }"></span>
      <span v-if="ratio !== null" class="bm-needle" :style="{ left: `${(grown ? ratio : 0) * 100}%` }"></span>
    </span>
    <span v-if="showValue" class="bm-value">{{ text }}</span>
  </div>
</template>
