<script setup lang="ts">
// 表格中的 ID 单元格：短码展示 + 悬停全文 + 复制完整 ID。
import { shortId } from '@/lib/format';
import BCopyButton from './BCopyButton.vue';

withDefaults(defineProps<{
  id: string;
  /** 置 false 展示完整 ID */
  short?: boolean;
}>(), { short: true });
</script>

<template>
  <span class="id-cell">
    <code :title="id">{{ short ? shortId(id) : id }}</code>
    <BCopyButton :text="id" label="复制完整 ID" />
  </span>
</template>

<style scoped>
.id-cell { display: inline-flex; align-items: center; gap: 6px; }
</style>
