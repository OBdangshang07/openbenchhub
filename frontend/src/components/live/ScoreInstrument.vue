<script setup lang="ts">
/**
 * 分数仪表：两种口径用两种读法。
 * - PREFERENCE：0–100 刻度尺上的朱砂游标——读的是「相对位次」，不是数量，因此不画填充。
 * - RULE_SCORE：沿用填充计量条（规则得分）。
 * - null：斜线空槽 + 「—」，绝不画成零长度的条。
 */
import { computed } from 'vue';
import BMeter from '@/components/bureau/BMeter.vue';
import { formatScore, scoreLabel } from '@/lib/live-ranking';

const props = withDefaults(defineProps<{
  value: number | null | undefined;
  metric: string | undefined;
  label: string;
  scoreName?: string;
  size?: 'sm' | 'md';
}>(), { size: 'sm' });

const missing = computed(() => props.value == null || !Number.isFinite(props.value));
const pos = computed(() => (missing.value ? 0 : Math.min(100, Math.max(0, props.value as number))));
const text = computed(() => formatScore(props.metric, props.value));
const name = computed(() => props.scoreName ?? scoreLabel(props.metric));
const valueNote = computed(() => props.scoreName === '总榜分' ? '证据调整后的排序指数，非正确率' : '相对位次，非正确率');
</script>

<template>
  <div v-if="metric === 'PREFERENCE'" class="si-scale" :class="[`s-${size}`, { missing }]" role="meter" :aria-label="`${label} ${name}`" aria-valuemin="0" aria-valuemax="100" :aria-valuenow="missing ? undefined : pos" :aria-valuetext="missing ? '无可用分数' : `${text}（${valueNote}）`">
    <span class="si-rule" aria-hidden="true">
      <i v-for="t in [0, 25, 50, 75, 100]" :key="t" class="si-tick" :class="{ mid: t === 50 }" :style="{ left: `${t}%` }"></i>
      <b v-if="!missing" class="si-caret" :style="{ left: `${pos}%` }"></b>
    </span>
  </div>
  <div v-else-if="missing" class="si-empty" :class="`s-${size}`" role="meter" :aria-label="`${label} ${name}`" aria-valuemin="0" aria-valuemax="100" aria-valuetext="无可用分数"><span aria-hidden="true"></span></div>
  <BMeter v-else :value="value" :show-value="false" :size="size" :label="`${label} ${name}`" />
</template>

<style scoped>
.si-scale { position: relative; width: 100%; min-width: 0; padding: 6px 0 4px; }
.si-rule { position: relative; display: block; height: 10px; border-bottom: 1px solid var(--ink-2); }
.si-tick { position: absolute; bottom: 0; width: 1px; height: 4px; background: var(--ink-3); transform: translateX(-.5px); }
.si-tick.mid { height: 7px; }
.si-caret {
  position: absolute; bottom: -1px; width: 0; height: 0; transform: translateX(-6px);
  border-left: 6px solid transparent; border-right: 6px solid transparent; border-bottom: 10px solid var(--seal);
  transition: left var(--dur-slow) var(--ease-ink);
}
.si-caret::after { content: ""; position: absolute; left: -.5px; top: 10px; width: 1px; height: 5px; background: var(--seal); }
.s-md .si-rule { height: 14px; }
.s-md .si-caret { border-left-width: 8px; border-right-width: 8px; border-bottom-width: 13px; transform: translateX(-8px); }
.missing .si-rule, .si-empty span {
  background: repeating-linear-gradient(135deg, transparent 0 4px, var(--hairline) 4px 5px);
}
.si-empty { width: 100%; padding: 6px 0 4px; }
.si-empty span { display: block; height: 8px; border: 1px dashed var(--hairline-dark); }
.si-empty.s-md span { height: 12px; }
@media (prefers-reduced-motion: reduce) { .si-caret { transition: none; } }
</style>
