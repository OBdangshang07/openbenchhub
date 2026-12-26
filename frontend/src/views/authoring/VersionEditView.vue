<script setup lang="ts">
/**
 * 修订草稿（/versions/:id/edit）。流程按交接手册 §5：
 * ③ PUT /versions/{id} 必须带 expectedRevision；409 → 提示「他人已修改，请刷新合并」并重新拉取；
 * ④ 评测配置按 evaluationMode 分派：NUMERIC_EXACT → numeric-key；MATH_STRUCTURED/HIDDEN_TESTS/HTTP_TESTS → grader；
 * ⑤ 私有配置（numeric-key / grader/private）只允许在本作者视图出现，不进入任何公开页或全局状态；
 * ⑥ 编辑会清除既有答案与 grader——界面上有醒目提示。
 */
import { computed, onUnmounted, ref, watch } from 'vue';
import { useRoute } from 'vue-router';
import { ApiError } from '@/lib/client';
import { createRequestGate } from '@/lib/reqseq';
import { useUnsavedGuard } from '@/lib/unsaved';
import {
  getGrader, getGraderPrivate, getNumericKey, getVersion,
  putGrader, putNumericKey, requestReview, updateVersion,
} from '@/lib/api/versions';
import type { BenchmarkSpec, GraderConfig, NumericKey, PublicGraderConfig, VersionView } from '@/lib/types';
import { EVALUATION_MODE_LABELS, statusStamp } from '@/lib/labels';
import { callno, formatDateTime } from '@/lib/format';
import { useFormDraft } from '@/lib/drafts';
import { useToastStore } from '@/stores/toast';
import { stampSeal } from '@/lib/seal';
import { BActionBar, BDialog, BLoadingPlate, BPage, BPageHeader, BStamp, BTabs } from '@/components/bureau';
import SpecForm from './SpecForm.vue';
import VisionKeyEditor from '@/components/VisionKeyEditor.vue';
import { emptySpec, specErrors } from './spec-shared';

const route = useRoute();
const toast = useToastStore();
const id = computed(() => String(route.params.id ?? ''));

const version = ref<VersionView | null>(null);
const imageConfigGeneration=ref(0);
const spec = ref<BenchmarkSpec>(emptySpec());
const loading = ref(true);
const error = ref<ApiError | null>(null);
const tab = ref('spec');

const isDraft = computed(() => version.value?.status === 'DRAFT' || version.value?.status === 'REJECTED');
const mode = computed(() => version.value?.spec?.evaluation.mode ?? '');
const modeLabel = computed(() => EVALUATION_MODE_LABELS[mode.value] ?? mode.value);

const loadGate = createRequestGate();
const numericReadGate = createRequestGate();
const graderReadGate = createRequestGate();
const ruleReadGate = createRequestGate();
function invalidateConfigReads(): void {
  numericReadGate.invalidate(); graderReadGate.invalidate(); ruleReadGate.invalidate();
}
onUnmounted(() => { loadGate.invalidate(); invalidateConfigReads(); });

async function load(): Promise<void> {
  const seq = loadGate.next();
  invalidateConfigReads();
  loading.value = true;
  error.value = null;
  conflict.value = false;
  try {
    const v = await getVersion(id.value);
    if (!loadGate.isCurrent(seq)) return;
    version.value = v ?? null;
    spec.value = v?.spec ? (JSON.parse(JSON.stringify(v.spec)) as BenchmarkSpec) : emptySpec();
    graderText.value = '';
    graderError.value = '';
    graderSaved.value = false;
    privateView.value = null;
    numericView.value = null;
    publicRule.value = null;
    nk.value = { expected: '', absoluteTolerance: '0', relativeTolerance: '0' };
    fieldErrors.value = {};
    specDirty.value = false;
    graderDirty.value = false;
    nkDirty.value = false;
    visionDirty.value=false;
    imageConfigGeneration.value++;
  } catch (e) {
    if (!loadGate.isCurrent(seq)) return;
    error.value = e instanceof ApiError ? e : new ApiError(0, 'NETWORK', '暂时无法连接服务，请稍后重试。');
  } finally {
    if (loadGate.isCurrent(seq)) loading.value = false;
  }
}

