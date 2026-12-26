<script setup lang="ts">
/**
 * 历史批次（存档）：管理员此前发布的固定总榜批次，按原样展示，不重新解释为实时数据。
 * 批次以 ?snapshot= 记录（可分享）；成绩出处以 ?track= 记录；更早批次分页追加读取。
 */
import { describeError } from '@/lib/errors';
import { computed, onUnmounted, ref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { ChevronDown } from 'lucide-vue-next';
import { globalRanking, globalRankingDiagnostics, rankingSnapshots, type Track } from '@/lib/api/rankings';
import { createRequestGate } from '@/lib/reqseq';
import type { RankingGlobal, RankingSnapshot, RankingDiagnostics } from '@/lib/types';
import RankingEligibility from '@/components/RankingEligibility.vue';
import RankingBoard from '@/components/RankingBoard.vue';
import { BEmptyPlate, BLoadingPlate, BMenu, BMenuItem, BSegmented } from '@/components/bureau';
import { TRACK_OPTIONS, isTrack } from '@/lib/live-ranking';
import { formatDateTime } from '@/lib/format';

const route = useRoute();
const router = useRouter();
const track = computed<Track>({
  get: () => (isTrack(route.query.track) ? route.query.track : 'COMMUNITY'),
  set: (v) => { void router.replace({ query: { ...route.query, track: v === 'COMMUNITY' ? undefined : v } }); },
});
const data = ref<RankingGlobal>();
const diagnostics = ref<RankingDiagnostics>();
const diagnosticsError = ref('');
const history = ref<RankingSnapshot[]>([]);
const error = ref('');
const busy = ref(false);
const historyPage = ref(0);
const historyMore = ref(false);
const historyBusy = ref(false);
const historyError = ref('');
const gate = createRequestGate();
const historyGate = createRequestGate();
onUnmounted(() => { gate.invalidate(); historyGate.invalidate(); });

async function loadHistory() {
  const seq = historyGate.next();
  historyBusy.value = true;
  historyError.value = '';
  try {
    const res = await rankingSnapshots(historyPage.value);
    if (!historyGate.isCurrent(seq)) return;
    history.value.push(...res?.items ?? []);
    historyMore.value = historyPage.value + 1 < (res?.totalPages ?? 0);
  } catch (e) {
    if (!historyGate.isCurrent(seq)) return;
    historyError.value = describeError(e, '批次列表加载失败');
  } finally {
    if (historyGate.isCurrent(seq)) historyBusy.value = false;
  }
}
async function moreHistory() { historyPage.value++; await loadHistory(); }

const snapshotId = computed(() => (typeof route.query.snapshot === 'string' ? route.query.snapshot : ''));

async function load() {
  const seq = gate.next();
  error.value = '';
  busy.value = true;
  data.value = undefined;
  diagnostics.value = undefined;
  diagnosticsError.value = '';
  try {
    const res = await globalRanking(track.value, snapshotId.value || undefined);
    if (!gate.isCurrent(seq)) return;
    data.value = res;
    // 诊断固定到返回的批次，即使期间管理员发布了新批次。
    try {
      const counts = await globalRankingDiagnostics(track.value, res?.snapshot?.id ?? undefined);
      if (gate.isCurrent(seq)) diagnostics.value = counts;
    } catch (e) {
      if (gate.isCurrent(seq)) diagnosticsError.value = describeError(e, '收录进度加载失败');
    }
  } catch (e) {
    if (!gate.isCurrent(seq)) return;
    error.value = describeError(e, '历史批次加载失败');
  } finally {
    if (gate.isCurrent(seq)) busy.value = false;
  }
}
watch(() => [track.value, snapshotId.value], load, { immediate: true });
void loadHistory();

const snapshotLabel = computed(() => {
  if (!snapshotId.value) return '最近发布的批次';
  const s = history.value.find((h) => h.id === snapshotId.value);
  return s ? `${s.title}${s.valid ? '' : '（已停止展示）'}` : '指定批次';
});
function pickSnapshot(id: string): void {
  void router.push({ query: { ...route.query, view: id ? undefined : 'history', snapshot: id || undefined } });
}
</script>

<template>
  <section class="archive" aria-label="历史批次">
    <p class="notice archive-banner">
      <span class="stamp sealed">历史批次</span>
      这是管理员此前发布的固定批次，按发布时的基准池与成绩原样保存，不随新投票或新作品变化，也不是实时排名。
      <RouterLink :to="{ name: 'rankings' }" class="linkish">返回实时总榜</RouterLink>
    </p>

    <div class="board-controls">
      <div class="bc-item">
        <span class="filter-label">成绩出处</span>
        <BSegmented v-model="track" :options="TRACK_OPTIONS" label="成绩出处" :disabled="busy" />
      </div>
      <div class="bc-item">
        <span class="filter-label">批次</span>
        <BMenu button-class="btn snapshot-btn" width="320px" :label="`历史批次：${snapshotLabel}`">
          <template #button><span class="sb-text">{{ snapshotLabel }}</span><ChevronDown :size="14" aria-hidden="true" /></template>
          <BMenuItem :checked="!snapshotId" hint="最近一次发布的固定批次" @select="pickSnapshot('')">最近发布的批次</BMenuItem>
          <BMenuItem
            v-for="s in history"
            :key="s.id"
            :checked="s.id === snapshotId"
            :hint="`${formatDateTime(s.createdAt)}${s.valid ? '' : ' · 已停止展示'}`"
            @select="pickSnapshot(s.id ?? '')"
          >{{ s.title }}</BMenuItem>
        </BMenu>
        <button v-if="historyMore" type="button" class="btn sm" :disabled="historyBusy" @click="moreHistory">加载更早批次</button>
        <span v-if="historyError" class="prov" role="status">{{ historyError }}</span>
      </div>
    </div>

    <BLoadingPlate v-if="busy" shape="rows" :count="5" label="正在读取历史批次" />
    <BEmptyPlate v-else-if="error" title="加载失败" tone="error">{{ error }}<template #actions><button class="btn" @click="load">重试</button></template></BEmptyPlate>
    <template v-else-if="data">
      <BEmptyPlate v-if="!data.snapshot" title="还没有发布过历史批次">
        总榜现已改为实时自动汇总；历史批次只保存过去手动发布的固定快照。
        <template #actions><RouterLink class="btn seal" :to="{ name: 'rankings' }">查看实时总榜</RouterLink></template>
      </BEmptyPlate>
      <template v-else>
        <p class="snapshot-line"><span class="stamp sealed">固定批次</span>{{ data.snapshot.title }} · 发布于 {{ formatDateTime(data.snapshot.createdAt) }}</p>
        <RankingEligibility v-if="diagnostics" :data="diagnostics" />
        <p v-else-if="diagnosticsError" class="notice" role="status">{{ diagnosticsError }}<button type="button" class="btn sm" @click="load">重试</button></p>
        <RankingBoard v-if="data.board" :board="data.board" />
      </template>
    </template>
  </section>
</template>

<style scoped>
.archive-banner { display: flex; flex-wrap: wrap; align-items: center; gap: 8px 12px; margin-bottom: 18px; }
.linkish { color: var(--seal); text-decoration: underline; }
.board-controls { display: flex; flex-wrap: wrap; gap: 14px 32px; align-items: center; margin-bottom: 22px; }
.bc-item { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; min-width: 0; }
:deep(.snapshot-btn) { max-width: 360px; }
.sb-text { overflow: hidden; text-overflow: ellipsis; }
.snapshot-line { display: flex; flex-wrap: wrap; align-items: center; gap: 10px; font-family: var(--mono); font-size: var(--text-meta); color: var(--ink-3); margin-bottom: 14px; }
@media (max-width: 760px) {
  .bc-item { width: 100%; }
  .bc-item :deep(.b-segmented) { width: 100%; }
  .bc-item :deep(.b-seg) { flex: 1 1 0; }
}
</style>
