<script setup lang="ts">
import EngagementBar from '@/components/EngagementBar.vue';
/**
 * 作品详情（核心页）：证书布局 + 按领域分派的正文子组件 + 评分/历史面板 + 研究证据区。
 * 数据源：GET /submissions/{id}、GET /versions/{id}、GET /versions/{id}/grader（公开配置）、
 *         GET /submissions/{id}/evaluations、/auxiliary-judgements、/evidence（RESEARCH）。
 */
import { computed, nextTick, onUnmounted, ref, watch } from 'vue';
import { useRoute, useRouter, type RouteLocationRaw } from 'vue-router';
import { Ellipsis, GitCompare, X } from 'lucide-vue-next';
import { ApiError } from '@/lib/client';
import { createRequestGate } from '@/lib/reqseq';
import { setDetailHead } from '@/lib/seo';
import { getSubmission } from '@/lib/api/submissions';
import { getGrader, getVersion } from '@/lib/api/versions';
import { listAuxiliaryJudgements, listEvaluations } from '@/lib/api/evaluations';
import { getEvidence } from '@/lib/api/evidence';
import type {
  AuxiliaryJudgementView,
  EvaluationView,
  EvidenceView,
  PublicGraderConfig,
  SubmissionView,
  VersionView,
} from '@/lib/types';
import { ELIGIBILITY_LABELS, EVALUATION_MODE_LABELS, PROVENANCE_LABELS, declared, statusStamp } from '@/lib/labels';
import { callno, formatDateTime, shortHash, shortId } from '@/lib/format';
import { COMPARE_MAX, clearCompareBasket, readCompareBasket, writeCompareBasket, type CompareBasketItem } from '@/lib/compare-basket';
import { useToastStore } from '@/stores/toast';
import { BCopyField, BDomainMark, BEmptyPlate, BErrorPlate, BFacts, BLoadingPlate, BMenu, BMenuItem, BPage, BStamp } from '@/components/bureau';
import { pressSeal } from '@/lib/motion';
import EvaluationsPanel from './submission/EvaluationsPanel.vue';
import EvidenceSection from './submission/EvidenceSection.vue';
import DraftWorkspace from './submission/DraftWorkspace.vue';
import SubmissionMetadataEditor from '@/components/SubmissionMetadataEditor.vue';
import FrontendBody from './submission/FrontendBody.vue';
import BackendBody from './submission/BackendBody.vue';
import AlgorithmBody from './submission/AlgorithmBody.vue';
import MathBody from './submission/MathBody.vue';
import WritingBody from './submission/WritingBody.vue';
import ResearchBody from './submission/ResearchBody.vue';
import MultimodalBody from './submission/MultimodalBody.vue';

const route = useRoute();
const router = useRouter();
const toast = useToastStore();

const submission = ref<SubmissionView | null>(null);
const version = ref<VersionView | null>(null);
const grader = ref<PublicGraderConfig | null>(null);
const evaluations = ref<EvaluationView[]>([]);
const auxiliaries = ref<AuxiliaryJudgementView[]>([]);
const evaluationsError = ref<ApiError | null>(null);
const evidence = ref<EvidenceView | null>(null);
const evidenceLoaded = ref(false);
const evidenceError = ref<ApiError | null>(null);
const loading = ref(true);
const error = ref<ApiError | null>(null);

/* 主页 / 评分面板 / 证据区各自一闸；换作品时主闸作废弃旧响应，并同步作废弃子面板在途请求。 */
const gate = createRequestGate();
const evalGate = createRequestGate();
const evidenceGate = createRequestGate();
onUnmounted(() => { gate.invalidate(); evalGate.invalidate(); evidenceGate.invalidate(); });

/** 评测方式 → 是否有公开 grader 配置可读。 */
const GRADER_MODES = new Set(['MATH_STRUCTURED', 'HIDDEN_TESTS', 'HTTP_TESTS']);

const EVAL_STATUS_LABELS: Record<string, string> = {
  NOT_RUN: '未评测',
  EVALUATED: '已评测',
  HUMAN_EVALUATION_AVAILABLE: '待人工评审',
  GRADER_NOT_CONFIGURED: '判题未配置',
  QUEUED: '等待执行',
  RUNNING: '执行中',
  SUCCEEDED: '执行已完成',
  FAILED: '执行失败',
};

