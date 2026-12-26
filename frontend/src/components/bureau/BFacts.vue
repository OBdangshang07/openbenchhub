<script setup lang="ts">
/**
 * 事实清单（dl）：标签 / 值成对展示。items 中值为空时显示「—」。
 * layout：stack 纵向（侧栏）、grid 多列（抬头元信息）、inline 横排紧凑。
 * 也可用默认插槽直接放 <div class="fact"><dt/><dd/></div>。
 */
export interface Fact { k: string; v?: string | number | null; mono?: boolean; tone?: 'warn' | 'ok' }

withDefaults(defineProps<{
  items?: Fact[];
  title?: string;
  layout?: 'stack' | 'grid' | 'inline';
}>(), { items: () => [], title: '', layout: 'stack' });
</script>

<template>
  <section class="b-facts" :class="`l-${layout}`">
    <h2 v-if="title" class="facts-title">{{ title }}</h2>
    <dl>
      <div v-for="f in items" :key="f.k" class="fact" :class="f.tone ? `tone-${f.tone}` : undefined">
        <dt>{{ f.k }}</dt>
        <dd :class="{ mono: f.mono }">{{ f.v === null || f.v === undefined || f.v === '' ? '—' : f.v }}</dd>
      </div>
      <slot />
    </dl>
    <slot name="after" />
  </section>
</template>
