<script setup lang="ts">
/**
 * 作品对比：/versions/:id/compare?ids=a,b,c —— 同一版本下 2–4 份已发布作品并排阅读。
 * 全部取公开接口（GET /versions/{id}、/submissions/{id}、/submissions/{id}/evaluations），
 * 仅呈现作品详情页已公开的信息；单个作品加载失败只影响对应列。
 * 同步滚动：按各文本栏的滚动比例联动；iframe 跨域不参与。
 * 若 URL 中的 ids 覆盖对比篮（obh:compareBasket）内容，打开本页即清空对比篮。
 */
import { computed, onUnmounted, ref, watch } from 'vue';
import { useRoute } from 'vue-router';
import { useEventListener } from '@vueuse/core';
import { ApiError } from '@/lib/client';
import { createRequestGate } from '@/lib/reqseq';
import { getSubmission } from '@/lib/api/submissions';
import { getVersion } from '@/lib/api/versions';
import { listEvaluations } from '@/lib/api/evaluations';
import type { BlindArtifact, EvaluationView, SubmissionView, VersionView } from '@/lib/types';
import { reading, statusStamp } from '@/lib/labels';
import { callno } from '@/lib/format';
import { clearCompareBasket, readCompareBasket } from '@/lib/compare-basket';
import { BEmptyPlate, BErrorPlate, BLoadingPlate, BMeter, BPage, BPageHeader, BStamp, BSubmissionPane, BSwitch } from '@/components/bureau';
import { methodLabel } from './submission/details';

const route = useRoute();

const versionId = computed(() => String(route.params.id ?? ''));
const ids = computed<string[]>(() => {
  const raw = route.query.ids;
  const text = Array.isArray(raw) ? raw.join(',') : String(raw ?? '');
  const list = text.split(',').map((s) => s.trim()).filter(Boolean);
  return [...new Set(list)].slice(0, 4);
});
const idsValid = computed(() => ids.value.length >= 2);

interface Column {
  id: string;
  submission: SubmissionView | null;
  error: ApiError | null;
  /** null = 评测读取失败（省略分数块）；[] = 尚无评测 */
  evaluations: EvaluationView[] | null;
}

const version = ref<VersionView | null>(null);
const columns = ref<Column[]>([]);
const loading = ref(true);
const error = ref<ApiError | null>(null);
const gate = createRequestGate();
onUnmounted(() => gate.invalidate());

async function load(): Promise<void> {
  const seq = gate.next();
  loading.value = true;
  error.value = null;
  version.value = null;
  columns.value = ids.value.map((id) => ({ id, submission: null, error: null, evaluations: null }));

  // 版本信息用于页头与返回链接；ids 无效时也照常读取，便于指路回基准页。
  try {
    const v = await getVersion(versionId.value);
    if (!gate.isCurrent(seq)) return;
    version.value = v ?? null;
  } catch (e) {
    if (!gate.isCurrent(seq)) return;
    error.value = e instanceof ApiError ? e : new ApiError(0, 'NETWORK', '暂时无法连接服务，请稍后重试。');
    loading.value = false;
    return;
  }

  if (!idsValid.value) {
    loading.value = false;
    return;
  }

  // 对比篮使命完成即清空（仅当本页 ids 覆盖篮内全部选择）。
  const basket = readCompareBasket();
  if (basket.length && basket.every((b) => b.versionId === versionId.value && ids.value.includes(b.id))) {
    clearCompareBasket();
  }

  // 各列并行加载、互不影响；评测失败仅省略该列分数块。
  await Promise.all(ids.value.map(async (id, i) => {
    const col = columns.value[i];
    if (!col) return;
    try {
      const sub = await getSubmission(id);
      if (!gate.isCurrent(seq)) return;
      if (!sub) throw new ApiError(404, 'MISSING', '内容不存在');
      col.submission = sub;
      try {
        const ev = await listEvaluations(id);
        if (!gate.isCurrent(seq)) return;
        col.evaluations = ev ?? [];
      } catch {
        if (!gate.isCurrent(seq)) return;
        col.evaluations = null;
      }
    } catch (e) {
      if (!gate.isCurrent(seq)) return;
      col.error = e instanceof ApiError ? e : new ApiError(0, 'NETWORK', '暂时无法连接服务，请稍后重试。');
    }
  }));
  if (gate.isCurrent(seq)) loading.value = false;
}

