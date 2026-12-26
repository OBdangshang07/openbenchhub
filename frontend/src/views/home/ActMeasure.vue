<script setup lang="ts">
/**
 * 卷一 · 何为度量 —— 三条公开原则沿一把刻度尺排开。
 * 刻度尺主线由 scrollDirector 随滚动"刻"出；悬停/聚焦某条原则时，尺上对应区段以朱砂标出。
 * 静态完整可见，无动画时信息不缺失。
 */
import { ref } from 'vue';

const principles = [
  { no: '壹', t: '固定版本', d: '基准一经发布即封存，内容不可更改。任何时候回到同一版本，题目与评分口径完全一致，结果可复现。', to: '/explore', link: '查看已发布基准' },
  { no: '贰', t: '公开规则', d: '评分规则、收录条件与汇总方式全部公开可查。名次怎么来的，每个人都算得出来。', to: '/rankings', link: '查看计分口径' },
  { no: '叁', t: '多维评价', d: '数值评分与匿名盲评并列呈现，互不回填。样本不足的模型标为候选，不靠只测擅长项目取得名次。', to: '/agent', link: '参与测试与对比' },
];

/* 刻度尺刻度：61 根，每 5 根一长，每 10 根带读数 */
const ticks = Array.from({ length: 61 }, (_, i) => ({
  x: i * 12,
  long: i % 5 === 0,
  label: i % 10 === 0 ? String(i / 2) : '',
}));
const focused = ref<number | null>(null);
</script>

<template>
  <section class="act act-measure" id="measure" aria-labelledby="measure-title">
    <div class="act-inner">
      <header class="act-head">
        <span class="act-no mono">卷一 · MEASURE</span>
        <h2 id="measure-title" class="act-title serif">何为度量</h2>
      </header>
      <svg class="measure-ruler" viewBox="0 0 720 64" role="img" aria-label="刻度尺，三条原则各占一段">
        <rect
          v-for="(p, i) in principles"
          :key="p.t"
          class="ruler-span"
          :class="{ on: focused === i }"
          :x="i * 240 + 2"
          y="30"
          width="236"
          height="10"
        />
        <line data-ruler-line x1="0" y1="40" x2="720" y2="40" stroke="var(--ink)" stroke-width="2"/>
        <g v-for="t in ticks" :key="t.x">
          <line :x1="t.x" :y1="t.long ? 14 : 26" :x2="t.x" y2="40" stroke="var(--ink-2)" :stroke-width="t.long ? 1.6 : 1"/>
          <text v-if="t.label" :x="t.x" y="58" text-anchor="middle" class="measure-tick-label">{{ t.label }}</text>
        </g>
      </svg>
      <ul class="measure-principles">
        <li
          v-for="(p, i) in principles"
          :key="p.t"
          data-measure-item
          :class="{ on: focused === i }"
          @mouseenter="focused = i"
          @mouseleave="focused = null"
          @focusin="focused = i"
          @focusout="focused = null"
        >
          <span class="mp-no serif" aria-hidden="true">{{ p.no }}</span>
          <b class="serif">{{ p.t }}</b>
          <p>{{ p.d }}</p>
          <RouterLink class="mp-link" :to="p.to">{{ p.link }} →</RouterLink>
        </li>
      </ul>
    </div>
  </section>
</template>