async function load(): Promise<void> {
  const seq = gate.next();
  const id = String(route.params.id ?? '');
  loading.value = true;
  error.value = null;
  submission.value = null;
  version.value = null;
  grader.value = null;
  evaluations.value = [];
  auxiliaries.value = [];
  evaluationsError.value = null;
  evidence.value = null;
  evidenceLoaded.value = false;
  evalGate.next();
  evidenceGate.next();
  try {
    const sub = await getSubmission(id);
    if (!sub) throw new ApiError(404, 'MISSING', '内容不存在');
    if (!gate.isCurrent(seq) || String(route.params.id ?? '') !== id) return;
    submission.value = sub;
    basket.value = readCompareBasket();
    const ver = sub.versionId ? await getVersion(sub.versionId).catch((e) => { if (sub.status !== 'DRAFT') throw e; return null; }) : null;
    if (!gate.isCurrent(seq) || String(route.params.id ?? '') !== id) return;
    version.value = ver ?? null;
    /* 异步数据到达后用实际名称更新文档头 */
    {
      const model = sub.run?.model ?? '作品';
      const bench = ver?.spec?.title;
      setDetailHead(bench ? `${model} · ${bench}` : model, bench ? `作品 ${model} 在基准 ${bench} 的公开记录。` : undefined);
    }

    const jobs: Promise<void>[] = sub.status === 'DRAFT' ? [] : [loadEvaluationSection()];
    const mode = sub.status === 'DRAFT' ? undefined : ver?.spec?.evaluation.mode;
    if (ver?.id && mode && GRADER_MODES.has(mode)) {
      jobs.push(
        getGrader(ver.id)
          .then((g) => { if (gate.isCurrent(seq)) grader.value = g ?? null; })
          .catch(() => { if (gate.isCurrent(seq)) grader.value = null; }),
      );
    }
    if (ver?.spec?.category === 'RESEARCH') {
      jobs.push(loadEvidence());
    }
    await Promise.all(jobs);
  } catch (e) {
    if (!gate.isCurrent(seq) || String(route.params.id ?? '') !== id) return;
    error.value = e instanceof ApiError ? e : new ApiError(0, 'NETWORK', '暂时无法连接服务，请稍后重试。');
  } finally {
    if (gate.isCurrent(seq) && String(route.params.id ?? '') === id) {
      loading.value = false;
      if (route.hash === '#model-metadata') { await nextTick(); document.getElementById('model-metadata')?.scrollIntoView({ block: 'start' }); }
    }
  }
}

async function loadEvidence(): Promise<void> {
  const seq = evidenceGate.next();
  const id = submission.value?.id;
  if (!id) return;
  evidenceError.value = null;
  evidenceLoaded.value = false;
  try {
    const ev = await getEvidence(id);
    if (!evidenceGate.isCurrent(seq) || submission.value?.id !== id) return;
    evidence.value = ev ?? null;
    evidenceLoaded.value = true;
  } catch (e) {
    if (!evidenceGate.isCurrent(seq) || submission.value?.id !== id) return;
    evidence.value = null;
    if (e instanceof ApiError && e.isNotFound) evidenceLoaded.value = true;
    else evidenceError.value = e instanceof ApiError ? e : new ApiError(0, 'NETWORK', '研究证据读取失败');
  }
}

/** 评分与历史区：非关键数据，单独成败——一侧失败不拖垮整页，可分区重试。 */
async function loadEvaluationSection(): Promise<void> {
  const seq = evalGate.next();
  const id = submission.value?.id;
  if (!id) return;
  evaluationsError.value = null;
  const [ev, ax] = await Promise.allSettled([listEvaluations(id), listAuxiliaryJudgements(id)]);
  if (!evalGate.isCurrent(seq) || submission.value?.id !== id) return;
  if (ev.status === 'fulfilled') evaluations.value = ev.value ?? [];
  if (ax.status === 'fulfilled') auxiliaries.value = ax.value ?? [];
  const failed = [ev, ax].find((r) => r.status === 'rejected');
  if (failed && failed.status === 'rejected') {
    const e = failed.reason;
    evaluationsError.value = e instanceof ApiError ? e : new ApiError(0, 'NETWORK', '评分记录读取失败');
  }
}

