<script setup lang="ts">
// PLATE 统计行：标签 + 分数。warn 时用赭色小字（如「◌ 等待执行节点」）。
withDefaults(defineProps<{
  label: string;
  value: string | number;
  warn?: boolean;
}>(), { warn: false });
</script>

<template>
  <div class="row">
    <span>{{ label }}</span>
    <span class="num" :class="{ warn }">{{ value }}</span>
  </div>
</template>
