<script setup lang="ts">
/**
 * 文件投放区：包裹原生 <input type="file">（仍可聚焦、可读屏、可被测试与表单直接使用）。
 * 拖入文件时把 FileList 交给原生输入框并派发 change，沿用页面原有的 change 处理函数。
 */
import { ref } from 'vue';
import { Upload } from 'lucide-vue-next';

const props = withDefaults(defineProps<{
  id?: string;
  accept?: string;
  disabled?: boolean;
  label?: string;
  hint?: string;
  multiple?: boolean;
}>(), { id: undefined, accept: undefined, disabled: false, label: '选择文件', hint: '', multiple: false });

const emit = defineEmits<{ (e: 'change', ev: Event): void }>();

const input = ref<HTMLInputElement | null>(null);
const over = ref(false);
let depth = 0;

function enter(e: DragEvent): void {
  if (props.disabled || !e.dataTransfer?.types.includes('Files')) return;
  e.preventDefault();
  depth += 1;
  over.value = true;
}
function leave(): void {
  depth = Math.max(0, depth - 1);
  if (depth === 0) over.value = false;
}
function drop(e: DragEvent): void {
  depth = 0;
  over.value = false;
  if (props.disabled || !input.value || !e.dataTransfer?.files.length) return;
  e.preventDefault();
  try {
    input.value.files = e.dataTransfer.files;
  } catch {
    return;
  }
  input.value.dispatchEvent(new Event('change', { bubbles: true }));
}
</script>

<template>
  <div
    class="b-file-drop"
    :class="{ over, disabled }"
    @dragenter="enter"
    @dragover.prevent="() => {}"
    @dragleave="leave"
    @drop="drop"
  >
    <Upload class="fd-icon" :size="20" aria-hidden="true" />
    <div class="fd-text">
      <span class="fd-label">{{ over ? '松开即上传' : label }}</span>
      <span v-if="hint" class="fd-hint">{{ hint }}</span>
    </div>
    <input
      :id="id"
      ref="input"
      class="fd-input"
      type="file"
      :accept="accept"
      :multiple="multiple"
      :disabled="disabled"
      @change="emit('change', $event)"
    >
  </div>
</template>
