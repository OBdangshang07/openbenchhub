<script setup lang="ts">
/**
 * 只读值 + 复制按钮。复制成功后图标转为对勾 1.6 秒，并通过 aria-live 告知读屏。
 */
import { onBeforeUnmount, ref } from 'vue';
import { Check, Copy } from 'lucide-vue-next';
import { copyText } from '@/lib/clipboard';
import { useToastStore } from '@/stores/toast';

const props = withDefaults(defineProps<{
  value: string;
  label?: string;
  copyLabel?: string;
  /** 复制成功的提示文字（toast），为空则只在按钮上反馈 */
  successMessage?: string;
  mono?: boolean;
}>(), { label: '', copyLabel: '复制', successMessage: '', mono: true });

const toast = useToastStore();
const copied = ref(false);
let timer: ReturnType<typeof setTimeout> | undefined;

async function copy(): Promise<void> {
  try {
    await copyText(props.value);
    copied.value = true;
    clearTimeout(timer);
    timer = setTimeout(() => { copied.value = false; }, 1600);
    if (props.successMessage) toast.ok(props.successMessage);
  } catch (e) {
    toast.error(e, '复制失败，请手动选择文本复制');
  }
}
onBeforeUnmount(() => clearTimeout(timer));
</script>

<template>
  <div class="b-copy-field" :class="{ copied }">
    <span v-if="label" class="cf-label">{{ label }}</span>
    <code class="cf-value" :class="{ plain: !mono }" :title="value">{{ value }}</code>
    <button type="button" class="cf-btn" :aria-label="`${copyLabel}${label ? '：' + label : ''}`" @click="copy">
      <span class="cf-icon" aria-hidden="true"><Check v-if="copied" :size="16" /><Copy v-else :size="16" /></span>
      <span class="cf-text">{{ copied ? '已复制' : copyLabel }}</span>
    </button>
    <span class="sr-only" aria-live="polite">{{ copied ? '已复制' : '' }}</span>
  </div>
</template>
