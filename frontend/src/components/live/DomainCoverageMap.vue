<script setup lang="ts">
/**
 * 领域覆盖图：七个领域各一格，显示收录基准数与有领域分的模型数。
 * 无收录基准的领域明确写「未收录」，不画成零。
 * 点选一个领域 = 只看在该领域有领域分的模型；名次保持总榜名次，不重新编号。
 */
import { computed } from 'vue';
import type { LiveBoard } from '@/lib/api/liveRankings';
import type { DomainKey } from '@/lib/labels';
import { domainCoverage } from '@/lib/live-ranking';

const props = defineProps<{ board: LiveBoard; modelValue: DomainKey | null }>();
const emit = defineEmits<{ (e: 'update:modelValue', v: DomainKey | null): void }>();
const cells = computed(() => domainCoverage(props.board));
const max = computed(() => Math.max(1, ...cells.value.map((c) => c.benchmarks)));

function pick(key: DomainKey, usable: boolean) {
  if (!usable) return;
  emit('update:modelValue', props.modelValue === key ? null : key);
}
</script>

<template>
  <div class="dmap" role="group" aria-label="按领域筛选（名次不重新编号）">
    <button
      v-for="c in cells"
      :key="c.category"
      type="button"
      class="dcell"
      :class="{ off: c.benchmarks === 0, on: modelValue === c.category }"
      :aria-pressed="modelValue === c.category"
      :aria-disabled="c.benchmarks === 0 || undefined"
      :aria-label="c.benchmarks === 0 ? `${c.label}：未收录基准` : `${c.label}：收录 ${c.benchmarks} 项基准，${c.scoredRows} 个模型有领域分${modelValue === c.category ? '，已筛选' : ''}`"
      @click="pick(c.category, c.benchmarks > 0)"
    >
      <span class="dc-name">{{ c.label }}</span>
      <span class="dc-bar" aria-hidden="true"><i v-for="n in c.benchmarks" :key="n" :style="{ width: `${100 / max}%` }"></i></span>
      <span class="dc-meta">
        <template v-if="c.benchmarks">{{ c.benchmarks }} 项基准 · {{ c.scoredRows }} 个模型</template>
        <template v-else>未收录</template>
      </span>
    </button>
  </div>
</template>

<style scoped>
.dmap { display: grid; grid-template-columns: repeat(7, minmax(0, 1fr)); border: 1px solid var(--hairline-dark); }
.dcell {
  display: grid; gap: 6px; align-content: start; text-align: left; padding: 10px 12px; min-height: 76px; min-width: 0;
  background: var(--card); border: 0; border-right: 1px solid var(--hairline); cursor: pointer; color: var(--ink);
  font: inherit; transition: background var(--dur-fast);
}
.dcell:last-child { border-right: 0; }
.dcell:hover:not(.off) { background: var(--hover-wash); }
.dcell:focus-visible { outline: 2px solid var(--seal); outline-offset: -2px; }
.dcell.on { background: var(--ink); color: var(--paper); }
.dcell.on .dc-meta { color: var(--paper-2); }
.dcell.on .dc-bar i { background: var(--seal); }
.dcell.off { cursor: default; background: repeating-linear-gradient(135deg, var(--card) 0 6px, var(--paper-2) 6px 7px); color: var(--ink-3); }
.dc-name { font-size: var(--text-small); font-weight: 600; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.dc-bar { display: flex; gap: 2px; height: 6px; }
.dc-bar i { display: block; height: 100%; background: var(--ink); max-width: 18px; }
.dc-meta { font-family: var(--mono); font-size: 12px; color: var(--ink-3); }
@media (max-width: 1100px) {
  .dmap { grid-template-columns: repeat(4, minmax(0, 1fr)); }
  .dcell { border-bottom: 1px solid var(--hairline); }
}
@media (max-width: 760px) {
  .dmap { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .dcell { min-height: 64px; }
}
</style>
