<script setup lang="ts" generic="T extends string">
/**
 * 分段选择：radiogroup 语义，方向键在选项间移动并选中；
 * 滑块随选中项移动（墨底纸字）。用于成绩来源、视图模式、对比模式等少量互斥选项。
 */
import { nextTick, ref } from 'vue';
import { useInkIndicator } from '@/lib/ink-indicator';

export interface SegmentOption<V extends string = string> {
  value: V;
  label: string;
  /** 辅助说明（读屏与 title） */
  hint?: string;
  disabled?: boolean;
}

const props = withDefaults(defineProps<{
  options: SegmentOption<T>[];
  modelValue: T;
  label: string;
  size?: 'md' | 'sm';
  disabled?: boolean;
  /** 窄屏时撑满容器宽度 */
  block?: boolean;
}>(), { size: 'md', disabled: false, block: false });

const emit = defineEmits<{ (e: 'update:modelValue', value: T): void }>();

const root = ref<HTMLElement | null>(null);

function pick(value: T): void {
  if (props.disabled || value === props.modelValue) return;
  emit('update:modelValue', value);
}

function onKey(e: KeyboardEvent): void {
  const opts = props.options.filter((o) => !o.disabled);
  if (!opts.length || props.disabled) return;
  const i = Math.max(0, opts.findIndex((o) => o.value === props.modelValue));
  let next: SegmentOption<T> | undefined;
  if (e.key === 'ArrowRight' || e.key === 'ArrowDown') next = opts[(i + 1) % opts.length];
  else if (e.key === 'ArrowLeft' || e.key === 'ArrowUp') next = opts[(i - 1 + opts.length) % opts.length];
  else if (e.key === 'Home') next = opts[0];
  else if (e.key === 'End') next = opts[opts.length - 1];
  if (!next) return;
  e.preventDefault();
  pick(next.value);
  const target = next.value;
  void nextTick(() => [...(root.value?.querySelectorAll<HTMLElement>('[role="radio"]') ?? [])].find((el) => el.dataset.value === target)?.focus());
}

const { style: thumbStyle, visible: thumbVisible } = useInkIndicator(root, '[role="radio"][aria-checked="true"]', 'x', [() => props.modelValue, () => props.options.map((o) => o.label).join('|')]);
</script>

<template>
  <div
    ref="root"
    class="b-segmented"
    :class="[`s-${size}`, { block, disabled }]"
    role="radiogroup"
    :aria-label="label"
    :aria-disabled="disabled || undefined"
    @keydown="onKey"
  >
    <span class="b-seg-thumb" :class="{ ready: thumbVisible }" :style="thumbStyle" aria-hidden="true"></span>
    <button
      v-for="o in options"
      :key="o.value"
      type="button"
      role="radio"
      class="b-seg"
      :class="{ active: o.value === modelValue }"
      :data-value="o.value"
      :aria-checked="o.value === modelValue"
      :tabindex="o.value === modelValue ? 0 : -1"
      :disabled="disabled || o.disabled"
      :title="o.hint"
      @click="pick(o.value)"
    >{{ o.label }}</button>
  </div>
</template>