watch(() => route.params.id, () => void load(), { immediate: true });

/* ---- 对比篮（sessionStorage，按版本隔离，至多 4 份） ---- */
const basket = ref<CompareBasketItem[]>(readCompareBasket());
const compareBtn = ref<HTMLElement | null>(null);

const basketForVersion = computed(() =>
  basket.value.filter((b) => b.versionId === submission.value?.versionId),
);
const inBasket = computed(
  () => !!submission.value?.id && basket.value.some((b) => b.id === submission.value!.id),
);

function toggleCompare(): void {
  const sub = submission.value;
  if (!sub?.id || !sub.versionId) return;
  let items = readCompareBasket();
  if (items.some((b) => b.id === sub.id)) {
    items = items.filter((b) => b.id !== sub.id);
    writeCompareBasket(items);
    basket.value = items;
    toast.push('info', '已移出对比篮');
    return;
  }
  if (items.some((b) => b.versionId !== sub.versionId)) {
    items = [];
    toast.push('info', '对比篮按版本隔离：已清空其他版本的选择');
  }
  if (items.length >= COMPARE_MAX) {
    toast.push('info', '最多同时对比 4 个作品');
    return;
  }
  items.push({ id: sub.id, versionId: sub.versionId, label: sub.run?.model ?? shortId(sub.id) });
  writeCompareBasket(items);
  basket.value = items;
  pressSeal(compareBtn.value);
  toast.ok('已加入对比篮，再选一份即可并排阅读');
}

function startCompare(): void {
  const versionId = submission.value?.versionId;
  if (!versionId || basketForVersion.value.length < 2) return;
  void router.push({
    name: 'compare',
    params: { id: versionId },
    query: { ids: basketForVersion.value.map((b) => b.id).join(',') },
  });
}

function clearBasketForVersion(): void {
  // 对比篮按版本隔离，此处仅保留其他版本（正常流程下不存在），等效于清空。
  clearCompareBasket();
  basket.value = [];
}


const category = computed(() => version.value?.spec?.category ?? '');
const mode = computed(() => version.value?.spec?.evaluation.mode ?? '');
const stamp = computed(() => statusStamp(submission.value?.status));

/** current=true 且方法匹配本版本评测方式的当前有效评测（供领域子组件展示结果）。 */
const currentEvaluation = computed<EvaluationView | null>(() => {
  const wanted: Record<string, string[]> = {
    NUMERIC_EXACT: ['NUMERIC_SCALAR_V1'],
    MATH_STRUCTURED: ['MATH_STRUCTURED_V1'],
    HIDDEN_TESTS: ['HIDDEN_TESTS_V1'],
    HTTP_TESTS: ['HTTP_TESTS_V1'],
    HUMAN_RUBRIC: ['HUMAN_RUBRIC_V1'],
  };
  const methods = wanted[mode.value];
  if (!methods) return null;
  return evaluations.value.find((e) => e.current && methods.includes(e.method ?? '')) ?? null;
});

const provenanceLabel = computed(() => PROVENANCE_LABELS[submission.value?.provenance ?? ''] ?? submission.value?.provenance ?? '—');
const eligibilityLabel = computed(() => ELIGIBILITY_LABELS[submission.value?.leaderboardEligibility ?? ''] ?? submission.value?.leaderboardEligibility ?? '—');
const conditionLabel = computed(() => ELIGIBILITY_LABELS[submission.value?.conditionStatus ?? ''] ?? submission.value?.conditionStatus ?? '—');


