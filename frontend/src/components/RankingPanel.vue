<script setup lang="ts">
/**
 * 榜单面板：
 * - version 范围并行读取「实时作品偏好榜」与「按基准规则计分」严格榜单；
 *   偏好榜 supported 时默认展示偏好榜，可切回严格榜（原功能保留）；
 *   仅真实 supported=false 才不渲染偏好榜。
 * - 两个口径的错误互相独立：偏好读取失败只影响偏好视图（可重试、可切到严格榜），
 *   严格读取失败只影响严格视图，不互相屏蔽。
 * - suite 范围：实时基准集榜（自动汇总成员中达到样本线的结果，部分覆盖也可上榜），
 *   计分口径 / 成绩出处 / 对比来源与全站实时总榜一致；读取、刷新与竞态由 LiveBoardPanel 负责。
 * - 请求闸防竞态，卸载时失效在途请求；切换基准时重置视图与来源筛选；
 *   加载期间清空旧数据，不闪现旧榜。
 * 控件：成绩来源 / 对比来源 / 榜单口径均为分段选择（radiogroup），切换即时生效。
 */
import { describeError } from '@/lib/errors';
import { computed, onUnmounted, ref, watch } from 'vue';
import { versionRanking, versionPreferences, type PreferenceSource, type Track } from '@/lib/api/rankings';
import type { PreferenceBoard, RankingBoard as Board } from '@/lib/types';
import type { LiveMetric } from '@/lib/api/liveRankings';
import { createRequestGate } from '@/lib/reqseq';
import { METRIC_OPTIONS, SOURCE_OPTIONS, TRACK_OPTIONS } from '@/lib/live-ranking';
import RankingBoard from './RankingBoard.vue';
import PreferenceBoardView from './PreferenceBoard.vue';
import LiveBoardPanel from './live/LiveBoardPanel.vue';
import { BEmptyPlate, BLoadingPlate, BSegmented } from '@/components/bureau';

const props = defineProps<{ id: string; scope: 'version' | 'suite' }>();
const metric = ref<LiveMetric>('PREFERENCE');
const track = ref<Track>('COMMUNITY');
const source = ref<PreferenceSource>('ALL');
const view = ref<'preference' | 'strict'>('preference');
const board = ref<Board>();
const boardError = ref('');
const pref = ref<PreferenceBoard>();
/** pending=未返回；error=请求失败（可重试，不算不支持）；仅真实 supported=false 记 unsupported。 */
const prefStatus = ref<'pending' | 'supported' | 'unsupported' | 'error'>('pending');
const prefError = ref('');
const busy = ref(false);

const gate = createRequestGate();
onUnmounted(() => gate.invalidate());

const message = (e: unknown) => (describeError(e, '加载失败'));

async function load() {
  if (props.scope !== 'version') { gate.invalidate(); busy.value = false; return; }
  const seq = gate.next();
  busy.value = true;
  boardError.value = '';
  prefError.value = '';
  board.value = undefined;
  pref.value = undefined;
  try {
    const [strict, preference] = await Promise.allSettled([
      versionRanking(props.id, track.value),
      versionPreferences(props.id, track.value, source.value),
    ]);
    if (!gate.isCurrent(seq)) return;
    if (strict.status === 'fulfilled') board.value = strict.value;
    else boardError.value = message(strict.reason);
    if (preference.status === 'fulfilled') {
      pref.value = preference.value;
      prefStatus.value = preference.value?.supported ? 'supported' : 'unsupported';
    } else {
      prefStatus.value = 'error';
      prefError.value = message(preference.reason);
    }
  } catch (e) {
    if (gate.isCurrent(seq)) boardError.value = message(e);
  } finally {
    if (gate.isCurrent(seq)) busy.value = false;
  }
}

/* 切换基准/范围：重置偏好视图与来源筛选后再加载（source 变化会触发下方 watcher 统一加载）。 */
watch(
  () => [props.id, props.scope],
  () => {
    prefStatus.value = 'pending';
    view.value = 'preference';
    metric.value = 'PREFERENCE';
    if (source.value !== 'ALL') source.value = 'ALL';
    else void load();
  },
);
watch([track, source], () => void load(), { immediate: true });

