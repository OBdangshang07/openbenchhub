<script setup lang="ts">
/**
 * 数字滚动：挂载时若在视口内，从 0 滚动到真实终值；终值变化且可见时再滚动一次。
 * 不在视口内时直接显示终值——绝不长时间停留在占位的 0 上。
 * null 显示「—」。读屏始终读到终值（视觉数字 aria-hidden）。
 */
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import { countUp } from '@/lib/motion';

const props = withDefaults(defineProps<{
  value: number | null | undefined;
  decimals?: number;
  duration?: number;
}>(), { decimals: 0, duration: 700 });

const el = ref<HTMLElement | null>(null);
const shown = ref<number | null>(null);
let cancel: (() => void) | null = null;

const finalText = computed(() => (props.value == null || !Number.isFinite(props.value) ? '—' : props.value.toFixed(props.decimals)));
const text = computed(() => (shown.value == null ? finalText.value : shown.value.toFixed(props.decimals)));

function visible(): boolean {
  const r = el.value?.getBoundingClientRect?.();
  if (!r || (r.width === 0 && r.height === 0)) return false;
  return r.top < window.innerHeight && r.bottom > 0;
}

function run(): void {
  cancel?.();
  cancel = null;
  if (props.value == null || !Number.isFinite(props.value) || !visible()) { shown.value = null; return; }
  const to = props.value;
  cancel = countUp(to, (v) => { shown.value = v >= to ? null : v; }, props.duration);
}

onMounted(run);
watch(() => props.value, run);
onBeforeUnmount(() => cancel?.());
</script>

<template>
  <span ref="el" class="b-count"><span aria-hidden="true">{{ text }}</span><span class="sr-only">{{ finalText }}</span></span>
</template>
