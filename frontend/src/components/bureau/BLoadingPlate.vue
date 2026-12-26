<script setup lang="ts">
/**
 * 加载占位：墨晕骨架，按内容形状呈现（lines 文本 / cards 卡片 / rows 记录行 / block 区块）。
 * 保留 role=status 与可读的加载说明；减弱动效时不闪动。
 */
withDefaults(defineProps<{
  label?: string;
  shape?: 'lines' | 'cards' | 'rows' | 'block';
  count?: number;
}>(), { label: '加载中', shape: 'rows', count: 3 });
</script>

<template>
  <div class="loading-plate" :class="`sk-${shape}`" role="status" aria-live="polite">
    <span class="sr-only">{{ label }}…</span>
    <template v-if="shape === 'cards'">
      <div v-for="i in count" :key="i" class="sk-card" aria-hidden="true">
        <span class="sk sk-meta"></span><span class="sk sk-title"></span><span class="sk sk-line"></span><span class="sk sk-line short"></span>
      </div>
    </template>
    <template v-else-if="shape === 'lines'">
      <span v-for="i in count" :key="i" class="sk sk-line" :class="{ short: i === count }" aria-hidden="true"></span>
    </template>
    <template v-else-if="shape === 'block'">
      <span class="sk sk-block" aria-hidden="true"></span>
    </template>
    <template v-else>
      <div v-for="i in count" :key="i" class="sk-row" aria-hidden="true">
        <span class="sk sk-dot"></span><span class="sk sk-line"></span><span class="sk sk-tag"></span>
      </div>
    </template>
    <span class="loading-caption" aria-hidden="true"><span class="dots"></span> {{ label }}</span>
  </div>
</template>
