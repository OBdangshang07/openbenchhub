<script setup lang="ts">
/**
 * 权重分配账条：一条 100 分的横条按各维度权重分段；拖动分隔线即在相邻两项之间转移权重，总和不变。
 * 每条分隔线是 role=slider：←/→ 调 1 分，Shift+←/→ 调 5 分；读屏报出两侧维度与分值。
 * 总和不是 100 时，可一键按比例调整为 100（不自动改写作者数据）。
 * relative 模式（基准集成员权重）：权重是相对值，账条按当前总和分段并显示占比，不出现「未分配」；
 * min 为每项下限（例如成员权重须 ≥ 1），拖动不会把任一项压到下限以下。
 */
import { computed, ref } from 'vue';
import { boundaryPositions, moveBoundary, normalizeWeights, weightSum } from '@/lib/weights';

const props = withDefaults(defineProps<{
  modelValue: number[];
  labels: string[];
  total?: number;
  disabled?: boolean;
  /** 相对权重：账条按当前总和分段，显示占比 */
  relative?: boolean;
  /** 每项下限 */
  min?: number;
}>(), { total: 100, disabled: false, relative: false, min: 0 });

const emit = defineEmits<{ (e: 'update:modelValue', value: number[]): void }>();

const bar = ref<HTMLElement | null>(null);
const dragging = ref<number | null>(null);
const sum = computed(() => weightSum(props.modelValue));
const balanced = computed(() => props.relative || sum.value === props.total);
const scale = computed(() => (props.relative ? Math.max(1, sum.value) : Math.max(sum.value, props.total)));
const shareOf = (w: number | undefined) => (sum.value > 0 ? Math.round((Math.max(0, w || 0) / sum.value) * 100) : 0);
const positions = computed(() => boundaryPositions(props.modelValue));
const name = (i: number) => props.labels[i]?.trim() || `维度 ${i + 1}`;

function shift(i: number, delta: number): void {
  if (props.disabled || delta === 0) return;
  const next = moveBoundary(props.modelValue, i, delta, props.min);
  if (next.some((v, k) => v !== Math.round(props.modelValue[k] ?? 0))) emit('update:modelValue', next);
}

function onKey(i: number, e: KeyboardEvent): void {
  const step = e.shiftKey ? 5 : 1;
  if (e.key === 'ArrowRight' || e.key === 'ArrowUp') { e.preventDefault(); shift(i, step); }
  else if (e.key === 'ArrowLeft' || e.key === 'ArrowDown') { e.preventDefault(); shift(i, -step); }
}

let startX = 0;
let startWeights: number[] = [];
function onDown(i: number, e: PointerEvent): void {
  if (props.disabled || !bar.value) return;
  e.preventDefault();
  (e.currentTarget as HTMLElement).setPointerCapture?.(e.pointerId);
  dragging.value = i;
  startX = e.clientX;
  startWeights = [...props.modelValue];
}
function onMove(i: number, e: PointerEvent): void {
  if (dragging.value !== i || !bar.value) return;
  const perPoint = bar.value.clientWidth / scale.value;
  const points = Math.round((e.clientX - startX) / perPoint);
  const next = moveBoundary(startWeights, i, points, props.min);
  if (next.some((v, k) => v !== Math.round(props.modelValue[k] ?? 0))) emit('update:modelValue', next);
}
function onUp(): void { dragging.value = null; }

function normalize(): void {
  emit('update:modelValue', normalizeWeights(props.modelValue, props.total, props.min));
}
</script>

