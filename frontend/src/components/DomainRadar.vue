<script setup lang="ts">
/**
 * 六维能力雷达（原生 SVG，宣纸/墨色/朱砂）。
 *
 * 轴序固定为 FRONTEND / BACKEND / MATH / ALGORITHM / RESEARCH / WRITING。
 * 空值不是 0：缺测轴不取点、不按零画闭合填充；仅当六轴齐全时才画完整闭合多边形，
 * 部分覆盖时只把已测轴按轴序连成开放折线（无填充），并逐轴标注实测值或「—」。
 */
import { computed } from 'vue';
import { DOMAIN_META, type DomainKey } from '@/lib/labels';

interface DomainReading {
  category?: string;
  score?: number | null;
  covered?: number;
  total?: number;
}

const props = defineProps<{ domains?: DomainReading[] | null }>();

const AXES = computed<DomainKey[]>(() => props.domains?.some(d => d.category==='MULTIMODAL') ? ['FRONTEND','BACKEND','MATH','ALGORITHM','RESEARCH','WRITING','MULTIMODAL'] : ['FRONTEND','BACKEND','MATH','ALGORITHM','RESEARCH','WRITING']);

const SIZE = 320;
const C = SIZE / 2;
const R = 104;
const LABEL_R = 132;

const angle = (i: number) => (-90 + i * 360 / AXES.value.length) * (Math.PI / 180);
const point = (i: number, r: number) => ({ x: C + r * Math.cos(angle(i)), y: C + r * Math.sin(angle(i)) });
const str = (p: { x: number; y: number }) => `${p.x.toFixed(1)},${p.y.toFixed(1)}`;

const ringPoints = (ratio: number) => AXES.value.map((_, i) => str(point(i, R * ratio))).join(' ');
const rings = [0.2, 0.4, 0.6, 0.8, 1];

interface AxisView {
  key: DomainKey;
  label: string;
  score: number | null;
  vertex: { x: number; y: number };
  labelPos: { x: number; y: number };
  anchor: 'start' | 'middle' | 'end';
}

const axes = computed<AxisView[]>(() =>
  AXES.value.map((key, i) => {
    const reading = props.domains?.find((d) => d.category === key);
    const raw = reading?.score;
    const score = typeof raw === 'number' && Number.isFinite(raw) ? Math.min(100, Math.max(0, raw)) : null;
    const lp = point(i, LABEL_R);
    const cos = Math.cos(angle(i));
    return {
      key,
      label: DOMAIN_META[key].bureau,
      score,
      vertex: point(i, R),
      labelPos: lp,
      anchor: Math.abs(cos) < 0.3 ? 'middle' : cos > 0 ? 'start' : 'end',
    };
  }),
);

const present = computed(() => axes.value.filter((a) => a.score !== null));
const complete = computed(() => present.value.length === AXES.value.length);
/** 已测轴按轴序连线；缺测轴跳过，绝不按 0 处理。 */
const trace = computed(() =>
  axes.value
    .filter((a) => a.score !== null)
    .map((a) => str(point(AXES.value.indexOf(a.key), (a.score! / 100) * R))),
);
const polygonPoints = computed(() => trace.value.join(' '));
const dots = computed(() =>
  axes.value
    .filter((a) => a.score !== null)
    .map((a) => ({ key: a.key, ...point(AXES.value.indexOf(a.key), (a.score! / 100) * R), score: a.score! })),
);
const fmt = (v: number | null) => (v === null ? '—' : v.toFixed(2));
const ariaLabel = computed(
  () =>
    '模型能力雷达：' +
    axes.value.map((a) => `${a.label} ${a.score === null ? '未测' : a.score.toFixed(2)}`).join('，'),
);
</script>

<template>
  <svg
    :viewBox="`0 0 ${SIZE} ${SIZE}`"
    class="radar"
    role="img"
    :aria-label="ariaLabel"
  >
    <!-- 刻度环与轴线 -->
    <polygon
      v-for="r in rings"
      :key="r"
      :points="ringPoints(r)"
      class="ring"
      :class="{ outer: r === 1 }"
    />
    <line
      v-for="a in axes"
      :key="a.key"
      :x1="C"
      :y1="C"
      :x2="a.vertex.x"
      :y2="a.vertex.y"
      class="axis"
    />

    <!-- 数据：六轴齐全才闭合填充，否则开放折线 -->
    <polygon v-if="complete" :points="polygonPoints" class="shape" />
    <polyline v-else-if="trace.length >= 2" :points="polygonPoints" class="trace" />
    <circle v-for="d in dots" :key="d.key" :cx="d.x" :cy="d.y" r="3.4" class="dot">
      <title>{{ d.score.toFixed(2) }}</title>
    </circle>

    <!-- 轴标签：名称 + 实测值（缺测「—」） -->
    <g v-for="a in axes" :key="`label-${a.key}`" class="axis-label">
      <text :x="a.labelPos.x" :y="a.labelPos.y" :text-anchor="a.anchor" class="name">{{ a.label }}</text>
      <text
        :x="a.labelPos.x"
        :y="a.labelPos.y + 16"
        :text-anchor="a.anchor"
        class="value"
        :class="{ missing: a.score === null }"
      >{{ fmt(a.score) }}</text>
    </g>
  </svg>
</template>

<style scoped>
.radar { display: block; width: 100%; height: auto; max-width: 360px; margin: 0 auto; }
.ring { fill: none; stroke: var(--hairline); stroke-width: 1; }
.ring.outer { stroke: var(--hairline-dark); }
.axis { stroke: var(--hairline); stroke-width: 1; }
.shape { fill: var(--seal-tint); stroke: var(--seal); stroke-width: 1.6; }
.trace { fill: none; stroke: var(--seal); stroke-width: 1.6; stroke-dasharray: 5 3; }
.dot { fill: var(--seal); }
.axis-label .name { font-family: var(--sans); font-size: 13px; fill: var(--ink-2); }
.axis-label .value { font-family: var(--mono); font-size: 12px; fill: var(--seal); }
.axis-label .value.missing { fill: var(--ink-3); }
</style>
