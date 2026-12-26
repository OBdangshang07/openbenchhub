<script setup lang="ts">
/**
 * 目录卡片。传 to 时标题是真正的站内链接，并通过伸展覆盖整张卡片
 * （中键、新标签打开、复制链接均可用）；卡片内的标签等次级控件位于覆盖层之上，可单独聚焦点击。
 * 未传 to 时保留旧的 open 事件行为（兼容）。
 * slots: mark（领域等标记）/ 默认（摘要）/ foot（元信息）/ aside（右上角附加）。
 */
import type { RouteLocationRaw } from 'vue-router';
import BStamp, { type StampVariant } from './BStamp.vue';
import { vTilt } from '@/lib/motion';

defineProps<{
  callno: string;
  title: string;
  to?: RouteLocationRaw;
  stampVariant?: StampVariant;
  stampText?: string;
  /** 卡片编号前缀，默认「标识」 */
  callnoLabel?: string;
}>();

const emit = defineEmits<{ (e: 'open'): void }>();
</script>

<template>
  <article
    v-if="to"
    v-tilt
    class="cat-card linked"
  >
    <span class="cat-sheen" aria-hidden="true"></span>
    <div class="head">
      <div class="head-text">
        <div class="callno" :title="callno"><span class="callno-k">{{ callnoLabel ?? '标识' }}</span> {{ callno }}</div>
        <h3><RouterLink :to="to" class="cat-link">{{ title }}</RouterLink></h3>
      </div>
      <BStamp v-if="stampText" :variant="stampVariant ?? 'draft'">{{ stampText }}</BStamp>
    </div>
    <slot name="mark" />
    <div v-if="$slots.default" class="desc"><slot /></div>
    <div v-if="$slots.foot" class="foot"><slot name="foot" /></div>
    <span class="cat-go" aria-hidden="true">→</span>
  </article>
  <article
    v-else
    class="cat-card"
    role="link"
    tabindex="0"
    :aria-label="title"
    @click="emit('open')"
    @keydown.enter.self="emit('open')"
    @keydown.space.self.prevent="emit('open')"
  >
    <div class="head">
      <div class="head-text">
        <div class="callno" :title="callno"><span class="callno-k">{{ callnoLabel ?? '标识' }}</span> {{ callno }}</div>
        <h3>{{ title }}</h3>
      </div>
      <BStamp v-if="stampText" :variant="stampVariant ?? 'draft'">{{ stampText }}</BStamp>
    </div>
    <slot name="mark" />
    <div v-if="$slots.default" class="desc"><slot /></div>
    <div v-if="$slots.foot" class="foot"><slot name="foot" /></div>
  </article>
</template>