<template>
  <div class="b-weights" :class="{ dragging: dragging !== null, unbalanced: !balanced, disabled, relative }">
    <div ref="bar" class="bw-bar">
      <template v-for="(w, i) in modelValue" :key="i">
        <div class="bw-seg" :class="`c${i % 5}`" :style="{ flexGrow: Math.max(0, w || 0), flexBasis: 0 }" :title="`${name(i)}：${w || 0}`">
          <span class="bw-seg-label"><b>{{ relative ? `${shareOf(w)}%` : w || 0 }}</b><span>{{ name(i) }}</span></span>
        </div>
        <button
          v-if="i < modelValue.length - 1"
          type="button"
          class="bw-handle"
          role="slider"
          :aria-label="`${name(i)} 与 ${name(i + 1)} 之间的分界`"
          aria-valuemin="0"
          :aria-valuemax="scale"
          :aria-valuenow="positions[i]"
          :aria-valuetext="relative ? `${name(i)} 权重 ${modelValue[i] || 0}（${shareOf(modelValue[i])}%），${name(i + 1)} 权重 ${modelValue[i + 1] || 0}（${shareOf(modelValue[i + 1])}%）` : `${name(i)} ${modelValue[i] || 0} 分，${name(i + 1)} ${modelValue[i + 1] || 0} 分`"
          :disabled="disabled"
          @keydown="onKey(i, $event)"
          @pointerdown="onDown(i, $event)"
          @pointermove="onMove(i, $event)"
          @pointerup="onUp"
          @pointercancel="onUp"
        ><span class="bw-grip" aria-hidden="true"></span></button>
      </template>
      <div v-if="!relative && sum < total" class="bw-gap" :style="{ flexGrow: total - sum, flexBasis: 0 }" :title="`未分配 ${total - sum}`"><span>未分配 {{ total - sum }}</span></div>
    </div>
    <div class="bw-foot">
      <span v-if="relative" class="bw-sum ok">权重合计 <b>{{ sum }}</b></span>
      <span v-else class="bw-sum" :class="{ ok: balanced }">合计 <b>{{ sum }}</b> / {{ total }}</span>
      <span class="hint">拖动分界线或用方向键在相邻两项间转移权重（Shift 一次 5）。</span>
      <button v-if="relative && sum !== total && modelValue.length > 1" type="button" class="btn sm" :disabled="disabled" @click="normalize">换算为百分制（合计 {{ total }}）</button>
      <button v-else-if="!balanced && modelValue.length" type="button" class="btn sm" :disabled="disabled" @click="normalize">按比例调整为 {{ total }}</button>
    </div>
  </div>
</template>

<style scoped>
.b-weights { margin: 4px 0 14px; }
.bw-bar { display: flex; align-items: stretch; height: 54px; border: 1px solid var(--ink); background: var(--paper-2); box-shadow: var(--shadow-stamp-sm); user-select: none; touch-action: none; }
.bw-seg { position: relative; min-width: 0; overflow: hidden; transition: flex-grow 380ms cubic-bezier(.3,1.3,.5,1), background var(--dur-base); }
.dragging .bw-seg { transition: background var(--dur-base); }
.bw-seg.c0 { background: var(--seal); color: var(--seal-on); }
.bw-seg.c1 { background: var(--ink); color: var(--paper); }
.bw-seg.c2 { background: var(--brass); color: var(--paper); }
.bw-seg.c3 { background: var(--olive); color: var(--paper); }
.bw-seg.c4 { background: var(--ink-3); color: var(--paper); }
.bw-seg-label { position: absolute; inset: 0; display: flex; flex-direction: column; justify-content: center; padding: 0 10px; white-space: nowrap; line-height: 1.25; }
.bw-seg-label b { font-family: var(--mono); font-size: var(--text-emphasis); }
.bw-seg-label span { font-size: 12px; overflow: hidden; text-overflow: ellipsis; opacity: .9; }
.bw-handle {
  position: relative; z-index: 2; flex: none; width: 14px; margin: -6px -7px; padding: 0; border: 0; background: transparent; cursor: ew-resize; touch-action: none;
}
.bw-grip { position: absolute; left: 50%; top: 0; bottom: 0; width: 4px; margin-left: -2px; background: var(--paper); border: 1px solid var(--ink); border-radius: 2px; transition: transform var(--dur-fast) var(--ease-press), background var(--dur-fast); }
.bw-handle:hover .bw-grip, .bw-handle:focus-visible .bw-grip { transform: scaleX(1.6); background: var(--seal-on); }
.bw-handle:focus-visible { outline: none; }
.bw-handle:focus-visible .bw-grip { box-shadow: 0 0 0 3px var(--seal); }
.bw-gap { display: grid; place-items: center; overflow: hidden; background: repeating-linear-gradient(-45deg, transparent 0 6px, rgba(174,58,32,.12) 6px 12px); color: var(--seal); font-family: var(--mono); font-size: 12px; white-space: nowrap; }
.bw-foot { display: flex; flex-wrap: wrap; align-items: center; gap: 6px 16px; margin-top: 8px; }
.bw-sum { font-family: var(--mono); font-size: var(--text-small); color: var(--seal); }
.bw-sum.ok { color: var(--olive); }
.unbalanced .bw-bar { border-color: var(--seal); }
.disabled { opacity: .6; }
@media (pointer: coarse) { .bw-handle { width: 28px; margin: -6px -14px; } .bw-bar { height: 60px; } }
@media (prefers-reduced-motion: reduce) { .bw-seg { transition: none; } }
</style>