/* ---- 未保存离开提醒：任务定义与私有评测配置分别跟踪；私有配置再拆 grader / 标准答案，
   保存哪部分只清哪部分，保存草稿清除 grader 后不错误标脏标准答案。 ---- */
const specDirty = ref(false);
const graderDirty = ref(false);
const nkDirty = ref(false);
const visionDirty=ref(false);const visionBusy=ref(false);
async function imageKeySaved(){const vid=id.value;try{const v=await getVersion(vid);if(vid===id.value&&v)version.value=v;}catch(ex){toast.error(ex,'答案已保存，但版本状态暂未刷新，请重试读取。');}}
const configDirty = computed(() => graderDirty.value || nkDirty.value || visionDirty.value);
const dirty = computed(() => specDirty.value || configDirty.value);
watch(spec, () => { specDirty.value = true; }, { deep: true, flush: 'sync' });
const imageUploading = ref(false);
const anyBusy = computed(() => saving.value || imageUploading.value || visionBusy.value || nkBusy.value || graderBusy.value || reviewBusy.value);
const { confirmOpen: leaveConfirmOpen, decide: decideLeave } = useUnsavedGuard(dirty, anyBusy);

/* ---- ③ 保存草稿（expectedRevision 乐观锁） ---- */
const fieldErrors = ref<Record<string, string>>({});
const saving = ref(false);
const conflict = ref(false);

async function saveDraft(): Promise<void> {
  if (anyBusy.value) return;
  fieldErrors.value = specErrors(spec.value);
  if (Object.keys(fieldErrors.value).length > 0) {
    toast.push('error', '请检查并修正表单中标出的错误。');
    return;
  }
  const vid = id.value;
  saving.value = true;
  invalidateConfigReads();
  try {
    /* 编辑发送完整 spec（保留旧草稿的完整设置）；空来源字段按 DraftInput 省略。 */
    const raw = JSON.parse(JSON.stringify(spec.value)) as BenchmarkSpec;
    const body = { ...raw, sourceUrl: raw.sourceUrl || undefined, sourceRevision: raw.sourceRevision || undefined };
    const updated = await updateVersion(vid, { expectedRevision: version.value?.revision, spec: body });
    if (id.value !== vid) return; // 在途保存回来时页面已切换到其他版本，不得覆盖
    version.value = updated ?? version.value;
    specDirty.value = false;
    visionDirty.value=false;imageConfigGeneration.value++;
    clearDraft();
    toast.ok('草稿已存。注意：既有答案与判题内容已被清除，请重新配置评测。');
    graderSaved.value = false;
    graderText.value = '';
    privateView.value = null;
    numericView.value = null;
    publicRule.value = null;
    graderDirty.value = false; // 服务端同步清除了 grader，此处如实清标记；标准答案标记不受影响
  } catch (e) {
    if (e instanceof ApiError && e.isConflict) {
      conflict.value = true;
      toast.error(new ApiError(e.status, e.code, '他人已修改此基准，请刷新合并后再存。', e.requestId));
    } else if (e instanceof ApiError && e.isFieldError && e.fields) {
      fieldErrors.value = { ...fieldErrors.value, ...e.fields };
    } else {
      toast.error(e, '保存草稿失败');
    }
  } finally {
    saving.value = false;
  }
}

/* ---- ④ NUMERIC_EXACT：标准答案（字符串小数/容差，防精度丢失） ---- */
const nk = ref<NumericKey>({ expected: '', absoluteTolerance: '0', relativeTolerance: '0' });
const nkBusy = ref(false);
const numericView = ref<NumericKey | null>(null);

