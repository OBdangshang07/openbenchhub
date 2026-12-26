<script setup lang="ts">
/**
 * 杆秤称量台 —— 「衡 · 双器对检」的核心视觉。
 * 每次称量（round 变化 + :key 重挂载）播放：秤杆自水平经阻尼弹性摆动，
 * 摆幅由分差决定，分高一侧下沉；定格后落「检定讫」朱砂印并显影读数。
 * prefers-reduced-motion：直接呈现定格状态，无动画。
 * 分数来源为真实总榜，本组件只做呈现，不产生任何数据。
 */
import { computed, onMounted, onUnmounted, reactive, ref } from 'vue';
import gsap from 'gsap';

const props = defineProps<{
  leftName: string;
  rightName: string;
  leftScore: number;
  rightScore: number;
}>();

/* ---- 几何（viewBox 800×340，提纽悬吊式杆秤） ---- */
const FUL = { x: 400, y: 84 };          /* 提纽吊点/秤杆支点 */
const BEAM = { x1: 116, x2: 684, y: 84 };
const END_L = { x: 128, y: 84 };
const END_R = { x: 672, y: 84 };
const CHAIN = 108;                       /* 链条长度 */

const ticks = Array.from({ length: 25 }, (_, i) => ({
  x: 140 + i * 22,
  long: i % 4 === 0,
}));

/* ---- 摆动状态 ---- */
const state = reactive({ angle: 0 });
const settled = ref(false);
const stamped = ref(false);
const stampEl = ref<HTMLElement | null>(null);
const rigEl = ref<HTMLElement | null>(null);

const diff = computed(() => props.leftScore - props.rightScore);
const finalAngle = computed(() => {
  if (Math.abs(diff.value) < 1e-9) return 0;
  const deg = Math.min(3 + Math.abs(diff.value) * 0.35, 9);
  /* 分高侧下沉；SVG 正角为顺时针（右沉），左胜取负 */
  return diff.value > 0 ? -deg : deg;
});

const rad = computed(() => (state.angle * Math.PI) / 180);
function rot(p: { x: number; y: number }): { x: number; y: number } {
  const dx = p.x - FUL.x;
  const dy = p.y - FUL.y;
  const c = Math.cos(rad.value);
  const s = Math.sin(rad.value);
  return { x: FUL.x + dx * c - dy * s, y: FUL.y + dx * s + dy * c };
}
const endL = computed(() => rot(END_L));
const endR = computed(() => rot(END_R));
const beamTransform = computed(() => `rotate(${state.angle} ${FUL.x} ${FUL.y})`);

const short = (name: string): string => name.length > 12 ? `${name.slice(0, 12)}…` : name;

/* ---- 称量动画 ---- */
let tween: gsap.core.Tween | null = null;

onMounted(() => {
  const reduce = window.matchMedia('(prefers-reduced-motion: reduce)').matches;
  if (reduce) {
    state.angle = finalAngle.value;
    settled.value = true;
    stamped.value = true;
    return;
  }
  state.angle = 0;
  tween = gsap.to(state, {
    angle: finalAngle.value,
    duration: 2.6,
    ease: 'elastic.out(1, 0.16)',
    delay: .35,
    onComplete: () => {
      settled.value = true;
      stamped.value = true;
      requestAnimationFrame(() => {
        if (stampEl.value) {
          gsap.fromTo(stampEl.value,
            { scale: 1.8, autoAlpha: 0, rotate: -16 },
            { scale: 1, autoAlpha: 1, rotate: -6, duration: .3, ease: 'power4.in' });
        }
        if (rigEl.value) {
          gsap.to(rigEl.value, { y: 3, duration: .06, yoyo: true, repeat: 1, delay: .28, ease: 'power1.inOut' });
        }
      });
    },
  });
});

onUnmounted(() => { tween?.kill(); tween = null; });
</script>

