<script setup lang="ts">
/**
 * 开关：原生 checkbox + role=switch，保留表单语义与键盘（空格）操作。
 */
const model = defineModel<boolean>({ default: false });
withDefaults(defineProps<{
  label: string;
  hint?: string;
  disabled?: boolean;
  id?: string;
}>(), { hint: '', disabled: false, id: undefined });
</script>

<template>
  <label class="b-switch" :class="{ on: model, disabled }">
    <input :id="id" v-model="model" type="checkbox" role="switch" :aria-checked="model" :disabled="disabled">
    <span class="sw-track" aria-hidden="true"><span class="sw-knob"></span></span>
    <span class="sw-text"><span class="sw-label">{{ label }}</span><span v-if="hint" class="sw-hint">{{ hint }}</span></span>
  </label>
</template>
