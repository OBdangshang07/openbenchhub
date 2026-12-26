<script setup lang="ts">
/**
 * 衡 · 天平：对比投票的状态装置。
 * - 预览（悬停/聚焦投票按钮）：横梁轻轻偏向该侧；
 * - 记录（投票保存后）：横梁以阻尼回弹落到该侧，一枚朱砂砝码落入被选中的秤盘；
 *   平局：横梁回正并轻微摆动后静止；弃权：天平整体退淡、升起。
 * 只表达状态，不承载信息：状态文字由页面与读屏可见的投票结果提供（此处 role=img 附简述）。
 */
import { computed } from 'vue';
import { balanceAngle, type BalanceChoice } from '@/lib/balance';

const props = withDefaults(defineProps<{
  choice?: BalanceChoice | null;
  preview?: BalanceChoice | null;
  pending?: BalanceChoice | null;
}>(), { choice: null, preview: null, pending: null });

const ARM = 230;
const angle = computed(() => balanceAngle(props.choice, props.pending ?? props.preview));
const drop = computed(() => ARM * Math.sin((angle.value * Math.PI) / 180));
const state = computed(() => (props.choice ? `rec-${props.choice.toLowerCase()}` : props.pending ? 'pending' : props.preview ? 'preview' : 'idle'));
const label = computed(() => {
  const names: Record<BalanceChoice, string> = { LEFT: '偏向左侧作品', RIGHT: '偏向右侧作品', TIE: '两侧持平', ABSTAIN: '已弃权' };
  if (props.choice) return `天平：${names[props.choice]}（投票已记录）`;
  return '天平：尚未投票';
});
</script>

<template>
  <figure class="vote-balance" :class="state" role="img" :aria-label="label">
    <svg viewBox="0 0 640 150" preserveAspectRatio="xMidYMid meet" focusable="false" aria-hidden="true">
      <!-- 立柱与底座 -->
      <path class="vb-base" d="M268 142h104l-14-10h-76z" />
      <line class="vb-post" x1="320" y1="40" x2="320" y2="134" />
      <!-- 横梁（绕支点旋转） -->
      <g class="vb-beam" :style="{ transform: `rotate(${angle}deg)` }">
        <line x1="90" y1="38" x2="550" y2="38" />
        <g class="vb-ticks"><line v-for="i in 11" :key="i" :x1="90 + (i - 1) * 46" y1="33" :x2="90 + (i - 1) * 46" y2="38" /></g>
        <circle cx="90" cy="38" r="4" /><circle cx="550" cy="38" r="4" />
      </g>
      <circle class="vb-pivot" cx="320" cy="38" r="7" />
      <path class="vb-pointer" d="M320 26l-5-12h10z" :style="{ transform: `rotate(${angle}deg)` }" />
      <!-- 秤盘（随横梁端点升降，保持竖直） -->
      <g class="vb-pan left" :style="{ transform: `translateY(${-drop}px)` }">
        <line x1="90" y1="38" x2="58" y2="104" /><line x1="90" y1="38" x2="122" y2="104" />
        <path d="M46 104h88c-4 16-24 22-44 22s-40-6-44-22z" />
        <text x="90" y="98" text-anchor="middle">A</text>
        <rect class="vb-weight" :class="{ on: choice === 'LEFT' }" x="80" y="84" width="20" height="16" rx="2" />
      </g>
      <g class="vb-pan right" :style="{ transform: `translateY(${drop}px)` }">
        <line x1="550" y1="38" x2="518" y2="104" /><line x1="550" y1="38" x2="582" y2="104" />
        <path d="M506 104h88c-4 16-24 22-44 22s-40-6-44-22z" />
        <text x="550" y="98" text-anchor="middle">B</text>
        <rect class="vb-weight" :class="{ on: choice === 'RIGHT' }" x="540" y="84" width="20" height="16" rx="2" />
      </g>
    </svg>
  </figure>
</template>

<style scoped>
.vote-balance { margin: 0 auto 6px; max-width: 640px; color: var(--ink); transition: opacity var(--dur-slow), transform var(--dur-slow) var(--ease-out-emphasis); }
svg { display: block; width: 100%; height: auto; overflow: visible; }
.vb-base { fill: var(--ink); }
.vb-post { stroke: var(--ink); stroke-width: 4; }
.vb-beam, .vb-pointer { transform-box: view-box; transform-origin: 320px 38px; transition: transform 1100ms cubic-bezier(.3, 1.55, .5, 1); }
.vb-beam line { stroke: var(--ink); stroke-width: 5; stroke-linecap: round; }
.vb-beam .vb-ticks line { stroke-width: 1.2; stroke: var(--ink-2); }
.vb-beam circle { fill: var(--ink); }
.vb-pivot { fill: var(--seal); stroke: var(--paper); stroke-width: 2; }
.vb-pointer { fill: var(--seal); }
.vb-pan { transition: transform 1100ms cubic-bezier(.3, 1.55, .5, 1); }
.vb-pan line { stroke: var(--ink-2); stroke-width: 1.2; }
.vb-pan path { fill: var(--card); stroke: var(--ink); stroke-width: 2; transition: fill var(--dur-base); }
.vb-pan text { font-family: var(--serif); font-weight: 700; font-size: 18px; fill: var(--ink-3); transition: fill var(--dur-base), opacity var(--dur-base); }
.vb-weight { fill: var(--seal); opacity: 0; transform-box: fill-box; transform-origin: 50% 100%; transform: translateY(-70px); }
.vb-weight.on { animation: weight-drop 900ms cubic-bezier(.5, 0, .75, 0) forwards, weight-settle 520ms 380ms cubic-bezier(.3, 1.8, .5, 1) forwards; }
@keyframes weight-drop { 0% { opacity: 0; transform: translateY(-70px); } 20% { opacity: 1; } 42% { transform: translateY(0); opacity: 1; } 100% { transform: translateY(0); opacity: 1; } }
@keyframes weight-settle { 0% { transform: translateY(0) scaleY(.75); } 100% { transform: translateY(0) scaleY(1); opacity: 1; } }
.vote-balance.preview .vb-beam line, .vote-balance.pending .vb-beam line { stroke: var(--ink-2); }
.vote-balance.rec-left .vb-pan.left path, .vote-balance.rec-right .vb-pan.right path { fill: var(--seal-soft); stroke: var(--seal); }
.vote-balance.rec-left .vb-pan.left text, .vote-balance.rec-right .vb-pan.right text { opacity: 0; }
.vote-balance.rec-tie .vb-beam { animation: beam-wobble 1300ms ease-out; }
.vote-balance.rec-tie .vb-pan path { stroke: var(--olive); }
@keyframes beam-wobble { 0% { transform: rotate(0); } 18% { transform: rotate(3.2deg); } 38% { transform: rotate(-2.4deg); } 58% { transform: rotate(1.4deg); } 78% { transform: rotate(-.6deg); } 100% { transform: rotate(0); } }
.vote-balance.rec-abstain { opacity: .38; transform: translateY(-6px); }
@media (max-width: 760px) { .vote-balance { max-width: 420px; } }
</style>