<template>
  <div ref="rigEl" class="steelyard" role="img"
    :aria-label="`称量结果：${leftName} ${leftScore.toFixed(2)} 分，${rightName} ${rightScore.toFixed(2)} 分`">
    <svg viewBox="0 0 800 340" class="steelyard-svg" aria-hidden="true">
      <!-- 提纽与吊绳 -->
      <line :x1="FUL.x" y1="16" :x2="FUL.x" :y2="FUL.y" stroke="var(--ink-2)" stroke-width="2"/>
      <circle :cx="FUL.x" cy="14" r="7" fill="none" stroke="var(--ink)" stroke-width="2.5"/>
      <path d="M 384 22 Q 400 34 416 22" fill="none" stroke="var(--ink-2)" stroke-width="1.5"/>

      <!-- 秤杆（绕支点旋转） -->
      <g :transform="beamTransform">
        <rect :x="BEAM.x1" :y="BEAM.y - 5" :width="BEAM.x2 - BEAM.x1" height="10" rx="3"
          fill="var(--ink)" />
        <g v-for="t in ticks" :key="t.x">
          <line :x1="t.x" :y1="BEAM.y - 5" :x2="t.x" :y2="BEAM.y - (t.long ? 16 : 11)"
            :stroke="t.long ? 'var(--paper)' : 'var(--hairline-dark)'" :stroke-width="t.long ? 1.6 : 1"/>
        </g>
        <!-- 支点定盘星 -->
        <line :x1="FUL.x" :y1="BEAM.y - 5" :x2="FUL.x" :y2="BEAM.y - 20" stroke="var(--seal)" stroke-width="2"/>
        <text :x="END_L.x - 8" :y="BEAM.y - 24" class="sy-side">左</text>
        <text :x="END_R.x + 8" :y="BEAM.y - 24" class="sy-side">右</text>
      </g>
      <circle :cx="FUL.x" :cy="FUL.y" r="4.5" fill="var(--seal)"/>

      <!-- 左盘 -->
      <g>
        <line :x1="endL.x" :y1="endL.y" :x2="endL.x" :y2="endL.y + CHAIN" stroke="var(--ink-2)" stroke-width="1.6"/>
        <path :d="`M ${endL.x - 62} ${endL.y + CHAIN} Q ${endL.x} ${endL.y + CHAIN + 26} ${endL.x + 62} ${endL.y + CHAIN}`"
          fill="var(--paper-2)" stroke="var(--ink)" stroke-width="2"/>
        <text :x="endL.x" :y="endL.y + CHAIN + 34" text-anchor="middle" class="sy-name">{{ short(leftName) }}</text>
        <text v-if="settled" :x="endL.x" :y="endL.y + CHAIN + 58" text-anchor="middle"
          class="sy-score" :class="{ win: diff > 0 }">{{ leftScore.toFixed(2) }}</text>
      </g>

      <!-- 右盘 -->
      <g>
        <line :x1="endR.x" :y1="endR.y" :x2="endR.x" :y2="endR.y + CHAIN" stroke="var(--ink-2)" stroke-width="1.6"/>
        <path :d="`M ${endR.x - 62} ${endR.y + CHAIN} Q ${endR.x} ${endR.y + CHAIN + 26} ${endR.x + 62} ${endR.y + CHAIN}`"
          fill="var(--paper-2)" stroke="var(--ink)" stroke-width="2"/>
        <text :x="endR.x" :y="endR.y + CHAIN + 34" text-anchor="middle" class="sy-name">{{ short(rightName) }}</text>
        <text v-if="settled" :x="endR.x" :y="endR.y + CHAIN + 58" text-anchor="middle"
          class="sy-score" :class="{ win: diff < 0 }">{{ rightScore.toFixed(2) }}</text>
      </g>
    </svg>

    <div v-if="stamped" ref="stampEl" class="sy-stamp serif" aria-hidden="true">检定讫</div>
  </div>
</template>

<style scoped>
.steelyard { position: relative; }
.steelyard-svg { width: 100%; height: auto; display: block; }
.sy-side { font-family: var(--serif); font-size: 15px; fill: var(--ink-3); }
.sy-name { font-family: var(--sans); font-size: 13px; fill: var(--ink); }
.sy-score {
  font-family: var(--mono); font-size: 19px; font-weight: 600;
  fill: var(--ink-2); font-variant-numeric: tabular-nums;
}
.sy-score.win { fill: var(--seal); }
.sy-stamp {
  position: absolute; left: 50%; top: 38%;
  translate: -50% 0;
  padding: 8px 18px; border: 3px solid var(--seal); border-radius: var(--radius-xs);
  color: var(--seal); font-size: var(--text-card-title); letter-spacing: .22em;
  background: var(--seal-soft);
  user-select: none; pointer-events: none;
}
</style>
