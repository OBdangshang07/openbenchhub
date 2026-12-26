<script setup lang="ts">
/**
 * 空状态 / 不可用状态底板。tone：empty（无内容）、error（读取失败）、locked（权限或前置条件）。
 * 默认插槽为说明文字；actions 插槽放下一步操作。
 */
withDefaults(defineProps<{
  title?: string;
  detail?: string;
  tone?: 'empty' | 'error' | 'locked';
}>(), { title: '暂无数据', detail: '', tone: 'empty' });
</script>

<template>
  <div class="empty-plate" :class="`tone-${tone}`" :role="tone === 'error' ? 'alert' : undefined">
    <span class="ep-mark" aria-hidden="true">
      <svg viewBox="0 0 40 40" width="40" height="40">
        <template v-if="tone === 'error'"><rect x="5" y="5" width="30" height="30" rx="2" fill="none" stroke="currentColor" stroke-width="2" transform="rotate(-4 20 20)"/><path d="M20 12v10M20 27v1.5" stroke="currentColor" stroke-width="2.4" stroke-linecap="round"/></template>
        <template v-else-if="tone === 'locked'"><rect x="10" y="18" width="20" height="15" rx="1.5" fill="none" stroke="currentColor" stroke-width="2"/><path d="M14 18v-4a6 6 0 0 1 12 0v4" fill="none" stroke="currentColor" stroke-width="2"/></template>
        <template v-else><path d="M6 14h12v-4h16v22H6z" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linejoin="round"/><path d="M6 18h28" stroke="currentColor" stroke-width="1.2" stroke-dasharray="2 3"/></template>
      </svg>
    </span>
    <div class="t">{{ title }}</div>
    <div class="ep-body"><slot>{{ detail }}</slot></div>
    <div v-if="$slots.actions" class="ep-actions"><slot name="actions" /></div>
  </div>
</template>
