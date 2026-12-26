<script setup lang="ts">
/**
 * 模型档案中的「实时总榜位置」：同一口径下，该模型在实时总榜的名次、覆盖条带、领域分与各基准依据。
 * 数据来自 GET /model-identities/{id}/live-ranking；名次是全站总榜中的名次，不是只在本模型内重排。
 * 规则计分下不同运行配置分行列出；作品偏好下推理强度不拆分模型。
 */
import { computed } from 'vue';
import { BEmptyPlate, BErrorPlate, BLoadingPlate, BSegmented } from '@/components/bureau';
import { modelLiveRanking, type LiveBoard, type LiveMetric, type LiveSource, type LiveTrack } from '@/lib/api/liveRankings';
import { useLiveResource } from '@/lib/live-resource';
import { METRIC_OPTIONS, SOURCE_OPTIONS, TRACK_OPTIONS, boardSignature, boardUnitSentence } from '@/lib/live-ranking';
import LiveStatusBar from './LiveStatusBar.vue';
import LiveInspector from './LiveInspector.vue';

const props = defineProps<{ modelId: string; track: LiveTrack; metric: LiveMetric; source: LiveSource }>();
const emit = defineEmits<{ (e: 'update:metric', v: LiveMetric): void; (e: 'update:source', v: LiveSource): void; (e: 'update:track', v: LiveTrack): void }>();

const res = useLiveResource<LiveBoard | undefined, { id: string; track: LiveTrack; metric: LiveMetric; source: LiveSource }>({
  params: () => (props.modelId ? { id: props.modelId, track: props.track, metric: props.metric, source: props.metric === 'PREFERENCE' ? props.source : 'ALL' } : null),
  fetch: ({ id, ...q }, signal) => modelLiveRanking(id, q, { signal }),
  signature: (b) => boardSignature(b),
  // 档案页没有可展开的行，阅读不会被替换打断；保持静默替换
  hold: () => false,
});
const { data: board, status, refreshing, error, backgroundError, lastReadAt, auto, pending } = res;
const rows = computed(() => board.value?.entries ?? []);
const query = computed(() => ({ track: props.track, metric: props.metric, source: props.source }));
</script>

<template>
  <section class="live-standing" aria-labelledby="live-title">
    <div class="live-bar">
      <h2 id="live-title" class="section-title">实时总榜位置</h2>
      <BSegmented :model-value="metric" :options="METRIC_OPTIONS" label="计分口径" size="sm" @update:model-value="emit('update:metric', $event)" />
      <BSegmented :model-value="track" :options="TRACK_OPTIONS" label="成绩出处" size="sm" @update:model-value="emit('update:track', $event)" />
      <BSegmented v-if="metric === 'PREFERENCE'" :model-value="source" :options="SOURCE_OPTIONS" label="对比来源" size="sm" @update:model-value="emit('update:source', $event)" />
    </div>
    <LiveStatusBar
      :as-of="board?.asOf"
      :last-read-at="lastReadAt"
      :refreshing="refreshing"
      :auto="auto"
      :has-pending="pending !== undefined"
      :background-error="backgroundError"
      @update:auto="auto = $event"
      @refresh="res.refresh({ manual: true })"
      @apply="res.applyPending()"
    />
    <BLoadingPlate v-if="status === 'loading' || status === 'idle'" shape="block" label="正在读取实时总榜位置" />
    <BErrorPlate v-else-if="status === 'error'" :error="error" title="实时总榜位置读取失败" not-found-text="模型身份不存在或不可公开访问。" @retry="res.reload()" />
    <template v-else-if="board">
      <BEmptyPlate v-if="!rows.length" title="尚未进入实时总榜">
        该模型在当前口径下还没有可计入的结果。{{ boardUnitSentence(board) }}，即自动上榜；各基准的已有作品与投票见下方明细。
      </BEmptyPlate>
      <template v-else>
        <p class="prov live-note">{{ boardUnitSentence(board) }}。名次为全站实时总榜中的位置；未测领域保持空缺。</p>
        <div class="live-rows">
          <LiveInspector v-for="(row, i) in rows" :key="row.key || i" :board="board" :row="row" :query="query" :closable="false" :heading-level="3" :profile-link="false" />
        </div>
      </template>
      <p class="prov"><RouterLink :to="{ name: 'rankings', query: { metric: metric === 'PREFERENCE' ? undefined : metric, track: track === 'COMMUNITY' ? undefined : track, source: metric === 'PREFERENCE' && source !== 'ALL' ? source : undefined } }">在实时总榜中查看 →</RouterLink></p>
    </template>
  </section>
</template>

<style scoped>
.live-standing { display: grid; gap: 12px; margin-top: 36px; min-width: 0; }
.live-bar { display: flex; flex-wrap: wrap; align-items: center; gap: 10px 18px; }
.live-bar .section-title { margin: 0; }
.live-note { margin: 0; }
.live-rows { display: grid; gap: 16px; }
.live-standing a { color: var(--seal); }
@media (max-width: 760px) {
  .live-bar :deep(.b-segmented) { width: 100%; }
  .live-bar :deep(.b-seg) { flex: 1 1 0; }
}
</style>