async function saveNumericKey(): Promise<void> {
  if (anyBusy.value) return;
  if (!nk.value.expected.trim()) {
    toast.push('error', '请填写标准答案 expected。');
    return;
  }
  const vid = id.value;
  nkBusy.value = true;
  invalidateConfigReads();
  try {
    const updated = await putNumericKey(vid, {
      expected: nk.value.expected.trim(),
      absoluteTolerance: nk.value.absoluteTolerance.trim() || '0',
      relativeTolerance: nk.value.relativeTolerance.trim() || '0',
    });
    if (id.value !== vid) return;
    version.value = updated ?? version.value;
    nkDirty.value = false;
    toast.ok('标准答案与容差已配置。');
    numericView.value = null;
  } catch (e) {
    if (e instanceof ApiError && e.isFieldError && e.fields) toast.push('error', Object.values(e.fields).join('；'), e.requestId);
    else toast.error(e, '配置标准答案与容差失败');
  } finally {
    nkBusy.value = false;
  }
}

/** ⑤ 私有配置：仅本视图展示，不写入任何全局状态；跨版本切换后旧版本响应一律丢弃。 */
async function viewNumericKey(): Promise<void> {
  const vid = id.value;
  const seq = numericReadGate.next();
  try {
    const view = (await getNumericKey(vid)) ?? null;
    if (id.value !== vid || !numericReadGate.isCurrent(seq)) return;
    numericView.value = view;
    if (!numericView.value) toast.push('info', '尚未配置标准答案与容差。');
  } catch (e) {
    if (id.value !== vid || !numericReadGate.isCurrent(seq)) return;
    if (e instanceof ApiError && e.isNotFound) toast.push('info', '尚未配置标准答案与容差。');
    else toast.error(e, '读取私有配置失败');
  }
}

/* ---- ④ grader：JSON 编辑器 + 公开规则预览 ---- */
const graderText = ref('');
const graderError = ref('');
const graderBusy = ref(false);
const graderSaved = ref(false);
const publicRule = ref<PublicGraderConfig | null>(null);
const privateView = ref<GraderConfig | null>(null);

const RUNTIMES = ['PYTHON_312_V1', 'NODE_22_V1'];
const QUESTION_TYPES = ['DECIMAL', 'RATIONAL', 'EXACT_STRING'];

/* ---- 本地暂存：任务定义 + 私有评测配置（grader JSON / 标准答案），仅保存在此设备。 ----
   快照带服务端修订号：暂存之后服务端有更新时在恢复提示中明示，避免悄悄覆盖他人修改；
   时间戳契约未提供，以 revision 变化作为「服务端已更新」的判定。 */
interface VersionDraftData {
  revision: number;
  spec: BenchmarkSpec;
  graderText: string;
  nk: NumericKey;
}
const draftScope = computed(() => `version-edit:${id.value}`);
const { pending: draftPending, takePending: takeDraft, discardPending: discardDraft, clear: clearDraft } =
  useFormDraft<VersionDraftData>(
    draftScope,
    () => ({ revision: version.value?.revision ?? 0, spec: spec.value, graderText: graderText.value, nk: { ...nk.value } }),
    [spec, graderText, nk],
    { enabled: () => dirty.value },
  );
const draftSavedAt = computed(() => (draftPending.value ? formatDateTime(new Date(draftPending.value.savedAt).toISOString()) : ''));
const draftStale = computed(() => {
  const p = draftPending.value;
  return !!p && typeof p.data?.revision === 'number' && (version.value?.revision ?? 0) > p.data.revision;
});

/* 过期暂存（服务端已有更新）禁止直接恢复，只读展示供人工迁移。 */
const staleViewOpen = ref(false);
const staleJson = computed(() => (draftPending.value ? JSON.stringify(draftPending.value.data, null, 2) : ''));