const recordFacts = computed(() => {
  const sub = submission.value;
  return [
    { k: '上传者', v: sub?.uploaderDisplayName || '用户' },
    { k: '来源分级', v: provenanceLabel.value },
    { k: '核实状态', v: conditionLabel.value },
    { k: '榜单资格', v: eligibilityLabel.value },
    { k: '创建', v: formatDateTime(sub?.createdAt), mono: true },
    { k: '发布', v: formatDateTime(sub?.sealedAt), mono: true },
    { k: '评测', v: EVAL_STATUS_LABELS[sub?.evaluationStatus ?? ''] ?? sub?.evaluationStatus ?? null },
  ];
});
const runFacts = computed(() => {
  const run = submission.value?.run;
  return [
    { k: '模型', v: run?.model ?? null },
    { k: '推理强度（上传者声明）', v: run?.reasoningEffort || null },
    { k: '提供者', v: run?.provider || null },
    { k: '工具', v: [run?.harness, run?.harnessVersion].filter(Boolean).join(' ') || null },
    { k: '尝试次数', v: run?.attempts ?? null, mono: true },
    { k: '人工改动', v: declared(run?.humanEdited) },
    { k: '联网', v: declared(run?.networkUsed) },
    { k: '用时', v: run?.durationSeconds != null ? `${run.durationSeconds} s` : null, mono: true },
    { k: 'Tokens', v: run?.totalTokens ?? null, mono: true },
  ];
});
const assetFacts = computed(() => {
  const a = submission.value?.asset;
  return a ? [
    { k: '文件', v: a.filename ?? null },
    { k: 'SHA-256', v: shortHash(a.sha256), mono: true },
    { k: '大小', v: a.sizeBytes != null ? `${a.sizeBytes} B` : null, mono: true },
  ] : [];
});
const crumbs = computed(() => [
  { label: '基准库', to: { name: 'explore' } as RouteLocationRaw | undefined },
  ...(version.value?.slug ? [{ label: callno(version.value.slug), to: { name: 'benchmark-version', params: { slug: version.value.slug, number: version.value.number } } as RouteLocationRaw | undefined }] : []),
  { label: `作品 ${shortId(submission.value?.id)}`, to: undefined as RouteLocationRaw | undefined },
]);
</script>

