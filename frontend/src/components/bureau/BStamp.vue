<script setup lang="ts">
export type StampVariant = 'sealed' | 'pending' | 'draft' | 'ok';

/** 印章。press 为 true 时挂载即播放一次「落印」动画（用于刚发生的状态变化）。 */
withDefaults(defineProps<{
  variant?: StampVariant;
  text?: string;
  press?: boolean;
}>(), { variant: 'draft', text: '', press: false });
</script>

<template>
  <span class="stamp" :class="[variant, { 'is-pressed': press }]"><slot>{{ text }}</slot></span>
</template>