function restoreDraft(): void {
  if (draftStale.value) return; // 过期暂存不得直接恢复，防止覆盖较新服务端内容
  const d = takeDraft();
  if (!d) return;
  if (d.spec && typeof d.spec === 'object') spec.value = d.spec;
  if (typeof d.graderText === 'string') graderText.value = d.graderText;
  if (d.nk && typeof d.nk === 'object') {
    nk.value = {
      expected: d.nk.expected ?? '',
      absoluteTolerance: d.nk.absoluteTolerance ?? '0',
      relativeTolerance: d.nk.relativeTolerance ?? '0',
    };
  }
  toast.push('info', '已恢复本地暂存的内容（尚未保存到服务器）。');
}

/* 私有评测配置（grader JSON / 标准答案）的未保存修改分别触发离开提醒；
   flush: sync 保证 load() 内的程序性赋值先置脏、随后被 load 末尾复位。 */
watch(graderText, () => { graderDirty.value = true; }, { flush: 'sync' });
watch(nk, () => { nkDirty.value = true; }, { deep: true, flush: 'sync' });

/** 轻量结构校验：kind 与评测模式一致；questions/cases 为数组；字段形态符合契约。 */
function validateGraderJson(text: string): GraderConfig | null {
  graderError.value = '';
  let parsed: unknown;
  try {
    parsed = JSON.parse(text);
  } catch (e) {
    graderError.value = `JSON 解析失败：${e instanceof Error ? e.message : String(e)}`;
    return null;
  }
  const g = parsed as GraderConfig;
  if (!g || typeof g !== 'object') { graderError.value = '须为 JSON 对象。'; return null; }
  if (g.kind !== mode.value) { graderError.value = `kind 须与评测模式一致：${mode.value}。`; return null; }
  if (!Array.isArray(g.questions)) { graderError.value = 'questions 须为数组（无题面问题时给 []）。'; return null; }
  if (!Array.isArray(g.cases)) { graderError.value = 'cases 须为数组（无测试用例时给 []）。'; return null; }
  if (mode.value === 'MATH_STRUCTURED') {
    for (const q of g.questions) {
      if (!q.id || !QUESTION_TYPES.includes(q.type) || typeof q.expected !== 'string') {
        graderError.value = '每个 question 须含 id、type（DECIMAL/RATIONAL/EXACT_STRING）、expected 字符串。';
        return null;
      }
    }
  }
  if (mode.value === 'HIDDEN_TESTS' || mode.value === 'HTTP_TESTS') {
    if (g.runtime && !RUNTIMES.includes(g.runtime)) { graderError.value = `runtime 仅支持 ${RUNTIMES.join(' / ')}。`; return null; }
    if (g.cases.length === 0) { graderError.value = '此模式至少需要一个测试用例（cases）。'; return null; }
  }
  return g;
}

function checkGrader(): void {
  const g = validateGraderJson(graderText.value);
  if (g) toast.ok('JSON 结构校验通过。');
}

async function saveGrader(): Promise<void> {
  if (anyBusy.value) return;
  const g = validateGraderJson(graderText.value);
  if (!g) return;
  const vid = id.value;
  graderBusy.value = true;
  invalidateConfigReads();
  try {
    const rule = (await putGrader(vid, g)) ?? null;
    if (id.value !== vid) return;
    publicRule.value = rule;
    graderSaved.value = true;
    graderDirty.value = false;
    toast.ok('判题配置已保存，公开规则预览已更新。');
    privateView.value = null;
  } catch (e) {
    if (e instanceof ApiError && e.isFieldError && e.fields) toast.push('error', Object.values(e.fields).join('；'), e.requestId);
    else toast.error(e, '配置判题内容失败');
  } finally {
    graderBusy.value = false;
  }
}

async function loadPublicRule(): Promise<void> {
  const vid = id.value;
  const seq = ruleReadGate.next();
  try {
    const rule = (await getGrader(vid)) ?? null;
    if (id.value !== vid || !ruleReadGate.isCurrent(seq)) return;
    publicRule.value = rule;
  } catch (e) {
    if (id.value !== vid || !ruleReadGate.isCurrent(seq)) return;
    if (e instanceof ApiError && e.isNotFound) publicRule.value = null;
    else toast.error(e, '读取公开规则失败');
  }
}