watch([versionId, ids], () => void load(), { immediate: true });

const instructions = computed(() => version.value?.spec?.evaluation.instructions ?? '');
const crumbs = computed(() => [
  { label: '基准库', to: { name: 'explore' } },
  ...(version.value?.slug ? [{ label: `${callno(version.value.slug)} · v${version.value.number}`, to: { name: 'benchmark-version', params: { slug: version.value.slug, number: version.value.number } } }] : []),
  { label: '作品对比' },
]);

function artifactOf(sub: SubmissionView): BlindArtifact {
  return {
    textContent: sub.textContent ?? null,
    previewUrl: sub.previewUrl ?? null,
    downloadableFileOnly: !sub.textContent && !sub.previewUrl && !!sub.asset,
  };
}

const currentEvals = (list: EvaluationView[] | null) => (list ?? []).filter((e) => e.current);

/** 全屏标题/可访问名称用的列标签：公开页可用模型名，缺省按列序。 */
function columnLabel(col: Column, i: number): string {
  return col.submission?.run?.model || `第 ${i + 1} 列作品`;
}

/* ---- 同步滚动（文本栏按比例联动；防回环用 syncing 标志） ---- */
const syncScroll = ref(true);
interface PaneExpose { scroller: HTMLElement | null }
const paneRefs = ref<(PaneExpose | null)[]>([]);
function setPaneRef(el: unknown, i: number): void {
  paneRefs.value[i] = (el as PaneExpose | null) ?? null;
}
const paneScrollers = computed<HTMLElement[]>(
  () => paneRefs.value.map((p) => p?.scroller ?? null).filter((el): el is HTMLElement => !!el),
);

let syncing = false;
function syncFrom(source: HTMLElement): void {
  if (!syncScroll.value || syncing) return;
  const max = source.scrollHeight - source.clientHeight;
  const ratio = max > 0 ? source.scrollTop / max : 0;
  syncing = true;
  for (const el of paneScrollers.value) {
    if (el === source) continue;
    el.scrollTop = Math.round(ratio * Math.max(0, el.scrollHeight - el.clientHeight));
  }
  requestAnimationFrame(() => { syncing = false; });
}

useEventListener(
  paneScrollers,
  'scroll',
  (e: Event) => { if (e.target instanceof HTMLElement) syncFrom(e.target); },
  { passive: true },
);
</script>

