<script setup lang="ts">
// 纯图标复制按钮。复制成功后图标短暂变为对勾。
import { onBeforeUnmount, ref } from 'vue';
import { Check, Copy } from 'lucide-vue-next';
import { copyText } from '@/lib/clipboard';
import { useToastStore } from '@/stores/toast';

const props = withDefaults(defineProps<{
  text: string;
  /** 无障碍标签 */
  label?: string;
}>(), { label: '复制' });

const toast = useToastStore();
const done = ref(false);
let timer: ReturnType<typeof setTimeout> | undefined;

async function onCopy(): Promise<void> {
  try {
    await copyText(props.text);
    done.value = true;
    clearTimeout(timer);
    timer = setTimeout(() => { done.value = false; }, 1400);
    toast.ok('已复制');
  } catch (e) {
    toast.error(e, '复制失败，请手动复制');
  }
}
onBeforeUnmount(() => clearTimeout(timer));
</script>

<template>
  <button type="button" class="icon-btn" :class="{ done }" :aria-label="label" :title="label" @click.stop="onCopy">
    <Check v-if="done" :size="14" aria-hidden="true" />
    <Copy v-else :size="14" aria-hidden="true" />
  </button>
</template>
