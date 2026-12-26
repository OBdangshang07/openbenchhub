<script setup lang="ts">
/**
 * 签页：WAI-ARIA tablist，方向键 / Home / End 移动并激活（自动激活），
 * 当前项下方是一笔朱砂笔触：切换时前缘先到、后缘追上（useInkIndicator）。
 * 窄屏可横向滚动，两端渐隐提示可滚动，激活项自动滚入视野。
 * idBase：传入后签页带 aria-controls，面板用 `${idBase}-panel-${key}` 与之对应。
 */
import { computed, nextTick, onMounted, ref, watch } from 'vue';
import { useInkIndicator } from '@/lib/ink-indicator';

export interface TabItem {
  key: string;
  label: string;
  count?: number | string | null;
  disabled?: boolean;
}

const props = withDefaults(defineProps<{
  tabs: TabItem[];
  modelValue: string;
  label?: string;
  idBase?: string;
  /** 'line'：下划线签页；'folder'：档案夹签页（沿用原纸签外观） */
  variant?: 'line' | 'folder';
}>(), { label: '签页', idBase: '', variant: 'line' });

const emit = defineEmits<{ (e: 'update:modelValue', key: string): void }>();

const list = ref<HTMLElement | null>(null);
const edges = ref({ start: false, end: false });
const enabled = computed(() => props.tabs.filter((t) => !t.disabled));
const signature = computed(() => props.tabs.map((t) => `${t.key}:${t.label}:${t.count ?? ''}`).join('|'));

const { style: inkStyle, visible: inkVisible } = useInkIndicator(list, '[role="tab"][aria-selected="true"]', 'x', [() => props.modelValue, signature]);

function buttons(): HTMLButtonElement[] {
  return [...(list.value?.querySelectorAll<HTMLButtonElement>('[role="tab"]') ?? [])];
}

function updateEdges(): void {
  const el = list.value;
  if (!el) return;
  edges.value = { start: el.scrollLeft > 2, end: el.scrollLeft + el.clientWidth < el.scrollWidth - 2 };
}

function reveal(): void {
  const el = list.value;
  const active = el?.querySelector<HTMLElement>('[role="tab"][aria-selected="true"]');
  if (!el || !active) return;
  const left = active.offsetLeft - 24;
  const right = active.offsetLeft + active.offsetWidth + 24;
  // 只滚动签页条本身，不改变文档纵向位置
  if (left < el.scrollLeft) el.scrollLeft = left;
  else if (right > el.scrollLeft + el.clientWidth) el.scrollLeft = right - el.clientWidth;
  updateEdges();
}

function select(key: string): void {
  if (key !== props.modelValue) emit('update:modelValue', key);
}

function onKey(e: KeyboardEvent): void {
  const keys = enabled.value.map((t) => t.key);
  if (!keys.length) return;
  const i = Math.max(0, keys.indexOf(props.modelValue));
  let next: string | undefined;
  if (e.key === 'ArrowRight') next = keys[(i + 1) % keys.length];
  else if (e.key === 'ArrowLeft') next = keys[(i - 1 + keys.length) % keys.length];
  else if (e.key === 'Home') next = keys[0];
  else if (e.key === 'End') next = keys[keys.length - 1];
  if (next === undefined) return;
  e.preventDefault();
  select(next);
  void nextTick(() => buttons().find((b) => b.dataset.key === next)?.focus());
}

onMounted(() => { void nextTick(reveal); });
watch([() => props.modelValue, signature], async () => { await nextTick(); reveal(); });
</script>

<template>
  <div class="b-tabs" :class="[`v-${variant}`, { 'fade-start': edges.start, 'fade-end': edges.end }]">
    <div ref="list" class="b-tabs-list" role="tablist" :aria-label="label" @keydown="onKey" @scroll.passive="updateEdges">
      <button
        v-for="t in tabs"
        :id="idBase ? `${idBase}-tab-${t.key}` : undefined"
        :key="t.key"
        type="button"
        role="tab"
        class="b-tab"
        :class="{ active: t.key === modelValue }"
        :data-key="t.key"
        :aria-selected="t.key === modelValue"
        :aria-controls="idBase ? `${idBase}-panel-${t.key}` : undefined"
        :tabindex="t.key === modelValue ? 0 : -1"
        :disabled="t.disabled"
        @click="select(t.key)"
      ><span class="b-tab-label">{{ t.label }}</span><span v-if="t.count !== undefined && t.count !== null" class="b-tab-count">{{ t.count }}</span></button>
      <span class="b-tabs-ink brush-ink" :class="{ ready: inkVisible }" :style="inkStyle" aria-hidden="true"></span>
    </div>
  </div>
</template>