<template>
  <BPage>
    <BPageHeader :crumbs="crumbs" eyebrow="作品对比 · SIDE BY SIDE" lede="同一版本下的已发布作品并排陈列，仅呈现公开页面可见的信息。">
      <template #title>作品<em>对比</em><span v-if="version" class="title-sub">{{ version.spec?.title }} · v{{ version.number }}</span></template>
      <template v-if="instructions" #meta><span>评审须知：{{ instructions }}</span></template>
    </BPageHeader>

    <div class="compare-toolbar">
      <span class="result-count">对比作品 <b>{{ ids.length }}</b> / 4</span>
      <BSwitch v-model="syncScroll" label="同步滚动" hint="文本栏按比例联动；网页预览不参与" />
      <RouterLink v-if="version?.slug" class="btn sm" :to="{ name: 'benchmark-version', params: { slug: version.slug, number: version.number }, query: { tab: 'subs' } }">更换作品</RouterLink>
    </div>

    <BLoadingPlate v-if="loading && !error" shape="cards" :count="2" label="调取作品中" />

    <BErrorPlate v-else-if="error" :error="error" @retry="load" />

    <BEmptyPlate v-else-if="!idsValid" title="如何开始对比">
      请在基准版本的作品列表勾选 2–4 份作品，或在作品详情页点「加入对比」。
      <template #actions>
        <RouterLink v-if="version?.slug" class="btn seal" :to="{ name: 'benchmark-version', params: { slug: version.slug, number: version.number } }">回到基准选择作品</RouterLink>
        <RouterLink v-else class="btn" :to="{ name: 'explore' }">前往基准库</RouterLink>
      </template>
    </BEmptyPlate>

    <div v-else class="compare-grid" :style="{ '--compare-cols': String(ids.length) }">
      <div v-for="(col, i) in columns" :key="col.id" class="compare-col">
        <BLoadingPlate v-if="!col.submission && !col.error" shape="lines" :count="4" label="加载中" />

        <BErrorPlate v-else-if="col.error" :error="col.error" title="此列加载失败" retry-label="重新加载" @retry="load" />

        <template v-else-if="col.submission">
          <BSubmissionPane :ref="(el) => setPaneRef(el, i)" :artifact="artifactOf(col.submission)" :image-asset-id="col.submission.asset?.imageSet ? col.submission.asset.id : undefined" image-originals fullscreen-enabled :side-label="columnLabel(col, i)">
            <template #header>
              <div class="compare-head">
                <b class="serif compare-model">{{ col.submission.run?.model ?? '—' }}</b>
                <BStamp :variant="statusStamp(col.submission.status).variant" :text="statusStamp(col.submission.status).text" />
              </div>
              <p class="prov">
                提供者 {{ col.submission.run?.provider ?? '—' }} · Harness {{ col.submission.run?.harness ?? '—' }} {{ col.submission.run?.harnessVersion ?? '' }}
              </p>
              <p class="prov">
                声明由上传者填写 ·
                <RouterLink :to="{ name: 'submission-detail', params: { id: col.id } }">详情 →</RouterLink>
              </p>
            </template>
          </BSubmissionPane>

          <p v-if="col.submission.versionId && col.submission.versionId !== versionId" class="notice" style="margin-top:10px">
            注意：此作品不属于当前版本。
          </p>

          <div v-if="col.evaluations !== null" class="compare-foot">
            <template v-if="currentEvals(col.evaluations).length">
              <div v-for="e in currentEvals(col.evaluations)" :key="e.id" class="compare-reading">
                <span class="prov">{{ methodLabel(e.method) }}</span>
                <span class="reading" :class="{ none: e.score == null }">{{ reading(e.score) }}</span>
                <BMeter class="reading-meter" :value="e.score ?? null" :show-value="false" size="sm" :label="`${columnLabel(col, i)} ${methodLabel(e.method)}`" />
              </div>
            </template>
            <p v-else class="prov">暂无评测读数</p>
          </div>
        </template>
      </div>
    </div>
  </BPage>
</template>

<style scoped>
.compare-col {
  border: 1px solid var(--hairline-dark); background: var(--card);
  padding: 14px 16px; min-width: 0; border-top: 3px solid var(--ink);
  animation: ink-rise var(--dur-slow) var(--ease-out-emphasis) both;
}
.compare-col:nth-child(2) { animation-delay: 60ms; }
.compare-col:nth-child(3) { animation-delay: 120ms; }
.compare-col:nth-child(4) { animation-delay: 180ms; }
.compare-head { display: flex; justify-content: space-between; align-items: baseline; gap: 10px; }
.compare-model { font-size: var(--text-body); word-break: break-all; }
.compare-foot {
  margin-top: 12px; border-top: 1px dashed var(--hairline-dark); padding-top: 10px;
  display: flex; flex-direction: column; gap: 6px;
}
.compare-reading { display: grid; grid-template-columns: minmax(0, 1fr) auto; align-items: baseline; gap: 4px 10px; }
.reading-meter { grid-column: 1 / -1; }
.compare-toolbar { display: flex; flex-wrap: wrap; align-items: center; gap: 12px 28px; margin-bottom: 18px; }
.title-sub { display: block; font-size: var(--text-emphasis); color: var(--ink-2); font-weight: 600; margin-top: 4px; }
</style>