<template>
  <BPage class="work-page">
    <BLoadingPlate v-if="loading" shape="lines" :count="6" label="正在读取作品" />

    <BErrorPlate v-else-if="error" :error="error" not-found-text="作品不存在、未发布或已下架。" @retry="load">
      <template #actions><RouterLink class="btn" :to="{ name: 'explore' }">返回基准库</RouterLink></template>
    </BErrorPlate>

    <template v-else-if="submission">
      <nav class="b-crumbs" aria-label="面包屑">
        <ol>
          <li v-for="(c, i) in crumbs" :key="i"><RouterLink v-if="c.to" :to="c.to">{{ c.label }}</RouterLink><span v-else aria-current="page">{{ c.label }}</span></li>
        </ol>
      </nav>

      <header class="work-head">
        <div class="wh-main">
          <div class="wh-eyebrow">
            <BDomainMark :category="category" />
            <span class="wh-kind">作品</span>
            <BStamp :variant="stamp.variant">{{ stamp.text }}</BStamp>
          </div>
          <h1 class="wh-title">{{ submission.run?.model || '未声明模型' }}</h1>
          <p class="wh-sub">
            提交于
            <RouterLink v-if="version?.slug" :to="{ name: 'benchmark-version', params: { slug: version.slug, number: version.number } }">{{ version?.spec?.title ?? '基准' }}</RouterLink>
            <span v-else>{{ version?.spec?.title ?? '基准' }}</span>
            · v{{ version?.number ?? '—' }} · {{ EVALUATION_MODE_LABELS[mode] ?? mode }}
          </p>
          <p class="prov wh-note">模型名称由上传者声明；{{ provenanceLabel }}。分数不证明模型来源。</p>
          <p v-if="submission.modelIdentity?.id" class="wh-identity">
            模型档案：<RouterLink :to="{ name: 'model-detail', params: { id: submission.modelIdentity.id } }">{{ submission.modelIdentity.displayName }}</RouterLink>
            <template v-if="submission.modelIdentity.status === 'PENDING'"> · 待归名确认</template>
          </p>
        </div>
        <div class="wh-actions">
          <button
            v-if="submission.status === 'SEALED'"
            ref="compareBtn"
            type="button"
            class="btn"
            :class="{ on: inBasket }"
            :aria-pressed="inBasket"
            :disabled="!submission.versionId"
            @click="toggleCompare"
          ><GitCompare :size="16" aria-hidden="true" />{{ inBasket ? '已加入对比' : '加入对比' }}</button>
          <RouterLink v-if="version?.id && version.status === 'PUBLISHED'" class="btn" :to="{ name: 'version-submit', params: { id: version.id } }">我也提交一份</RouterLink>
          <BMenu v-if="submission.status === 'SEALED'" button-class="btn more-btn" align="end" label="更多操作">
            <template #button><Ellipsis :size="18" aria-hidden="true" /></template>
            <BMenuItem v-if="version?.slug" :to="{ name: 'benchmark-version', params: { slug: version.slug, number: version.number }, query: { tab: 'subs' } }">查看同一基准的其他作品</BMenuItem>
            <BMenuItem :to="{ name: 'me-reports', query: { targetType: 'SUBMISSION', targetId: submission.id } }" hint="需登录" danger>举报此作品</BMenuItem>
          </BMenu>
        </div>
        <div class="wh-ids">
          <BCopyField label="作品 ID" :value="submission.id ?? ''" copy-label="复制" />
          <span v-if="submission.status !== 'DRAFT'" class="prov">内容哈希 {{ shortHash(submission.contentHash) }} · 发布后内容不可覆盖，修改须新建提交</span>
        </div>
        <EngagementBar v-if="submission.status === 'SEALED' && version?.status === 'PUBLISHED' && submission.id" type="SUBMISSION" :id="submission.id" />
      </header>

      <SubmissionMetadataEditor id="model-metadata" :submissions="[submission]" @saved="load" @refresh="load" />

      <div class="work-body">
        <div class="work-main">
          <DraftWorkspace v-if="submission.status === 'DRAFT'" :submission="submission" :version="version" @updated="submission = $event; $event.status === 'SEALED' && load()" @deleted="router.push({ name: 'me-submissions' })" />
          <template v-else>
          <!-- 正文：按领域分派 -->
          <MultimodalBody v-if="category === 'MULTIMODAL' && version" :submission="submission" :version="version" />
          <FrontendBody v-else-if="category === 'FRONTEND'" :submission="submission" :version="version ?? {}" />
          <BackendBody
            v-else-if="category === 'BACKEND'"
            :submission="submission" :version="version ?? {}" :grader="grader" :current="currentEvaluation"
          />
          <AlgorithmBody
            v-else-if="category === 'ALGORITHM'"
            :submission="submission" :version="version ?? {}" :grader="grader" :current="currentEvaluation"
          />
          <MathBody
            v-else-if="category === 'MATH'"
            :submission="submission" :version="version ?? {}" :grader="grader" :current="currentEvaluation"
          />
          <WritingBody
            v-else-if="category === 'WRITING'"
            :submission="submission" :version="version ?? {}" :current="currentEvaluation"
          />
          <ResearchBody
            v-else-if="category === 'RESEARCH'"
            :submission="submission" :version="version ?? {}" :evidence="evidenceLoaded ? evidence : null"
          />
          <BEmptyPlate v-else title="暂无数据" detail="未知领域，无法呈现正文。" />

          <!-- 评分与历史 -->
          <h2 class="section-title">评分与历史</h2>
          <BEmptyPlate v-if="evaluationsError" title="评分记录加载失败" tone="error">
            {{ evaluationsError.message }}<span v-if="evaluationsError.requestId" class="ep-req">requestId: {{ evaluationsError.requestId }}</span>
            <template #actions><button class="btn" @click="loadEvaluationSection">重新读取</button></template>
          </BEmptyPlate>
          <EvaluationsPanel
            v-else
            :evaluations="evaluations"
            :auxiliaries="auxiliaries"
            :criteria="version?.spec?.evaluation.criteria ?? []"
          />

          <!-- 研究证据区（RESEARCH 必有；其他领域发布过证据时同理展示） -->
          <template v-if="category === 'RESEARCH' || evidence">
            <h2 class="section-title">研究证据与引用核查</h2>
            <BEmptyPlate v-if="evidenceError" title="证据读取失败" tone="error">
              {{ evidenceError.message }}<span v-if="evidenceError.requestId" class="ep-req">requestId: {{ evidenceError.requestId }}</span>
              <template #actions><button class="btn" @click="loadEvidence">重新读取证据</button></template>
            </BEmptyPlate>
            <EvidenceSection
              v-else-if="version"
              :submission="submission"
              :version="version"
              :evidence="evidenceLoaded ? evidence : undefined"
              @sealed="loadEvidence"
            />
          </template>
          </template>
        </div>

        <aside class="work-aside" aria-label="作品记录">
          <section class="panel quiet">
            <BFacts title="发布记录" :items="recordFacts" />
            <p v-if="submission.conditionStatus === 'INCOMPLETE_DECLARATION'" class="prov" style="margin-top:8px">运行信息选填；完整填写后可按相同条件参与排行。</p>
          </section>
          <section class="panel quiet">
            <BFacts title="运行声明（如实展示）" :items="runFacts" />
            <p v-if="submission.run?.notes" class="prov run-notes">{{ submission.run.notes }}</p>
            <p class="prov" style="margin-top:8px">声明由上传者填写，分数不证明模型来源。</p>
          </section>
          <section class="panel quiet">
            <BFacts v-if="assetFacts.length" title="附件" :items="assetFacts" />
            <template v-else><h2 class="aside-title">附件</h2><p class="prov">纯文本作品，无附件。</p></template>
          </section>
        </aside>
      </div>
    </template>

    <!-- 对比篮托盘（按版本隔离；加入 1 份即出现，齐 2 份可开始） -->
    <Transition name="fade">
      <div v-if="basketForVersion.length >= 1" class="compare-bar" role="region" aria-label="对比篮">
        <span>对比篮 <b>{{ basketForVersion.length }}</b> / 4{{ basketForVersion.length < 2 ? ' · 再加入 1 份即可对比' : '' }}</span>
        <button class="btn seal sm" :disabled="basketForVersion.length < 2" @click="startCompare">开始对比（{{ basketForVersion.length }}）</button>
        <button class="icon-btn" aria-label="清空对比篮" @click="clearBasketForVersion"><X aria-hidden="true" /></button>
      </div>
    </Transition>
  </BPage>