async function viewPrivateGrader(): Promise<void> {
  const vid = id.value;
  const seq = graderReadGate.next();
  try {
    const view = (await getGraderPrivate(vid)) ?? null;
    if (id.value !== vid || !graderReadGate.isCurrent(seq)) return;
    privateView.value = view;
    if (privateView.value && !graderText.value) graderText.value = JSON.stringify(privateView.value, null, 2);
    if (!privateView.value) toast.push('info', '尚未配置判题内容。');
  } catch (e) {
    if (id.value !== vid || !graderReadGate.isCurrent(seq)) return;
    if (e instanceof ApiError && e.isNotFound) toast.push('info', '尚未配置判题内容。');
    else toast.error(e, '读取私有配置失败');
  }
}

/* ---- 提交审核 ---- */
const reviewBusy = ref(false);
async function sendForReview(): Promise<void> {
  if (anyBusy.value) return;
  if (dirty.value) { toast.push('info', '请先保存修改，再提交审核。'); return; }
  const vid = id.value;
  reviewBusy.value = true;
  try {
    const updated = await requestReview(vid);
    if (id.value !== vid) return;
    version.value = updated ?? version.value;
    clearDraft();
    toast.ok('已提交审核，等待管理员审核。');
    stampSeal({ text: '送审', sub: 'IN REVIEW', tone: 'ink' });
  } catch (e) {
    if (e instanceof ApiError && e.isConflict) toast.error(new ApiError(e.status, e.code, '状态冲突：请先配置答案或判题内容再提交审核。', e.requestId));
    else toast.error(e, '提交审核失败');
  } finally {
    reviewBusy.value = false;
  }
}

const stamp = computed(() => statusStamp(version.value?.status));

// 立即调用必须放在所有被 load() 使用的 ref 初始化之后。
watch(() => route.params.id, () => void load(), { immediate: true });
</script>

