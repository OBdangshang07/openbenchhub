<script setup lang="ts">
/**
 * 样本记格：门槛有几格就画几格，已有独立样本填墨；超过门槛以 +N 记。
 * 单位明确（投票者 / 贡献者 / 已开始的尝试），受控尝试不称为「人」。
 */
import { computed } from 'vue';
import { sampleUnitLabel } from '@/lib/live-ranking';

const props = defineProps<{ samples: number | undefined; minimum: number | undefined; unit: string | undefined }>();
const min = computed(() => Math.max(1, Math.min(props.minimum ?? 3, 12)));
const n = computed(() => Math.max(0, props.samples ?? 0));
const extra = computed(() => Math.max(0, n.value - min.value));
const met = computed(() => n.value >= min.value);
</script>

<template>
  <span class="tally" :class="{ met }">
    <span class="tl-boxes" aria-hidden="true"><i v-for="i in min" :key="i" :class="{ on: i <= n }"></i><small v-if="extra">+{{ extra }}</small></span>
    <span class="tl-text">{{ n }} / {{ minimum ?? 3 }} {{ sampleUnitLabel(unit) }}</span>
  </span>
</template>

<style scoped>
.tally { display: inline-flex; align-items: center; gap: 8px; font-family: var(--mono); font-size: var(--text-meta); color: var(--ink-2); flex-wrap: wrap; }
.tl-boxes { display: inline-flex; align-items: center; gap: 2px; }
.tl-boxes i { width: 9px; height: 9px; border: 1px solid var(--amber); background: transparent; }
.tl-boxes i.on { background: var(--amber); }
.met .tl-boxes i { border-color: var(--ink); }
.met .tl-boxes i.on { background: var(--ink); }
.tl-boxes small { margin-left: 3px; color: var(--ink-3); font-size: 12px; }
</style>
