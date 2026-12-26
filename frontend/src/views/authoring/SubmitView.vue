<script setup lang="ts">
/**
 * 提交向导（/versions/:id/submit）。流程按交接手册 §5「上传作品」：
 * - 按 output.kind 分派：TEXT 填 textContent；FILES/STATIC_SITE 先传 POST /assets 拿 assetId；
 *   评测模式 MATH_STRUCTURED 时 textContent 为逐题 JSON（先取公开 question IDs 动态生成表单）。
 * - 必填仅作品内容，模型与运行信息选填；供应商/工具/耗时/Token 等运行信息折叠为选填，
 *   未提供的数字/布尔一律序列化为 null（三态），不默认 0/false 伪造已知事实。
 * - 成果来源记为上传者声明；平台不提供受控运行选项。
 * - POST 提交自动携带稳定 Idempotency-Key：key 存于组件状态，同一表单会话的重试复用同一 key 与正文，
 *   仅提交成功或手动「重置」才更换（界面上不展示密钥本身）。
 * - 明确确认后可直接创建并发布，也可只存草稿；创建/发布各自保留幂等重试语义。
 */
import { computed, nextTick, onUnmounted, ref, shallowRef, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { ApiError, idempotencyKey, type BodyOf } from '@/lib/client';
import { createRequestGate } from '@/lib/reqseq';
import { useUnsavedGuard } from '@/lib/unsaved';
import { getGrader, getVersion } from '@/lib/api/versions';
import { createSubmission, sealSubmission } from '@/lib/api/submissions';
import { isUploadCancelled, uploadWithProgress, type UploadStatus } from '@/lib/upload';
import { useFormDraft } from '@/lib/drafts';
import { formatDateTime } from '@/lib/format';
import type { AssetView, PublicGraderConfig, SubmissionView, VersionView } from '@/lib/types';
import { DOMAIN_META, EVALUATION_MODE_LABELS, type DomainKey } from '@/lib/labels';
import { OUTPUT_KIND_LABELS } from './spec-shared';
import { useCatalogStore } from '@/stores/catalog';
import { useToastStore } from '@/stores/toast';
import { stampSeal } from '@/lib/seal';
import { BActionBar, BDialog, BDomainMark, BErrorPlate, BFileDrop, BFormSection, BLoadingPlate, BPage, BPageHeader, BStepRail } from '@/components/bureau';
import ModelPicker from '@/components/ModelPicker.vue';
import ImageSetUploader from '@/components/ImageSetUploader.vue';
import VisionAnswerForm from '@/components/VisionAnswerForm.vue';
import type { ModelIdentityView } from '@/lib/api/modelIdentities';

const route = useRoute();
const router = useRouter();
const catalog = useCatalogStore();
const toast = useToastStore();
const versionId = computed(() => String(route.params.id ?? ''));

const version = ref<VersionView | null>(null);
const loading = ref(true);
const error = ref<ApiError | null>(null);

const loadGate = createRequestGate();
onUnmounted(() => loadGate.invalidate());

/** 当前表单状态所属的版本 id；仅版本切换时完整重置，同版本「再试一次」重载不丢编辑。 */
const loadedFor = ref('');

/** 版本切换（A→B）时的完整重置：作答、run 声明、资产、提交回执、幂等键全部清掉，
 *  用户确认放弃后不会把 A 的内容或回执带进 B。 */
function resetForVersionSwitch(): void {
  resetConfirmOpen.value = false;
  sealConfirmOpen.value = false;
  idemKey.value = idempotencyKey();
  pendingBody.value = null;
  created.value = null;
  sealed.value = false;
  fieldErrors.value = {};
  textContent.value = '';
  assetId.value = null;
  assetName.value = '';
  assetPreview.value = null; lastFile.value = null;
  uploadSequence++; uploadCancel.value?.();
  uploading.value = false; uploadCancel.value = null;
  questionRows.value = [];
  publicGrader.value = null;
  run.value = emptyRun();
  modelIdentityId.value = null;
  selectedOfficialName.value = '';
  dirty.value = false;
}

async function load(): Promise<void> {
  const seq = loadGate.next();
  const vid = versionId.value;
  if (loadedFor.value && loadedFor.value !== vid) resetForVersionSwitch();
  loadedFor.value = vid;
  loading.value = true;
  error.value = null;
  try {
    const v = (await getVersion(vid)) ?? null;
    if (!loadGate.isCurrent(seq) || versionId.value !== vid) return;
    version.value = v;
    if (isMathStructured.value) await loadQuestions(vid, seq);
    if (!loadGate.isCurrent(seq) || versionId.value !== vid) return;
    dirty.value = false;
  } catch (e) {
    if (!loadGate.isCurrent(seq) || versionId.value !== vid) return;
    error.value = e instanceof ApiError ? e : new ApiError(0, 'NETWORK', '暂时无法连接服务，请稍后重试。');
  } finally {
    if (loadGate.isCurrent(seq) && versionId.value === vid) loading.value = false;
  }
}

/* ---- 未保存离开提醒：填写了内容但尚未成功提交时，离开需确认；
   草稿已保存（created）或已发布后离开不拦截。 ---- */
const dirty = ref(false);
const publishing = ref(false);
const anyBusy = computed(() => submitting.value || uploading.value || sealing.value || publishing.value);
const { confirmOpen: leaveConfirmOpen, decide: decideLeave } = useUnsavedGuard(dirty, anyBusy);
/* 表单锁定不含上传中：上传期间「取消」按钮必须可点击；文件输入框自身以 uploading 禁用。 */
const formLocked = computed(() => submitting.value || sealing.value || publishing.value || !!pendingBody.value);

const outputKind = computed(() => version.value?.spec?.output.kind ?? 'TEXT');
const evalMode = computed(() => version.value?.spec?.evaluation.mode ?? '');
const isMathStructured = computed(() => evalMode.value === 'MATH_STRUCTURED');
const runnable = computed(() => version.value?.spec?.kind !== 'EXTERNAL_INDEX');
const needsExecution = computed(() => ['HIDDEN_TESTS', 'HTTP_TESTS'].includes(evalMode.value));
const executionOffline = computed(() => needsExecution.value && catalog.codeExecutionOffline);

/* ---- TEXT 作答 ---- */
const textContent = ref('');

/* ---- MATH_STRUCTURED：公开题目 → 逐题表单 ---- */
const publicGrader = ref<PublicGraderConfig | null>(null);

interface QuestionRow {
  id: string;
  type?: string;
  unit?: string;
  absoluteTolerance?: string;
  relativeTolerance?: string;
  answer: string;
  answerUnit: string;
}
const questionRows = ref<QuestionRow[]>([]);

/** 独立 await 的题目读取必须校验请求序号与版本：旧成功/失败都不得污染另一个版本的表单。 */
async function loadQuestions(vid: string, seq: number): Promise<void> {
  try {
    const grader = (await getGrader(vid)) ?? null;
    if (!loadGate.isCurrent(seq) || versionId.value !== vid) return;
    publicGrader.value = grader;
    questionRows.value = (publicGrader.value?.questions ?? [])
      .filter((q) => !!q.id)
      .map((q) => ({
        id: q.id ?? '',
        ...(q.type ? { type: q.type as string } : {}),
        ...(q.unit !== undefined ? { unit: q.unit } : {}),
        ...(q.absoluteTolerance !== undefined ? { absoluteTolerance: q.absoluteTolerance } : {}),
        ...(q.relativeTolerance !== undefined ? { relativeTolerance: q.relativeTolerance } : {}),
        answer: '',
        answerUnit: q.unit ?? '',
      }));
  } catch (e) {
    if (!loadGate.isCurrent(seq) || versionId.value !== vid) return;
    if (!(e instanceof ApiError && e.isNotFound)) toast.error(e, '读取公开题目失败');
  }
}

const mathJson = computed(() => {
  const out: Record<string, { answer: string; unit: string }> = {};
  for (const row of questionRows.value) {
    out[row.id] = { answer: row.answer, unit: row.answerUnit };
  }
  return JSON.stringify(out);
});

/* ---- FILES / STATIC_SITE：XHR 真实进度上传，可取消；文件名以后端返回为准 ---- */
const assetId = ref<string | null>(null);
const assetName = ref('');
const assetPreview = ref<AssetView['preview'] | null>(null);
const lastFile = shallowRef<File | null>(null);
let uploadSequence = 0;
const uploading = ref(false);
const uploadPercent = ref(0);
const uploadStage = ref<UploadStatus>('uploading');
const uploadCancel = ref<(() => void) | null>(null);

async function upload(ev: Event): Promise<void> {
  const file = (ev.target as HTMLInputElement).files?.[0];
  (ev.target as HTMLInputElement).value = '';
  if (!file) return;
  lastFile.value = file;
  assetPreview.value = null;
  await sendFile(file);
}

async function chooseEntry(ev: Event): Promise<void> {
  const entrypoint = (ev.target as HTMLSelectElement).value;
  if (entrypoint && lastFile.value && !uploading.value) await sendFile(lastFile.value, entrypoint);
}

async function sendFile(file: File, entrypoint?: string): Promise<void> {
  const seq = ++uploadSequence;
  assetId.value = null; assetName.value = '';
  if (file.size > 50 * 1024 * 1024) {
    toast.push('error', '文件超过 50 MiB 上限。ZIP 另限 256 项、展开 50 MiB。');
    return;
  }
  uploading.value = true;
  uploadPercent.value = 0;
  uploadStage.value = 'uploading';
  const handle = uploadWithProgress(file, 'SUBMISSION', {
    entrypoint,
    onProgress: (percent, status) => { if (seq === uploadSequence) { uploadPercent.value = percent; uploadStage.value = status; } },
  });
  uploadCancel.value = handle.cancel;
  try {
    const asset = await handle.promise;
    if (seq !== uploadSequence) return;
    assetId.value = asset?.id ?? null;
    assetName.value = asset?.filename ?? file.name;
    assetPreview.value = asset?.preview ?? null;
    toast.ok(`文件已上传：${assetName.value}`);
  } catch (e) {
    if (seq !== uploadSequence) return;
    if (isUploadCancelled(e)) {
      toast.push('info', '已取消上传。注意：取消前服务器可能已收到部分或全部内容。');
    } else {
      toast.error(e, '产物上传失败');
    }
  } finally {
    if (seq === uploadSequence) { uploading.value = false; uploadCancel.value = null; }
  }
}
onUnmounted(() => { uploadSequence++; uploadCancel.value?.(); lastFile.value = null; });

/* ---- 运行声明：仅模型名必填，其余选填且初始为「未提供」（null/空） ----
   v-model.number 清空时为 ''；提交前统一序列化为 null，只有填写了才校验范围。 ---- */
interface RunForm {
  model: string;
  reasoningEffort: string;
  provider: string;
  harness: string;
  harnessVersion: string;
  attempts: number | '' | null;
  humanEdited: boolean | null;
  networkUsed: boolean | null;
  durationSeconds: number | '' | null;
  totalTokens: number | '' | null;
  notes: string;
}

function emptyRun(): RunForm {
  return {
    model: '', reasoningEffort: '', provider: '', harness: '', harnessVersion: '',
    attempts: null, humanEdited: null, networkUsed: null,
    durationSeconds: null, totalTokens: null, notes: '',
  };
}

const run = ref<RunForm>(emptyRun());

const numOrNull = (v: number | '' | null): number | null => (v === '' || v === null ? null : v);

/** 序列化 run：空字符串/空数字 → null；不补默认值。 */
function runPayload() {
  return {
    model: run.value.model.trim() || null,
    reasoningEffort: (run.value.reasoningEffort ?? '').trim() || null,
    provider: run.value.provider.trim() || null,
    harness: run.value.harness.trim() || null,
    harnessVersion: run.value.harnessVersion.trim() || null,
    attempts: numOrNull(run.value.attempts),
    humanEdited: run.value.humanEdited,
    networkUsed: run.value.networkUsed,
    durationSeconds: numOrNull(run.value.durationSeconds),
    totalTokens: numOrNull(run.value.totalTokens),
    notes: run.value.notes.trim() || null,
  };
}

/* ---- 关联模型身份（可选）：目录选择一次即填正式名并关联 ID；随后手改名称
   与所选档案不符时自动解除关联，防止迟到/不匹配的身份污染成绩归属。 ---- */
const modelIdentityId = ref<string | null>(null);
const selectedOfficialName = ref('');

function onModelSelected(m: ModelIdentityView): void {
  selectedOfficialName.value = m.displayName ?? '';
  if (selectedOfficialName.value) run.value.model = selectedOfficialName.value;
}

watch(() => run.value.model, (v) => {
  if (modelIdentityId.value && selectedOfficialName.value && v.trim() !== selectedOfficialName.value) {
    modelIdentityId.value = null;
  }
});
watch(modelIdentityId, (v) => { if (!v) selectedOfficialName.value = ''; });

/* ---- 提交：稳定幂等键，重试复用同一 key 与正文 ---- */
const idemKey = ref(idempotencyKey());
const submitting = ref(false);
const created = ref<SubmissionView | null>(null);
const sealing = ref(false);
const sealed = ref(false);
const pendingBody = ref<BodyOf<'/api/v1/versions/{versionId}/submissions', 'post'> | null>(null);
/** 字段级校验错误：键对应字段（run.model / textContent / assetId / answer.{题号}），渲染在各字段下方。 */
const fieldErrors = ref<Record<string, string>>({});

const resetConfirmOpen = ref(false);

/* ---- 本地暂存：仅保存在此设备；键含版本 id，只对同版本恢复；
   不持久化幂等键与 pendingBody（提交重试语义仍由组件状态负责）；提交成功即清除。 ---- */
interface SubmitDraftData {
  textContent: string;
  assetId: string | null;
  assetName: string;
  assetPreview?: AssetView['preview'] | null;
  run: RunForm;
  questionAnswers: { id: string; answer: string; answerUnit: string }[];
  modelIdentityId: string | null;
  selectedOfficialName: string;
}
const draftScope = computed(() => `submit:${versionId.value}`);
const { pending: draftPending, takePending: takeDraft, discardPending: discardDraft, clear: clearDraft } =
  useFormDraft<SubmitDraftData>(
    draftScope,
    () => ({
      textContent: textContent.value,
      assetId: assetId.value,
      assetName: assetName.value,
      assetPreview: assetPreview.value,
      run: { ...run.value },
      questionAnswers: questionRows.value.map((r) => ({ id: r.id, answer: r.answer, answerUnit: r.answerUnit })),
      modelIdentityId: modelIdentityId.value,
      selectedOfficialName: selectedOfficialName.value,
    }),
    [textContent, assetId, assetName, assetPreview, run, questionRows, modelIdentityId, selectedOfficialName],
    { enabled: () => dirty.value && !created.value },
  );
const draftSavedAt = computed(() => (draftPending.value ? formatDateTime(new Date(draftPending.value.savedAt).toISOString()) : ''));

function restoreDraft(): void {
  const d = takeDraft();
  if (!d) return;
  textContent.value = d.textContent ?? '';
  assetId.value = d.assetId ?? null;
  assetName.value = d.assetName ?? '';
  assetPreview.value = d.assetPreview ?? null;
  /* 先身份与正式名再 run：run.model 监听在校验名称不符时会解除身份关联。 */
  modelIdentityId.value = d.modelIdentityId ?? null;
  selectedOfficialName.value = d.selectedOfficialName ?? '';
  if (d.run && typeof d.run === 'object') run.value = { ...emptyRun(), ...d.run };
  const answers = new Map((d.questionAnswers ?? []).map((a) => [a.id, a]));
  for (const row of questionRows.value) {
    const a = answers.get(row.id);
    if (a) { row.answer = a.answer; row.answerUnit = a.answerUnit; }
  }
  toast.push('info', '已恢复本地暂存的内容（尚未提交到服务器）。');
}

function resetForm(): void {
  if (submitting.value || sealing.value || uploading.value) return;
  if (dirty.value || (pendingBody.value && !created.value)) { resetConfirmOpen.value = true; return; }
  doReset();
}

function doReset(): void {
  resetConfirmOpen.value = false;
  idemKey.value = idempotencyKey();
  pendingBody.value = null;
  created.value = null;
  sealed.value = false;
  fieldErrors.value = {};
  textContent.value = '';
  assetId.value = null;
  assetName.value = '';
  assetPreview.value = null; lastFile.value = null;
  modelIdentityId.value = null;
  for (const row of questionRows.value) row.answer = '';
  dirty.value = false;
  clearDraft();
  toast.push('info', '已重置：提交标识已更换，可提交新一份成果。');
}

/** 逐项校验：一次收集全部问题，落到对应字段下方展示。 */
function validateFields(): boolean {
  const fe: Record<string, string> = {};
  const attempts = numOrNull(run.value.attempts);
  if (attempts !== null && (!Number.isInteger(attempts) || attempts < 1 || attempts > 10000))
    fe['run.attempts'] = '尝试次数须为 1–10000 的整数。';
  const duration = numOrNull(run.value.durationSeconds);
  if (duration !== null && (!Number.isInteger(duration) || duration < 0 || duration > 604800))
    fe['run.durationSeconds'] = '耗时须为 0–604800 的整数秒；未知可留空。';
  const tokens = numOrNull(run.value.totalTokens);
  if (tokens !== null && (!Number.isInteger(tokens) || tokens < 0 || tokens > 100000000))
    fe['run.totalTokens'] = '总 Token 须为 0–100000000 的整数；未知可留空。';
  if (outputKind.value === 'TEXT') {
    if (isMathStructured.value) {
      if (questionRows.value.length === 0) fe.math = '公开题目读取为空，暂不能提交。';
      for (const row of questionRows.value) {
        if (!row.answer.trim()) fe[`answer.${row.id}`] = '此题答案必填（字符串，小数/分数照录）。';
      }
    } else if (!textContent.value.trim()) {
      fe.textContent = '请填写作答正文。';
    }
  } else if (!assetId.value) {
    fe.assetId = '请先上传产物文件。';
  } else if (outputKind.value === 'STATIC_SITE' && assetPreview.value && assetPreview.value.status !== 'READY') {
    fe.assetId = assetPreview.value.message ?? '请先选择或提供可展示的网页入口。';
  }
  fieldErrors.value = fe;
  return Object.keys(fe).length === 0;
}

async function submit(): Promise<void> {
  if (submitting.value || uploading.value || created.value) return;
  if (pendingBody.value) { await sendPending(); return; }
  if (!version.value?.manifestHash) {
    toast.push('error', '此基准尚未发布定稿，暂不能提交。');
    return;
  }
  if (!validateFields()) {
    toast.push('error', '提交未通过校验，请逐项核对下方标红字段。');
    return;
  }
  const body = {
    manifestHash: version.value.manifestHash,
    run: runPayload(),
    modelIdentityId: modelIdentityId.value,
    associateModel: !!run.value.model.trim(),
    ...(outputKind.value === 'TEXT'
      ? { textContent: isMathStructured.value ? mathJson.value : textContent.value }
      : { assetId: assetId.value }),
  };
  /* 深拷贝冻结正文：重试必须复用完全相同的正文与提交标识。 */
  pendingBody.value = JSON.parse(JSON.stringify(body));
  await sendPending();
}

async function sendPending(): Promise<void> {
  if (!pendingBody.value || submitting.value) return;
  const vid = versionId.value;
  submitting.value = true;
  try {
    const s = (await createSubmission(vid, pendingBody.value, idemKey.value)) ?? null;
    // 在途响应回来时版本已切换：结果不得写进新版本的表单
    if (versionId.value !== vid) return;
    created.value = s;
    sealed.value = s?.status === 'SEALED';
    dirty.value = false;
    clearDraft();
    if (!publishing.value) toast.ok(sealed.value ? '这份作品已经发布。' : '草稿已保存，尚未公开。可现在发布，也可到“我的作品”继续。');
  } catch (e) {
    if (e instanceof ApiError && [400, 401, 403, 404, 413, 429].includes(e.status)) {
      pendingBody.value = null;
      idemKey.value = idempotencyKey();
    }
    if (e instanceof ApiError && e.isConflict) {
      toast.error(new ApiError(e.status, e.code, '冲突：相同内容的作品已提交，或版本状态不允许提交。', e.requestId));
    } else if (e instanceof ApiError && e.isFieldError && e.fields) {
      fieldErrors.value = { ...fieldErrors.value, ...e.fields };
      toast.push('error', Object.values(e.fields).join('；'), e.requestId);
    } else if (e instanceof ApiError && e.isRateLimited) {
      toast.error(e, '提交过频，请稍候再试');
    } else {
      toast.error(e, '提交失败——重试将复用同一提交标识与正文');
    }
  } finally {
    submitting.value = false;
  }
}

const sealConfirmOpen = ref(false);

async function seal(): Promise<void> {
  if (!created.value?.id || sealing.value || sealed.value) return;
  const vid = versionId.value;
  sealing.value = true;
  try {
    const s = await sealSubmission(created.value.id);
    if (versionId.value !== vid) return;
    created.value = s ?? created.value;
    sealed.value = true;
    toast.ok('作品已发布，所有人都可以查看。');
    void nextTick(() => stampSeal({ text: '已发布', sub: 'PUBLISHED', anchor: document.querySelector('.result-block') ?? document.querySelector('#sec-publish') }));
  } catch (e) {
    toast.error(e, '发布失败（可安全重试，不会重复发布）');
  } finally {
    sealing.value = false;
  }
}

function askPublish(): void {
  if (anyBusy.value) return;
  if (!created.value && !pendingBody.value && !validateFields()) {
    toast.push('error', '请先填写模型名和作品内容，再发布。');
    return;
  }
  sealConfirmOpen.value = true;
}

async function publish(): Promise<void> {
  if (anyBusy.value) return;
  publishing.value = true;
  try {
    if (!created.value) await submit();
    if (created.value?.id && !sealed.value) await seal();
  } finally {
    publishing.value = false;
    sealConfirmOpen.value = false;
  }
}

const domainMeta = computed(() => DOMAIN_META[(version.value?.spec?.category ?? '') as DomainKey]);

/* 填写动作置脏（sync：load() 内的程序性重置先置脏、随后被 load 末尾复位） */
watch([textContent, assetId, run, questionRows, modelIdentityId], () => {
  if (!created.value) dirty.value = true;
}, { deep: true, flush: 'sync' });

// 立即调用必须放在所有被 load() 使用的 ref 初始化之后。
watch(() => route.params.id, () => void load(), { immediate: true });

/* ---- 分节状态（步骤导轨与分节标记）：只读表单现状，不改变校验规则 ---- */
const contentDone = computed(() => {
  if (evalMode.value === 'IMAGE_ANSWERS' || (outputKind.value === 'TEXT' && !isMathStructured.value)) return !!textContent.value.trim();
  if (isMathStructured.value) return questionRows.value.length > 0 && questionRows.value.every((r) => !!r.answer?.trim());
  return !!assetId.value;
});
const contentError = computed(() => !!(fieldErrors.value.textContent || fieldErrors.value.assetId || fieldErrors.value.math || Object.keys(fieldErrors.value).some((k) => k.startsWith('answer.'))));
const contentState = computed(() => (contentError.value ? 'error' : contentDone.value || created.value ? 'done' : 'todo'));
const modelState = computed(() => (fieldErrors.value['run.model'] || ['run.reasoningEffort', 'run.attempts', 'run.durationSeconds', 'run.totalTokens'].some((k) => fieldErrors.value[k]) ? 'error' : 'done'));
const contentHint = computed(() => {
  if (isMathStructured.value) return `逐题填写答案（共 ${questionRows.value.length} 题），系统组装为 JSON 提交。`;
  if (outputKind.value === 'TEXT') return '粘贴或撰写作答正文。';
  if (outputKind.value === 'IMAGE_SET') return '上传模型生成的图片组。';
  return '上传作品文件（HTML 或 ZIP）。';
});
const railSteps = computed(() => [
  { id: 'sec-content', label: '作品内容', state: contentState.value as 'todo' | 'done' | 'error' },
  { id: 'sec-model', label: '模型', state: modelState.value as 'todo' | 'done' | 'error' },
  { id: 'sec-publish', label: created.value ? '提交结果' : '提交与发布', state: (sealed.value ? 'done' : 'todo') as 'todo' | 'done' },
]);
const crumbs = computed(() => [
  { label: '基准库', to: '/explore' },
  ...(version.value?.slug ? [{ label: version.value.spec?.title ?? version.value.slug, to: { name: 'benchmark-version', params: { slug: version.value.slug, number: version.value.number } } }] : []),
  { label: '提交作品' },
]);
</script>

<template>
  <BPage class="editor-page">
    <BLoadingPlate v-if="loading" shape="lines" :count="6" label="正在读取基准" />

    <BErrorPlate v-else-if="error" :error="error" @retry="load" />

    <template v-else-if="version">
      <BPageHeader :crumbs="crumbs" title="提交作品" :lede="`${version.spec?.title ?? ''} · v${version.number}`">
        <template #eyebrow><BDomainMark v-if="domainMeta" :category="version.spec?.category" /><span>{{ EVALUATION_MODE_LABELS[evalMode] ?? evalMode }} · {{ OUTPUT_KIND_LABELS[outputKind] ?? outputKind }}</span></template>
      </BPageHeader>

      <div v-if="!runnable" class="notice seal">
        这是外部基准的收录页面，请回到基准详情按原站说明执行测试。
      </div>
      <div v-else-if="version.status !== 'PUBLISHED'" class="notice seal">
        此基准尚未发布（当前状态 {{ version.status }}），暂不能提交。
      </div>

      <template v-else>
        <div class="notice">
          评测方式：<b>{{ EVALUATION_MODE_LABELS[evalMode] ?? evalMode }}</b> · 提交格式 {{ OUTPUT_KIND_LABELS[outputKind] ?? outputKind }}。
          只需填写模型名与作品内容，运行信息选填。
        </div>
        <div v-if="executionOffline" class="notice">
          ◌ 等待执行节点：代码判题队列当前无在线 worker，成果可先发布排队，节点上线后自动判题。
        </div>

        <div v-if="draftPending && !created" class="notice draft-notice">
          <span>发现 {{ draftSavedAt }} 的本地暂存（仅保存在此设备，未上传服务器）。</span>
          <button type="button" class="btn sm" @click="restoreDraft">恢复草稿</button>
          <button type="button" class="btn sm" @click="discardDraft">丢弃</button>
        </div>

        <div class="form-layout">
          <BStepRail :steps="railSteps" title="提交步骤" />
          <div class="form-main">
            <fieldset v-if="!created" :disabled="formLocked" class="plain-fieldset">
              <!-- ① 作品内容 -->
              <BFormSection id="sec-content" no="一" title="作品内容" :description="contentHint" :state="contentState">
                <!-- TEXT -->
                <VisionAnswerForm v-if="evalMode === 'IMAGE_ANSWERS'" :version-id="versionId" v-model="textContent" />
                <div v-else-if="outputKind === 'TEXT' && !isMathStructured" class="form-field">
                  <label for="sub-text-content">作答正文</label>
                  <textarea id="sub-text-content" v-model="textContent" rows="12"></textarea>
                  <div class="hint text-count">{{ textContent.length }} 字符</div>
                  <div v-if="fieldErrors.textContent" class="err">{{ fieldErrors.textContent }}</div>
                </div>

                <!-- MATH_STRUCTURED 逐题表单 -->
                <div v-else-if="isMathStructured">
                  <div v-if="questionRows.length === 0" class="notice">公开题目读取为空或尚未配置，请稍后再试。</div>
                  <div v-if="fieldErrors.math" class="err" style="margin-bottom:10px">{{ fieldErrors.math }}</div>
                  <div class="question-grid">
                    <div v-for="row in questionRows" :key="row.id" class="question-card" :class="{ answered: !!row.answer?.trim() }">
                      <div class="q-head"><b>题 {{ row.id }}</b><span class="prov">{{ row.type ?? '—' }} · 容差 abs {{ row.absoluteTolerance ?? '0' }} · rel {{ row.relativeTolerance ?? '0' }}</span></div>
                      <div class="form-field">
                        <label :for="`sub-answer-${row.id}`">答案（字符串，小数/分数照录，防精度丢失）</label>
                        <input :id="`sub-answer-${row.id}`" v-model="row.answer" placeholder="如 1/2 或 1.25">
                        <div v-if="fieldErrors[`answer.${row.id}`]" class="err">{{ fieldErrors[`answer.${row.id}`] }}</div>
                      </div>
                      <div class="form-field" style="margin-bottom:0">
                        <label :for="`sub-unit-${row.id}`">单位（须精确匹配「{{ row.unit ?? '' }}」，不做暗含换算）</label>
                        <input :id="`sub-unit-${row.id}`" v-model="row.answerUnit" :placeholder="row.unit || '无单位留空'">
                      </div>
                    </div>
                  </div>
                  <details class="fold" style="margin-top:14px">
                    <summary>组装预览（提交内容为 JSON）</summary>
                    <div class="fold-body"><pre class="json-preview">{{ mathJson }}</pre></div>
                  </details>
                </div>

                <!-- IMAGE_SET -->
                <div v-else-if="outputKind === 'IMAGE_SET'" class="form-field">
                  <label>模型图片作品</label>
                  <ImageSetUploader purpose="SUBMISSION" :context-key="versionId" :disabled="formLocked" @busy="uploading = $event" @reset="assetId = null" @complete="assetId = $event.id ?? null; assetName = $event.filename ?? ''" />
                  <div v-if="fieldErrors.assetId" class="err">{{ fieldErrors.assetId }}</div>
                </div>

                <!-- FILES / STATIC_SITE -->
                <div v-else class="form-field">
                  <label for="sub-asset-file">作品文件</label>
                  <BFileDrop
                    id="sub-asset-file"
                    :disabled="uploading || formLocked"
                    :label="assetId ? `已上传：${assetName}（可重新选择替换）` : '拖入 HTML 或 ZIP，或选择文件'"
                    hint="原文件完整保留；≤50 MiB，ZIP ≤256 项、展开 ≤50 MiB。"
                    @change="upload"
                  />
                  <div v-if="uploading" class="up-progress" role="status">
                    <div class="up-bar"><div class="up-fill" :style="{ width: uploadPercent + '%' }"></div></div>
                    <span class="hint">{{ uploadStage === 'processing' ? '服务器处理中…' : `已上传 ${uploadPercent}%` }}</span>
                    <button type="button" class="btn sm" :disabled="!uploading" @click="uploadCancel?.()">取消</button>
                  </div>
                  <div v-if="outputKind === 'STATIC_SITE'" class="hint" style="margin-top:6px">可直接上传 HTML 或原始 ZIP，系统会识别文件夹内的网页；有多个入口时可在下方选择。</div>
                  <div v-if="fieldErrors.assetId" class="err">{{ fieldErrors.assetId }}</div>
                  <div v-if="assetId" class="notice olive uploaded" style="margin-top:10px">已上传：{{ assetName }}</div>
                  <div v-if="assetPreview && assetId" class="notice" style="margin-top:10px;overflow-wrap:anywhere">
                    <p style="margin:0">{{ assetPreview.message }}</p>
                    <p v-if="assetPreview.entrypoint" class="hint" style="margin:6px 0 0">网页入口：{{ assetPreview.entrypoint }}</p>
                    <template v-if="assetPreview.status === 'CHOOSE_ENTRY'">
                      <label for="sub-entrypoint" style="margin-top:10px;display:block">选择展示的网页</label>
                      <select id="sub-entrypoint" class="field-input" :disabled="uploading || formLocked || !lastFile" @change="chooseEntry">
                        <option value="">请选择网页入口</option>
                        <option v-for="entry in assetPreview.candidates" :key="entry" :value="entry">{{ entry }}</option>
                      </select>
                      <p v-if="!lastFile" class="hint">请重新选择原 ZIP 文件，即可选择入口。</p>
                    </template>
                  </div>
                </div>
              </BFormSection>

              <!-- ② 模型（选填） -->
              <BFormSection id="sec-model" no="二" title="模型" description="型号、推理强度与运行信息均可选填，上传后可在网站补全。" :state="modelState">
                <div class="form-field">
                    <label for="sub-run-model">模型名（选填）</label>
                    <ModelPicker :allow-unlinked="false" v-model:name="run.model" v-model:model-id="modelIdentityId" :disabled="formLocked || !!created" @selected="onModelSelected" />
                    <div class="hint">输入时自动匹配模型档案，新型号可直接填写。暂时不清楚可留空。</div>
                    <div v-if="fieldErrors['run.model']" class="err">{{ fieldErrors['run.model'] }}</div>
                </div>

                <div class="form-field" style="margin-top:16px">
                  <label for="sub-run-reasoning">推理强度（选填）</label>
                  <input id="sub-run-reasoning" v-model.trim="run.reasoningEffort" maxlength="80" list="sub-reasoning-options" placeholder="如 high；不了解或未设置可留空">
                  <datalist id="sub-reasoning-options"><option value="low" /><option value="medium" /><option value="high" /><option value="xhigh" /><option value="max" /><option value="ultra" /></datalist>
                  <div class="hint">填写生成作品时实际使用的设置，也支持模型自己的档位名称。留空记为「未提供」。</div>
                  <div v-if="fieldErrors['run.reasoningEffort']" class="err">{{ fieldErrors['run.reasoningEffort'] }}</div>
                </div>

                <!-- 运行信息（选填）：折叠；未提供一律序列化为 null -->
                <details class="fold">
                  <summary>运行信息（选填）· 供应商 / 工具 / 尝试 / 耗时 / Token / 备注</summary>
                  <div class="fold-body">
                    <p class="hint" style="margin-top:0">运行信息选填；完整填写后可按相同条件参与排行。未提供的项目如实显示「未提供」，不会按默认值记录。</p>
                    <div class="form-grid">
                      <div class="form-field">
                        <label for="sub-run-provider">供应商</label>
                        <input id="sub-run-provider" v-model.trim="run.provider" placeholder="如 aliyun / 自托管">
                      </div>
                      <div class="form-field">
                        <label for="sub-run-harness">Agent / 工具名称</label>
                        <input id="sub-run-harness" v-model.trim="run.harness" placeholder="如 manual-copy / 自研工具">
                      </div>
                      <div class="form-field">
                        <label for="sub-run-version">工具版本</label>
                        <input id="sub-run-version" v-model.trim="run.harnessVersion" placeholder="如 1.0.0">
                      </div>
                      <div class="form-field">
                        <label for="sub-run-attempts">尝试次数</label>
                        <input id="sub-run-attempts" v-model.number="run.attempts" type="number" min="1" placeholder="未提供">
                        <div v-if="fieldErrors['run.attempts']" class="err">{{ fieldErrors['run.attempts'] }}</div>
                      </div>
                      <div class="form-field">
                        <label for="sub-run-duration">实际耗时（秒）</label>
                        <input id="sub-run-duration" v-model.number="run.durationSeconds" type="number" min="0" placeholder="未提供">
                        <div v-if="fieldErrors['run.durationSeconds']" class="err">{{ fieldErrors['run.durationSeconds'] }}</div>
                      </div>
                      <div class="form-field">
                        <label for="sub-run-tokens">总 Token</label>
                        <input id="sub-run-tokens" v-model.number="run.totalTokens" type="number" min="0" placeholder="未提供">
                        <div v-if="fieldErrors['run.totalTokens']" class="err">{{ fieldErrors['run.totalTokens'] }}</div>
                      </div>
                      <div class="form-field">
                        <label for="sub-run-human">人工改动</label>
                        <select id="sub-run-human" v-model="run.humanEdited">
                          <option :value="null">未提供</option>
                          <option :value="true">是</option>
                          <option :value="false">否</option>
                        </select>
                      </div>
                      <div class="form-field">
                        <label for="sub-run-network">联网</label>
                        <select id="sub-run-network" v-model="run.networkUsed">
                          <option :value="null">未提供</option>
                          <option :value="true">是</option>
                          <option :value="false">否</option>
                        </select>
                      </div>
                    </div>
                    <div class="form-field" style="margin-bottom:0">
                      <label for="sub-run-notes">备注</label>
                      <textarea id="sub-run-notes" v-model="run.notes" rows="3" placeholder="过程补充说明；未知消耗留空即如实显示「未提供」"></textarea>
                    </div>
                  </div>
                </details>
              </BFormSection>
            </fieldset>

            <!-- ③ 提交与发布 -->
            <BFormSection id="sec-publish" no="三" :title="created ? '提交结果' : '提交与发布'" :state="sealed ? 'done' : 'todo'" :description="created ? '' : '发布后其他用户可以查看作品。暂不公开时，选择“只保存草稿”。'">
              <p v-if="pendingBody && !created && !submitting" class="notice">上次提交结果尚未确认，原文已锁定。重试会复用相同正文与提交标识；也可到“我的作品”核对记录。</p>

              <div v-if="created" class="result-block" :class="{ sealed }">
                <h3 class="result-title">{{ sealed ? '作品已公开发布' : '草稿已保存，尚未公开' }}</h3>
                <p class="prov">{{ created.run?.model }} · {{ version.spec?.title }}</p>
                <p>{{ sealed ? '其他用户现在可以查看作品。评分和投票会逐步积累，发布不代表已经获得模型排名。' : '内容已保留。可以继续发布，或稍后从“我的作品”回来操作。' }}</p>
                <div class="action-row" style="margin-top:14px">
                  <button v-if="!sealed" type="button" class="btn seal" :disabled="anyBusy" @click="askPublish">发布作品</button>
                  <button type="button" class="btn" :disabled="anyBusy" @click="router.push({ name: 'submission-detail', params: { id: created.id } })">{{ sealed ? '查看作品' : '查看草稿' }}</button>
                  <button type="button" class="btn" :disabled="anyBusy" @click="router.push({ name: 'me-submissions' })">我的作品</button>
                  <RouterLink v-if="sealed" class="btn" :to="{ name: 'benchmark-version', params: { slug: version.slug, number: version.number } }">回到基准看其他作品</RouterLink>
                  <button type="button" class="btn" :disabled="anyBusy" @click="resetForm">再提交一份</button>
                </div>
              </div>
              <p v-else class="hint">准备好后使用页面底部的操作条发布或保存草稿。</p>
            </BFormSection>

            <BActionBar v-if="!created" label="提交操作">
              <button type="button" class="btn seal" :class="{ busy: publishing }" :disabled="anyBusy" @click="askPublish">{{ publishing ? '发布中…' : pendingBody ? '重试并发布作品' : '发布作品' }}</button>
              <button type="button" class="btn" :class="{ busy: submitting && !publishing }" :disabled="anyBusy" @click="submit">{{ submitting ? '保存中…' : pendingBody ? '重试保存草稿' : '只保存草稿' }}</button>
              <button type="button" class="btn ghost" :disabled="anyBusy" @click="resetForm">重置表单</button>
              <span class="hint">{{ railSteps.filter((s) => s.state === 'done').length }} / 2 项必填已完成</span>
            </BActionBar>
          </div>
        </div>
      </template>
    </template>

    <BDialog v-if="resetConfirmOpen" title="确认重置" @close="resetConfirmOpen = false">
      <template v-if="pendingBody && !created">上次提交结果尚未确认。重置后可能产生第二份作品；建议先重试原提交，或到“我的作品”核对记录。</template>
      <template v-else>重置会清空尚未保存的作品内容。要保留这些内容，请取消并选择“只保存草稿”。</template>
      <template #foot>
        <button type="button" class="btn" @click="resetConfirmOpen = false">取消</button>
        <button type="button" class="btn seal" @click="doReset">确认重置</button>
      </template>
    </BDialog>

    <BDialog v-if="sealConfirmOpen" :busy="anyBusy" danger title="确认发布" @close="sealConfirmOpen = false">
      发布后作品立即公开，正文与附件不可再改；如需修改，请新建作品提交。
      <template #foot>
        <button type="button" class="btn" :disabled="anyBusy" @click="sealConfirmOpen = false">取消</button>
        <button type="button" class="btn seal" :disabled="anyBusy" @click="publish">{{ anyBusy ? '发布中…' : '确认发布' }}</button>
      </template>
    </BDialog>

    <BDialog v-if="leaveConfirmOpen" danger title="离开未提交的作答" @close="decideLeave(false)">
      已填写的内容尚未提交成功，离开将丢失这些内容。
      <template #foot>
        <button type="button" class="btn" @click="decideLeave(false)">继续填写</button>
        <button type="button" class="btn seal" @click="decideLeave(true)">放弃并离开</button>
      </template>
    </BDialog>
  </BPage>
</template>

<style scoped>
.plain-fieldset { border: 0; padding: 0; margin: 0; min-width: 0; }
.draft-notice { display: flex; flex-wrap: wrap; align-items: center; gap: 8px 12px; }
.text-count { text-align: right; }
.question-grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(min(100%, 340px), 1fr)); gap: 14px; }
.question-card { border: 1px solid var(--hairline-dark); background: var(--paper); padding: 14px 16px; border-left: 3px solid var(--hairline-dark); transition: border-color var(--dur-base); }
.question-card.answered { border-left-color: var(--olive); }
.q-head { display: flex; flex-wrap: wrap; gap: 4px 12px; align-items: baseline; margin-bottom: 10px; }
.q-head b { font-family: var(--serif); }
.json-preview { margin: 0; border: 1px solid var(--hairline-dark); background: var(--paper-2); padding: 10px 14px; font-family: var(--mono); font-size: var(--text-small); white-space: pre-wrap; }
.uploaded { animation: ink-rise var(--dur-slow) var(--ease-out-emphasis); }
.result-block { border: 1px solid var(--hairline-dark); background: var(--paper); padding: 16px 18px; max-width: 760px; }
.result-block.sealed { border-color: var(--seal); border-left: 3px solid var(--seal); }
.result-title { font-family: var(--serif); font-size: var(--text-emphasis); margin-bottom: 4px; }
</style>
