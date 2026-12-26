<script setup lang="ts">
/**
 * 全站排行榜。
 * - 默认：实时总榜（自动收录达到样本线的基准，部分覆盖也可上榜）。
 * - ?view=history 或 ?snapshot=<id>：历史批次存档，按原样展示，明确标注非实时。
 * 实时口径写入 URL（?metric= &track= &source=，默认值省略），使用 replace 不污染历史记录。
 */
import { computed } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import RankingSwitch from '@/components/RankingSwitch.vue';
import RankingArchive from '@/components/RankingArchive.vue';
import LiveBoardPanel from '@/components/live/LiveBoardPanel.vue';
import { BPage, BPageHeader, BSegmented } from '@/components/bureau';
import type { LiveMetric, LiveSource, LiveTrack } from '@/lib/api/liveRankings';
import { METRIC_OPTIONS, SOURCE_OPTIONS, TRACK_OPTIONS, isMetric, isSource, isTrack } from '@/lib/live-ranking';

const route = useRoute();
const router = useRouter();

const historical = computed(() => route.query.view === 'history' || typeof route.query.snapshot === 'string');

function setQuery(key: string, value: string, fallback: string) {
  void router.replace({ query: { ...route.query, [key]: value === fallback ? undefined : value } });
}
const metric = computed<LiveMetric>({
  get: () => (isMetric(route.query.metric) ? route.query.metric : 'PREFERENCE'),
  set: (v) => setQuery('metric', v, 'PREFERENCE'),
});
const track = computed<LiveTrack>({
  get: () => (isTrack(route.query.track) ? route.query.track : 'COMMUNITY'),
  set: (v) => setQuery('track', v, 'COMMUNITY'),
});
const source = computed<LiveSource>({
  get: () => (isSource(route.query.source) ? route.query.source : 'ALL'),
  set: (v) => setQuery('source', v, 'ALL'),
});
const metricHint = computed(() => METRIC_OPTIONS.find((m) => m.value === metric.value)?.hint ?? '');

/** 视图切换时只保留对应视图有意义的参数。 */
const liveTo = computed(() => ({ name: 'rankings', query: { track: route.query.track } }));
const historyTo = computed(() => ({ name: 'rankings', query: { view: 'history', track: route.query.track } }));
</script>

<template>
  <BPage>
    <BPageHeader
      eyebrow="排行榜 · LEADERBOARD"
      title="全站模型排行榜"
      lede="一项基准达标即可上榜；总榜根据已测表现、测试覆盖与独立参评证据计算分数，单项第一不等于总榜满分。未测保持空缺，不记零分。"
    >
      <template #actions>
        <RouterLink class="btn" to="/suites">浏览基准集榜</RouterLink>
        <RouterLink class="btn" to="/new/suite">创建基准集</RouterLink>
      </template>
    </BPageHeader>

    <RankingSwitch active="global" />

    <nav class="view-tabs" aria-label="榜单视图">
      <RouterLink :to="liveTo" class="vt" :class="{ on: !historical }" :aria-current="!historical ? 'page' : undefined">实时总榜</RouterLink>
      <RouterLink :to="historyTo" class="vt" :class="{ on: historical }" :aria-current="historical ? 'page' : undefined">历史批次</RouterLink>
    </nav>

    <RankingArchive v-if="historical" />
    <template v-else>
      <div class="live-controls">
        <div class="lc-item">
          <span class="filter-label">计分口径</span>
          <BSegmented v-model="metric" :options="METRIC_OPTIONS" label="计分口径" />
        </div>
        <div class="lc-item">
          <span class="filter-label">成绩出处</span>
          <BSegmented v-model="track" :options="TRACK_OPTIONS" label="成绩出处" />
        </div>
        <div v-if="metric === 'PREFERENCE'" class="lc-item">
          <span class="filter-label">对比来源</span>
          <BSegmented v-model="source" :options="SOURCE_OPTIONS" label="对比来源" size="sm" />
        </div>
        <p class="prov lc-hint">{{ metricHint }}<template v-if="metric === 'PREFERENCE'">。对比来源只筛选计入哪些评判，与成绩出处无关。</template></p>
      </div>

      <LiveBoardPanel scope="GLOBAL" :metric="metric" :track="track" :source="source" />
    </template>
  </BPage>
</template>

<style scoped>
.view-tabs { display: flex; gap: 0; margin: 4px 0 18px; border-bottom: 1px solid var(--ink); }
.vt { padding: 10px 18px; font-family: var(--serif); font-size: var(--text-emphasis); color: var(--ink-3); text-decoration: none; border: 1px solid transparent; border-bottom: 0; margin-bottom: -1px; min-height: 44px; display: inline-flex; align-items: center; }
.vt:hover { color: var(--ink); }
.vt.on { color: var(--ink); font-weight: 700; background: var(--paper); border-color: var(--ink); border-bottom: 1px solid var(--paper); }
.vt:focus-visible { outline: 2px solid var(--seal); outline-offset: -2px; }
.live-controls { display: flex; flex-wrap: wrap; gap: 12px 28px; align-items: center; margin-bottom: 14px; }
.lc-item { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; min-width: 0; }
.lc-hint { flex-basis: 100%; margin: 0; }
@media (max-width: 760px) {
  .vt { flex: 1 1 0; justify-content: center; padding: 10px 8px; }
  .lc-item { width: 100%; }
  .lc-item :deep(.b-segmented) { width: 100%; }
  .lc-item :deep(.b-seg) { flex: 1 1 0; }
}
</style>