/** 口径切换入口：偏好可用或偏好读取失败（允许用户自行切到严格榜）时显示；supported=false / suite 不显示。 */
const showSwitch = computed(
  () => props.scope === 'version' && (prefStatus.value === 'supported' || prefStatus.value === 'error'),
);
/** 对比来源只筛选偏好榜，严格视图下隐藏。 */
const showSourceFilter = computed(() => showSwitch.value && view.value === 'preference');
const showPreference = computed(
  () => props.scope === 'version' && view.value === 'preference' && prefStatus.value !== 'unsupported',
);

const TRACKS = TRACK_OPTIONS as { value: Track; label: string; hint: string }[];
const SOURCES = SOURCE_OPTIONS as { value: PreferenceSource; label: string; hint: string }[];
const VIEWS = [{ value: 'preference' as const, label: '作品偏好榜 · 暂定' }, { value: 'strict' as const, label: '按基准规则计分' }];
</script>

<template>
  <div v-if="scope === 'suite'" class="ranking-panel">
    <div class="ranking-controls">
      <div class="rc-item rc-view">
        <span class="filter-label">计分口径</span>
        <BSegmented v-model="metric" :options="METRIC_OPTIONS" label="计分口径" />
      </div>
      <div class="rc-item">
        <span class="filter-label">成绩出处</span>
        <BSegmented v-model="track" :options="TRACKS" label="成绩出处" size="sm" />
      </div>
      <div v-if="metric === 'PREFERENCE'" class="rc-item">
        <span class="filter-label">对比来源</span>
        <BSegmented v-model="source" :options="SOURCES" label="对比来源" size="sm" />
      </div>
    </div>
    <LiveBoardPanel scope="SUITE" :scope-id="id" :metric="metric" :track="track" :source="source" compact />
  </div>
  <div v-else class="ranking-panel">
    <p class="prov live-context">
      这里是本基准的单项榜。任一模型在这里达到样本线后，本基准会自动计入<RouterLink :to="{ name: 'rankings' }">实时总榜</RouterLink>（管理员排除的除外）；总榜不会改写本页的名次。
    </p>
    <div class="ranking-controls">
      <div v-if="showSwitch" class="rc-item rc-view">
        <span class="filter-label">榜单口径</span>
        <BSegmented v-model="view" :options="VIEWS" label="榜单口径" />
      </div>
      <div class="rc-item">
        <span class="filter-label">成绩来源</span>
        <BSegmented v-model="track" :options="TRACKS" label="成绩来源" size="sm" />
      </div>
      <div v-if="showSourceFilter" class="rc-item">
        <span class="filter-label">对比来源</span>
        <BSegmented v-model="source" :options="SOURCES" label="对比来源" size="sm" />
      </div>
    </div>

    <BLoadingPlate v-if="busy" shape="rows" :count="4" label="正在读取榜单" />
    <Transition v-else name="fade" mode="out-in">
      <div v-if="showPreference" key="pref">
        <BEmptyPlate v-if="prefStatus === 'error'" title="偏好榜暂不可用" tone="error">{{ prefError }}<template #actions><button class="btn" @click="load">重试</button></template></BEmptyPlate>
        <PreferenceBoardView v-else-if="pref" :board="pref" />
      </div>
      <div v-else key="strict">
        <BEmptyPlate v-if="boardError" title="榜单暂不可用" tone="error">{{ boardError }}<template #actions><button class="btn" @click="load">重试</button></template></BEmptyPlate>
        <RankingBoard v-else-if="board" :board="board" />
      </div>
    </Transition>
  </div>
</template>

<style scoped>
.ranking-controls { display: flex; flex-wrap: wrap; align-items: center; gap: 12px 24px; margin: 0 0 18px; padding-bottom: 16px; border-bottom: 1px dashed var(--hairline-dark); }
.rc-item { display: flex; align-items: center; gap: 10px; min-width: 0; max-width: 100%; }
.rc-view { flex-basis: 100%; }
.live-context { margin: 0 0 12px; }
.live-context a { color: var(--seal); margin: 0 2px; }
@media (max-width: 760px) {
  .ranking-controls { flex-direction: column; align-items: stretch; gap: 10px; }
  .rc-item { flex-direction: column; align-items: flex-start; gap: 6px; }
  .rc-item :deep(.b-segmented) { width: 100%; }
  .rc-item :deep(.b-seg) { flex: 1 1 0; }
}
</style>
