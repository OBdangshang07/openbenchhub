<script setup lang="ts">
/**
 * 兼容入口：旧的档案夹签页 API（tabs + v-model）现由 BTabs 实现，
 * 获得 tablist 语义、方向键操作与滑动墨线。
 */
import BTabs, { type TabItem } from './BTabs.vue';

export type FolioTab = TabItem;

defineProps<{ tabs: FolioTab[]; modelValue: string; label?: string; idBase?: string }>();
const emit = defineEmits<{ (e: 'update:modelValue', key: string): void }>();
</script>

<template>
  <BTabs :tabs="tabs" :model-value="modelValue" :label="label ?? '分类'" :id-base="idBase" @update:model-value="emit('update:modelValue', $event)" />
</template>
