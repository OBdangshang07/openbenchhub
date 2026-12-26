<script setup lang="ts">
/**
 * 页面抬头：面包屑 / 眉题 / 标题 / 导语 / 操作 / 元信息。
 * 全站页面统一使用，标题层级固定为 h1。
 * slots: title（覆盖标题文字）、lede、actions、meta、默认（抬头下方附加内容）。
 */
import type { RouteLocationRaw } from 'vue-router';

export interface Crumb { label: string; to?: RouteLocationRaw }

withDefaults(defineProps<{
  title?: string;
  eyebrow?: string;
  lede?: string;
  crumbs?: Crumb[];
  /** 紧凑：用于详情页内嵌或工作台 */
  compact?: boolean;
}>(), { title: '', eyebrow: '', lede: '', crumbs: () => [], compact: false });
</script>

<template>
  <header class="b-page-head" :class="{ compact }">
    <nav v-if="crumbs.length" class="b-crumbs" aria-label="面包屑">
      <ol>
        <li v-for="(c, i) in crumbs" :key="i">
          <RouterLink v-if="c.to && i < crumbs.length - 1" :to="c.to">{{ c.label }}</RouterLink>
          <span v-else :aria-current="i === crumbs.length - 1 ? 'page' : undefined">{{ c.label }}</span>
        </li>
      </ol>
    </nav>
    <div class="b-page-head-main">
      <div class="b-page-head-text">
        <p v-if="eyebrow || $slots.eyebrow" class="b-eyebrow"><slot name="eyebrow">{{ eyebrow }}</slot></p>
        <h1 class="b-page-title"><slot name="title">{{ title }}</slot></h1>
        <p v-if="lede || $slots.lede" class="b-lede"><slot name="lede">{{ lede }}</slot></p>
      </div>
      <div v-if="$slots.actions" class="b-page-actions"><slot name="actions" /></div>
    </div>
    <div v-if="$slots.meta" class="b-page-meta"><slot name="meta" /></div>
    <slot />
  </header>
</template>
