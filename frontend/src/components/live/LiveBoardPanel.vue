<script setup lang="ts">
/**
 * 实时榜容器：读取（useLiveResource）+ 状态行 + 证据统计 + 名录 + 计分说明。
 * 口径（track / metric / source）由父级控制并同步到 URL；本组件只负责读取与展示。
 * 供全站实时总榜（GLOBAL）与基准集页（SUITE）复用。
 */
import { computed, ref } from 'vue';
import { BErrorPlate, BLoadingPlate } from '@/components/bureau';
import { liveBoard, type LiveBoard, type LiveMetric, type LiveScope, type LiveSource, type LiveTrack } from '@/lib/api/liveRankings';
import { useLiveResource } from '@/lib/live-resource';
import { boardSignature, boardUnitSentence } from '@/lib/live-ranking';
import LiveStatusBar from './LiveStatusBar.vue';
import LiveRegister from './LiveRegister.vue';
import LiveMethodNote from './LiveMethodNote.vue';

const props = withDefaults(defineProps<{
  scope: LiveScope;
  scopeId?: string;
  track: LiveTrack;
  metric: LiveMetric;
  source: LiveSource;
  compact?: boolean;
  /** 测试与嵌入时可调整刷新间隔 */
  intervalMs?: number;
}>(), { compact: false, intervalMs: 60_000 });

const holding = ref(false);
const res = useLiveResource<LiveBoard | undefined, { scope: LiveScope; scopeId?: string; track: LiveTrack; metric: LiveMetric; source: LiveSource }>({
  params: () => {
    if (props.scope === 'SUITE' && !props.scopeId) return null;
    return {
      scope: props.scope,
      ...(props.scope === 'SUITE' ? { scopeId: props.scopeId } : {}),
      track: props.track,
      metric: props.metric,
      // RULE_SCORE 不区分对比来源：固定为 ALL，避免切换来源触发无意义的重读
      source: props.metric === 'PREFERENCE' ? props.source : 'ALL',
    };
  },
  fetch: (p, signal) => liveBoard(p, { signal }),
  signature: (b) => boardSignature(b),
  hold: () => holding.value,
  intervalMs: props.intervalMs,
});
const { data: board, previous, pending, status, refreshing, error, backgroundError, lastReadAt, auto } = res;

const query = computed(() => ({ track: props.track, metric: props.metric, source: props.source }));
const rankedCount = computed(() => board.value?.entries?.filter((e) => e.status === 'RANKED' && e.rank != null).length ?? 0);
const candidateCount = computed(() => (board.value?.entries?.length ?? 0) - rankedCount.value);
</script>

<template>
  <section class="live-panel" :aria-busy="status === 'loading'">
    <LiveStatusBar
      :as-of="board?.asOf"
      :last-read-at="lastReadAt"
      :refreshing="refreshing"
      :auto="auto"
      :has-pending="pending !== undefined"
      :background-error="backgroundError"
      :holding="holding"
      @update:auto="auto = $event"
      @refresh="res.refresh({ manual: true })"
      @apply="res.applyPending()"
    />

    <BLoadingPlate v-if="status === 'loading' || status === 'idle'" label="正在读取实时榜单" shape="rows" :count="5" />
    <BErrorPlate v-else-if="status === 'error'" :error="error" title="实时榜单读取失败" not-found-text="没有找到这个榜单。" @retry="res.reload()" />
    <template v-else-if="board">
      <div class="stat-row live-stats">
        <div class="stat-tile"><span class="st-k">自动收录基准</span><span class="st-v">{{ board.qualifiedBenchmarks ?? board.members?.length ?? 0 }}<small v-if="board.availableBenchmarks != null"> / {{ board.availableBenchmarks }} 可用</small></span></div>
        <div class="stat-tile"><span class="st-k">已上榜模型</span><span class="st-v">{{ rankedCount }}</span></div>
        <div class="stat-tile"><span class="st-k">候选</span><span class="st-v">{{ candidateCount }}</span></div>
        <div class="stat-tile"><span class="st-k">已排除基准</span><span class="st-v">{{ board.excludedBenchmarks ?? 0 }}</span></div>
      </div>
      <p class="prov live-rule">{{ boardUnitSentence(board) }}，该基准即自动收录并计入；未测保持空缺，不记零分。</p>
      <p v-if="scope === 'GLOBAL'" class="prov live-rule">按总榜分排序；已测表现经测试覆盖与独立参评证据调整，单项第一不等于总榜满分。</p>
      <LiveRegister :board="board" :previous="previous" :query="query" :compact="compact" :domain-map="scope === 'GLOBAL'" @update:holding="holding = $event" />
      <LiveMethodNote :board="board" />
    </template>
  </section>
</template>

<style scoped>
.live-panel { min-width: 0; display: grid; gap: 14px; }
.live-stats { margin: 4px 0 0; }
.live-stats small { font-size: var(--text-meta); color: var(--ink-3); font-family: var(--mono); font-weight: 400; }
.live-rule { margin: 0; }
</style>