</template>

<style scoped>
.work-page .b-crumbs { margin-bottom: 16px; }
.work-head { display: grid; grid-template-columns: minmax(0, 1fr) auto; grid-template-areas: "main actions" "ids ids"; gap: 16px 32px; padding-bottom: 22px; margin-bottom: 24px; border-bottom: 3px double var(--ink); }
.wh-main { grid-area: main; min-width: 0; }
.wh-actions { grid-area: actions; display: flex; flex-wrap: wrap; gap: 10px; align-items: flex-start; justify-content: flex-end; }
.wh-ids { grid-area: ids; display: flex; flex-wrap: wrap; gap: 8px 16px; align-items: center; }
.wh-ids .b-copy-field { flex: 0 1 520px; }
.wh-eyebrow { display: flex; flex-wrap: wrap; align-items: center; gap: 8px 14px; margin-bottom: 10px; }
.wh-kind { font-family: var(--mono); font-size: var(--text-meta); color: var(--ink-3); letter-spacing: .1em; }
.wh-title { font-family: var(--serif); font-size: clamp(28px, 2.4vw, 38px); font-weight: 700; line-height: 1.25; overflow-wrap: anywhere; }
.wh-sub { margin-top: 8px; color: var(--ink-2); }
.wh-note { margin-top: 6px; }
.wh-identity { margin-top: 6px; font-size: var(--text-small); }
.wh-actions .btn.on { border-color: var(--seal); color: var(--seal); }
:deep(.more-btn) { padding: 8px 10px; }
#model-metadata { margin:24px 0; scroll-margin-top:90px; }
.work-body { display: grid; grid-template-columns: minmax(0, 1fr) 340px; gap: 32px; align-items: start; }
.work-main { min-width: 0; }
.work-aside { position: sticky; top: calc(var(--index-bar-h) + 20px); display: grid; gap: 16px; min-width: 0; }
.work-aside .panel + .panel { margin-top: 0; }
.aside-title { font-family: var(--mono); font-size: var(--text-meta); letter-spacing: .08em; color: var(--ink-3); font-weight: 600; padding-bottom: 8px; margin-bottom: 8px; border-bottom: 1px solid var(--hairline-dark); }
.run-notes { margin-top: 8px; white-space: pre-wrap; }
@media (max-width: 1350px) {
  .work-body { grid-template-columns: minmax(0, 1fr); }
  .work-aside { position: static; grid-template-columns: repeat(auto-fit, minmax(min(100%, 300px), 1fr)); }
}
@media (max-width: 760px) {
  .work-head { grid-template-columns: minmax(0, 1fr); grid-template-areas: "main" "actions" "ids"; }
  .wh-actions { justify-content: flex-start; }
}
</style>
