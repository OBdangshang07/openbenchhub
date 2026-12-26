<script setup lang="ts">
/**
 * 表单分节：编号印记 + 标题 + 说明 + 状态。状态 done/error 会同步显示在步骤导轨上。
 */
withDefaults(defineProps<{
  id: string;
  no?: string;
  title: string;
  description?: string;
  state?: 'todo' | 'done' | 'error' | 'optional';
}>(), { no: '', description: '', state: 'todo' });
</script>

<template>
  <section :id="id" class="b-form-section" :class="`st-${state}`" :aria-labelledby="`${id}-title`">
    <header class="bfs-head">
      <span v-if="no" class="bfs-no" aria-hidden="true">{{ no }}</span>
      <div class="bfs-head-text">
        <h2 :id="`${id}-title`" class="bfs-title-text" tabindex="-1">{{ title }}</h2>
        <p v-if="description" class="bfs-desc">{{ description }}</p>
      </div>
      <span v-if="state === 'done'" class="bfs-state ok">已填写</span>
      <span v-else-if="state === 'error'" class="bfs-state err">需修正</span>
      <span v-else-if="state === 'optional'" class="bfs-state opt">选填</span>
      <slot name="aside" />
    </header>
    <div class="bfs-body"><slot /></div>
  </section>
</template>