<template>
  <BPage class="editor-page">
    <BLoadingPlate v-if="loading" shape="lines" :count="6" label="正在读取草稿" />

    <BErrorPlate v-else-if="error" :error="error" @retry="load" />

    <template v-else-if="version">
      <BPageHeader :crumbs="[{ label: '我的基准', to: '/me/versions' }, { label: isDraft ? '修订草稿' : '查看状态' }]" :title="version.spec?.title || '未命名基准'">
        <template #eyebrow><span>编辑基准 · {{ callno(version.slug) }} v{{ version.number }} · rev {{ version.revision }}</span><BStamp :variant="stamp.variant">{{ stamp.text }}</BStamp></template>
      </BPageHeader>

      <ol v-if="isDraft" class="workflow" aria-label="发布流程">
        <li :class="{ done: !dirty, current: dirty }"><span class="wf-no">1</span><span><b>保存任务定义</b><small>{{ dirty ? '有未保存的修改' : '已保存' }}</small></span></li>
        <li :class="{ done: ['HUMAN_RUBRIC', 'HUMAN_PAIRWISE'].includes(mode) || graderSaved, current: !dirty && !['HUMAN_RUBRIC', 'HUMAN_PAIRWISE'].includes(mode) && !graderSaved }"><span class="wf-no">2</span><span><b>评测配置</b><small>{{ ['HUMAN_RUBRIC', 'HUMAN_PAIRWISE'].includes(mode) ? '人工评分，无需配置' : graderSaved ? '已配置' : modeLabel + ' · 需配置' }}</small></span></li>
        <li :class="{ current: !dirty && (['HUMAN_RUBRIC', 'HUMAN_PAIRWISE'].includes(mode) || graderSaved) }"><span class="wf-no">3</span><span><b>提交审核</b><small>管理员审核后发布</small></span></li>
      </ol>

      <section v-if="!isDraft">
        <p class="notice">{{ version.status === 'IN_REVIEW' ? '已提交审核，请等待管理员处理。无需再次提交；审核进度会显示在“我的基准”。' : version.status === 'WITHDRAWN' ? '此版本已下架，不再公开展示。原内容和处理记录仍然保留。' : '此版本已公开发布。需要修改题目时，请创建新版本。' }}</p>
        <p v-if="version.reviewNote" class="notice">审核说明：{{ version.reviewNote }}</p>
        <details class="fold"><summary>查看已提交的题目</summary><div class="fold-body" style="white-space:pre-wrap;overflow-wrap:anywhere">{{ version.spec?.prompt }}</div></details>
        <div class="action-row"><RouterLink to="/me/versions" class="btn">返回我的基准</RouterLink><RouterLink v-if="version.status === 'PUBLISHED'" class="btn seal" :to="{ name:'benchmark-version',params:{slug:version.slug,number:version.number} }">查看公开页面</RouterLink></div>
      </section>
      <template v-else>
        <fieldset :disabled="anyBusy" class="plain-fieldset">
        <div v-if="draftPending" class="notice">
          发现 {{ draftSavedAt }} 的本地暂存（仅保存在此设备，未上传服务器）。
          <template v-if="draftStale">注意：暂存之后服务端已有更新（当前 rev {{ version.revision }}）。为避免覆盖，此暂存不能直接恢复，可查看旧内容人工迁移，或丢弃。</template>
          <button v-if="!draftStale" type="button" class="btn sm" @click="restoreDraft">恢复草稿</button>
          <button v-else type="button" class="btn sm" @click="staleViewOpen = true">查看旧内容</button>
          <button type="button" class="btn sm" @click="discardDraft">丢弃</button>
        </div>
        <div v-if="!['HUMAN_RUBRIC', 'HUMAN_PAIRWISE'].includes(mode)" class="notice seal">
          <b>编辑说明：</b>保存草稿会清除先前配置的标准答案与判题内容，保存后须在「评测配置」页签重新配置。
        </div>
        <div v-if="conflict" class="notice seal">
          他人已修改此基准，请刷新合并：<button class="btn" style="padding:4px 12px;font-size:var(--text-meta)" @click="load">重新拉取</button>
        </div>

        <BTabs v-model="tab" :tabs="[{ key: 'spec', label: '任务定义' }, { key: 'grading', label: `评测配置 · ${modeLabel}` }]" label="编辑内容" />
        <VisionKeyEditor v-if="mode === 'IMAGE_ANSWERS'" v-show="tab === 'grading'" :key="id+':'+imageConfigGeneration" :version-id="id" :disabled="specDirty || saving || reviewBusy" @dirty="visionDirty = $event" @busy="visionBusy = $event" @saved="imageKeySaved" />

        <!-- 任务定义 -->
        <form v-if="tab === 'spec'" @submit.prevent="saveDraft">
          <SpecForm :spec="spec" :errors="fieldErrors" :upload-context="id" @busy="imageUploading = $event" />
          <BActionBar label="保存与送审">
            <button class="btn seal" :class="{ busy: saving }" type="submit" :disabled="saving || imageUploading">{{ saving ? '存档中…' : `保存草稿（rev ${version.revision}）` }}</button>
            <button class="btn" type="button" :class="{ busy: reviewBusy }" :disabled="anyBusy || dirty" @click="sendForReview">提交审核</button>
            <span class="hint">{{ dirty ? '有未保存的修改：先保存，再提交审核。带修订号保存，防止覆盖他人的修改。' : ['HUMAN_RUBRIC', 'HUMAN_PAIRWISE'].includes(mode) ? '草稿已保存，采用人工评分，可直接提交审核。' : '完成私有判题配置后，提交管理员审核。' }}</span>
          </BActionBar>
        </form>

        <!-- 评测配置 -->
        <div v-else-if="mode !== 'IMAGE_ANSWERS'">
          <!-- NUMERIC_EXACT：标准答案与容差 -->
          <div v-if="mode === 'NUMERIC_EXACT'" class="form-block" style="max-width:560px">
            <h2 style="font-size:var(--text-card-title)">标准答案与容差 · NUMERIC_EXACT</h2>
            <p class="hint" style="font-family:var(--mono);font-size:var(--text-meta);color:var(--ink-3);margin-bottom:14px">
              小数以字符串填写，防精度丢失；此配置为私有，仅作者可见。
            </p>
            <div class="form-field">
              <label>标准答案</label>
              <input v-model="nk.expected" placeholder="如 42 或 3.14159">
            </div>
            <div class="form-field">
              <label>绝对容差</label>
              <input v-model="nk.absoluteTolerance" placeholder="如 0.001">
            </div>
            <div class="form-field">
              <label>相对容差</label>
              <input v-model="nk.relativeTolerance" placeholder="如 0">
            </div>
            <div style="display:flex;gap:10px;flex-wrap:wrap">
              <button class="btn seal" :disabled="nkBusy" @click="saveNumericKey">{{ nkBusy ? '配置中…' : '配置标准答案与容差' }}</button>
              <button class="btn" @click="viewNumericKey">查看当前答案配置</button>
            </div>
            <div v-if="numericView" style="border:1px solid var(--hairline-dark);background:var(--paper-2);padding:10px 14px;margin-top:14px">
              <div class="hint" style="color:var(--seal)">私有配置 · 仅此作者视图可见，勿外传</div>
              <pre style="font-family:var(--mono);font-size:var(--text-small);margin-top:6px">{{ JSON.stringify(numericView, null, 2) }}</pre>
            </div>
          </div>

          <!-- grader 模式 -->
          <div v-else-if="['MATH_STRUCTURED', 'HIDDEN_TESTS', 'HTTP_TESTS'].includes(mode)">
            <div class="notice">
              判题配置为私有隐藏测试，公开页只展示规则摘要（题型 / 运行时 / 用例数），永不展示标准答案内容。
              结构样例可参考仓库 <code>examples/graders/</code>（仅为格式示例，不是真实隐藏测试）。
            </div>
            <div class="form-field">
              <label>判题配置 JSON（kind 固定为 {{ mode }}）</label>
              <textarea v-model="graderText" rows="14" style="font-family:var(--mono);font-size:var(--text-small)"
                placeholder='{"kind":"…","questions":[],"cases":[]}'></textarea>
              <div v-if="graderError" class="err">{{ graderError }}</div>
            </div>
            <div style="display:flex;gap:10px;flex-wrap:wrap;margin-bottom:20px">
              <button class="btn" @click="checkGrader">校验 JSON</button>
              <button class="btn seal" :disabled="graderBusy" @click="saveGrader">{{ graderBusy ? '配置中…' : '保存判题配置' }}</button>
              <button class="btn" @click="loadPublicRule">刷新公开规则预览</button>
              <button class="btn" @click="viewPrivateGrader">查看私有配置</button>
            </div>
            <div v-if="graderSaved" class="notice olive">判题配置已保存，可提交审核。<button class="btn seal sm" :disabled="anyBusy || dirty" @click="sendForReview">提交审核</button></div>

            <div v-if="publicRule" class="aside-block" style="max-width:560px">
              <h4>公开规则预览（公众所见）</h4>
              <div class="kv"><span class="k">kind</span><span class="v">{{ publicRule.kind ?? '—' }}</span></div>
              <div class="kv"><span class="k">runtime</span><span class="v">{{ publicRule.runtime ?? '—' }}</span></div>
              <div class="kv"><span class="k">时限 / 内存</span><span class="v">{{ publicRule.timeoutSeconds ?? '—' }}s · {{ publicRule.memoryMiB ?? '—' }} MiB</span></div>
              <div class="kv"><span class="k">用例数</span><span class="v">{{ publicRule.testCount ?? '—' }}</span></div>
              <template v-if="publicRule.questions && publicRule.questions.length > 0">
                <div v-for="q in publicRule.questions" :key="q.id" class="kv">
                  <span class="k">{{ q.id }}</span>
                  <span class="v">{{ q.type }} · 单位「{{ q.unit ?? '' }}」 · 权重 {{ q.weight ?? '—' }}</span>
                </div>
              </template>
              <div v-if="publicRule.commitment" class="kv"><span class="k">commitment</span><span class="v">{{ publicRule.commitment }}</span></div>
            </div>

            <div v-if="privateView" style="border:1px solid var(--hairline-dark);background:var(--paper-2);padding:10px 14px;max-width:720px">
              <div class="hint" style="color:var(--seal)">私有配置 · 仅此作者视图可见，勿外传</div>
              <pre style="font-family:var(--mono);font-size:var(--text-small);margin-top:6px;white-space:pre-wrap">{{ JSON.stringify(privateView, null, 2) }}</pre>
            </div>
          </div>

          <!-- 人工评测模式 -->
          <div v-else class="notice">
            {{ modeLabel }}由人工评审完成，无需配置判题内容，可直接提交审核；
            评分维度请在「任务定义」页签维护（权重总和 100）。
          </div>

        </div>
        </fieldset>
      </template>
    </template>

    <BDialog v-if="staleViewOpen && draftPending" title="过期暂存内容（只读）" @close="staleViewOpen = false">
      <p class="hint" style="margin-bottom:10px">暂存于 {{ draftSavedAt }}，此后服务端已有更新。请人工核对并摘取需要的内容，不能直接恢复。</p>
      <pre style="max-height:320px;overflow:auto;border:1px solid var(--hairline-dark);background:var(--paper-2);padding:10px 14px;font-family:var(--mono);font-size:var(--text-meta);white-space:pre-wrap;overflow-wrap:anywhere">{{ staleJson }}</pre>
      <template #foot>
        <button class="btn" @click="staleViewOpen = false">关闭</button>
        <button class="btn seal" @click="staleViewOpen = false; discardDraft()">丢弃此暂存</button>
      </template>
    </BDialog>

    <BDialog v-if="leaveConfirmOpen" danger title="离开未保存的编辑" @close="decideLeave(false)">
      当前基准的修改尚未保存，离开将丢失这些内容。
      <template #foot>
        <button class="btn" @click="decideLeave(false)">继续编辑</button>
        <button class="btn seal" @click="decideLeave(true)">放弃并离开</button>
      </template>
    </BDialog>
  </BPage>
</template>

<style scoped>
.plain-fieldset { border: 0; padding: 0; margin: 0; min-width: 0; }
.workflow { list-style: none; padding: 0; display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); margin-bottom: 22px; border: 1px solid var(--hairline-dark); background: var(--card); }
.workflow li { display: flex; gap: 12px; align-items: center; padding: 12px 16px; border-right: 1px solid var(--hairline); position: relative; }
.workflow li:last-child { border-right: 0; }
.workflow li b { display: block; font-family: var(--serif); }
.workflow li small { font-family: var(--mono); font-size: var(--text-meta); color: var(--ink-3); }
.wf-no { flex: none; display: grid; place-items: center; width: 30px; height: 30px; border-radius: 50%; border: 1.5px solid var(--hairline-dark); font-family: var(--mono); color: var(--ink-3); transition: all var(--dur-slow) var(--ease-press); }
.workflow li.done .wf-no { background: var(--olive); border-color: var(--olive); color: var(--paper); }
.workflow li.current .wf-no { border-color: var(--seal); color: var(--seal); transform: scale(1.1); box-shadow: 0 0 0 4px var(--seal-soft); }
.workflow li.current::after { content: ""; position: absolute; left: 0; right: 0; bottom: -1px; height: 3px; background: var(--seal); }
@media (max-width: 760px) { .workflow { grid-template-columns: minmax(0, 1fr); } .workflow li { border-right: 0; border-bottom: 1px solid var(--hairline); } }
</style>
