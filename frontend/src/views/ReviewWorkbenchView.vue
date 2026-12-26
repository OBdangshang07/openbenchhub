<script setup lang="ts">
/**
 * 评审工作台：GET /me/review-assignments 列表；进入评审后按版本 criterion 动态生成量表。
 * HUMAN_RUBRIC：每项 score 0–100 + evidence 必填，完整覆盖才允许提交；
 * UNVERIFIABLE：ratings={}、score=null；note 恒为必填（后端 @NotBlank）。
 * 已评审可「修正评分」：POST /evaluations/{id}/corrections，旧记录保留、current 标记转移。
 */
import { computed, onUnmounted, ref, watch } from 'vue';
import { ApiError, type Page } from '@/lib/client';
import { createRequestGate } from '@/lib/reqseq';
import { myReviewAssignments } from '@/lib/api/me';
import { getSubmission } from '@/lib/api/submissions';
import { getVersion } from '@/lib/api/versions';
import { listEvaluations, submitReview, correctEvaluation } from '@/lib/api/evaluations';
import { getEvidence } from '@/lib/api/evidence';
import type { EvidenceView } from '@/lib/types';
import CitationReview from './submission/CitationReview.vue';
import type { AssignmentView, BlindArtifact, Criterion, EvaluationView, RubricInput, SubmissionView, VersionView } from '@/lib/types';
import { reading, statusStamp } from '@/lib/labels';
import { formatDateTime, shortId } from '@/lib/format';
import { useToastStore } from '@/stores/toast';
import { BEmptyPlate, BErrorPlate, BLedgerTable, BLoadingPlate, BOdometer, BPage, BPageHeader, BPager, BStamp, BSubmissionPane } from '@/components/bureau';
import { asRubricDetails, methodLabel } from './submission/details';
import EvalDetails from './submission/EvalDetails.vue';

const toast = useToastStore();

/* ---- 分配列表 ---- */
const page = ref(0);
const data = ref<Page<AssignmentView> | null>(null);
const loading = ref(true);
const error = ref<ApiError | null>(null);
const listGate = createRequestGate();
const subjectGate = createRequestGate();
const evidenceGate = createRequestGate();
onUnmounted(() => { listGate.invalidate(); subjectGate.invalidate(); evidenceGate.invalidate(); });

async function loadList(): Promise<void> {
  const seq = listGate.next();
  loading.value = true;
  error.value = null;
  try {
    const res = await myReviewAssignments({ page: page.value, size: 20 });
    if (!listGate.isCurrent(seq)) return;
    data.value = {
      items: res?.items ?? [],
      page: res?.page ?? 0,
      size: res?.size ?? 20,
      totalElements: res?.totalElements ?? 0,
      totalPages: res?.totalPages ?? 0,
    };
  } catch (e) {
    if (!listGate.isCurrent(seq)) return;
    error.value = e instanceof ApiError ? e : new ApiError(0, 'NETWORK', '暂时无法连接服务，请稍后重试。');
    data.value = null;
  } finally {
    if (listGate.isCurrent(seq)) loading.value = false;
  }
}

watch(page, () => void loadList(), { immediate: true });

const ASSIGNMENT_STAMPS: Record<string, { variant: 'sealed' | 'pending' | 'draft' | 'ok'; text: string }> = {
  ASSIGNED: { variant: 'pending', text: '待评审' },
  COMPLETED: { variant: 'ok', text: '已评审' },
  CANCELLED: { variant: 'draft', text: '已取消' },
};
const assignmentStamp = (s: string | undefined) => ASSIGNMENT_STAMPS[s ?? ''] ?? statusStamp(s);

/* ---- 进入评审 ---- */
const active = ref<AssignmentView | null>(null);
const subject = ref<SubmissionView | null>(null);
const subjectVersion = ref<VersionView | null>(null);
const subjectEvaluations = ref<EvaluationView[]>([]);
const subjectLoading = ref(false);
const subjectEvidence = ref<EvidenceView | null>(null);
const evidenceError = ref<unknown>(null);
async function loadEvidence(): Promise<void> {
  const seq = evidenceGate.next();
  evidenceError.value = null;
  try {
    const ev = await getEvidence(active.value?.submissionId ?? '');
    if (!evidenceGate.isCurrent(seq)) return;
    subjectEvidence.value = ev ?? null;
  } catch (e) {
    if (!evidenceGate.isCurrent(seq)) return;
    subjectEvidence.value = null;
    if (!(e instanceof ApiError && e.isNotFound)) { evidenceError.value = e; toast.error(e, '研究证据读取失败'); }
  }
}

const criteria = computed<Criterion[]>(() => subjectVersion.value?.spec?.evaluation.criteria ?? []);
const rubricMode = computed(() => subjectVersion.value?.spec?.evaluation.mode === 'HUMAN_RUBRIC');

/** 评审对象的只读内容（iframe 沙箱 / KaTeX 文本 / 纯文件降级），打开分配时才加载。 */
const subjectArtifact = computed<BlindArtifact | null>(() => {
  const s = subject.value;
  if (!s) return null;
  return {
    textContent: s.textContent ?? null,
    previewUrl: s.previewUrl ?? null,
    downloadableFileOnly: !s.textContent && !s.previewUrl && !!s.asset,
  };
});

/** 我此前提交的当前有效量表评测（用于修正评分；归属由后端校验，403 时友好提示）。 */
const myCurrentEvaluation = computed<EvaluationView | null>(
  () => subjectEvaluations.value.find((e) => e.current && e.authoredByMe && e.method === 'HUMAN_RUBRIC_V1') ?? null,
);

async function open(a: AssignmentView): Promise<void> {
  const seq = subjectGate.next();
  evidenceGate.next(); // 作废旧窗格可能在途的证据读取
  active.value = a;
  subject.value = null;
  subjectVersion.value = null;
  subjectEvaluations.value = [];
  subjectEvidence.value = null;
  evidenceError.value = null;
  subjectLoading.value = true;
  try {
    const sub = await getSubmission(a.submissionId ?? '');
    if (!subjectGate.isCurrent(seq)) return;
    subject.value = sub ?? null;
    if (sub?.versionId) {
      const v = await getVersion(sub.versionId);
      if (!subjectGate.isCurrent(seq)) return;
      subjectVersion.value = v ?? null;
    }
    const evals = await listEvaluations(a.submissionId ?? '');
    if (!subjectGate.isCurrent(seq)) return;
    subjectEvaluations.value = evals ?? [];
    if (subjectVersion.value?.spec?.category === 'RESEARCH') await loadEvidence();
    if (!subjectGate.isCurrent(seq)) return;
    resetForm(myCurrentEvaluation.value ? 'correct' : 'review');
  } catch (e) {
    if (!subjectGate.isCurrent(seq)) return;
    if (e instanceof ApiError && e.isForbidden) toast.push('error', '无权查看此作品（不能自评）', e.requestId);
    else toast.error(e, '调取评审对象失败');
    active.value = null;
  } finally {
    if (subjectGate.isCurrent(seq)) subjectLoading.value = false;
  }
}

function close(): void {
  active.value = null;
}

/* ---- 量表表单（评审 / 修正共用） ---- */
type FormMode = 'review' | 'correct';
const formMode = ref<FormMode>('review');
const formStatus = ref<RubricInput['status']>('COMPLETED');
const formNote = ref('');
const formRatings = ref<Record<string, { score: number | null; evidence: string }>>({});
const submitting = ref(false);

function resetForm(mode: FormMode): void {
  formMode.value = mode;
  formStatus.value = 'COMPLETED';
  formNote.value = '';
  formRatings.value = {};
  // 修正模式用当前有效评测的 details 预填
  const prior = mode === 'correct' && myCurrentEvaluation.value ? asRubricDetails(myCurrentEvaluation.value.details) : null;
  if (prior) {
    formStatus.value = prior.status;
    formNote.value = prior.note;
  }
  for (const c of criteria.value) {
    formRatings.value[c.id] = {
      score: prior?.ratings[c.id]?.score ?? null,
      evidence: prior?.ratings[c.id]?.evidence ?? '',
    };
  }
}

const formComplete = computed(() => {
  if (formStatus.value === 'UNVERIFIABLE') return formNote.value.trim().length > 0;
  if (!formNote.value.trim()) return false;
  return criteria.value.every((c) => {
    const r = formRatings.value[c.id];
    return r && r.score !== null && r.score >= 0 && r.score <= 100 && r.evidence.trim().length > 0;
  });
});

async function submit(): Promise<void> {
  const a = active.value;
  if (!a || submitting.value) return;
  if (!formComplete.value) {
    toast.push('error', '请完成所有评分项（每项 0–100 分并附依据），并填写评审说明');
    return;
  }
  submitting.value = true;
  try {
    const body: RubricInput =
      formStatus.value === 'UNVERIFIABLE'
        ? { status: 'UNVERIFIABLE', ratings: {}, note: formNote.value }
        : {
            status: 'COMPLETED',
            ratings: Object.fromEntries(
              criteria.value.map((c) => [
                c.id,
                { score: formRatings.value[c.id]!.score!, evidence: formRatings.value[c.id]!.evidence },
              ]),
            ),
            note: formNote.value,
          };
    if (formMode.value === 'correct') {
      if (!myCurrentEvaluation.value?.id) throw new ApiError(0, 'NO_CURRENT', '找不到可修正的当前有效评测记录');
      await correctEvaluation(myCurrentEvaluation.value.id, body);
      toast.ok('修正已提交：旧记录保留，current 标记已转移');
    } else {
      await submitReview(a.submissionId ?? '', body);
      toast.ok('评审已提交');
    }
    await loadList();
    await open(a);
  } catch (e) {
    if (e instanceof ApiError && e.isForbidden) {
      toast.push('error', '服务器拒绝：不能自评，或此评测记录非你所提交', e.requestId);
    } else if (e instanceof ApiError && e.isConflict) {
      toast.push('error', `提交冲突：${e.message}`, e.requestId);
    } else {
      toast.error(e, '提交失败');
    }
  } finally {
    submitting.value = false;
  }
}
</script>

<template>
  <BPage>
    <BPageHeader compact eyebrow="个人中心 · 评测与运行" title="评审工作台" lede="受分配的人工评分在此办理。评分项须逐项给分并附证据；无法核验者记 UNVERIFIABLE，不留分数。旧评审以修正追加，原档保留。">
      <template #meta><span>在办分配 <b><BOdometer :value="data?.totalElements ?? null" /></b></span></template>
    </BPageHeader>

    <BLoadingPlate v-if="loading" />

    <BErrorPlate v-else-if="error" :error="error" @retry="loadList" />

    <BEmptyPlate v-else-if="!data || data.items.length === 0" title="暂无数据" detail="暂无分配给你的评审任务。" />

    <template v-else>
      <BLedgerTable>
        <template #head>
          <tr><th>作品标识</th><th>期限</th><th>状态</th><th></th></tr>
        </template>
        <tr v-for="a in data.items" :key="a.id">
          <td>
            <RouterLink :to="{ name: 'submission-detail', params: { id: a.submissionId } }" class="mono">
              {{ shortId(a.submissionId) }}
            </RouterLink>
          </td>
          <td class="prov">{{ formatDateTime(a.dueAt) }}</td>
          <td><BStamp :variant="assignmentStamp(a.status).variant" :text="assignmentStamp(a.status).text" /></td>
          <td>
            <button class="btn" :disabled="a.status === 'CANCELLED'" @click="open(a)">
              {{ a.status === 'COMPLETED' ? '修正评分' : '进入评审' }}
            </button>
          </td>
        </tr>
      </BLedgerTable>

      <BPager v-if="data.totalPages > 1" :page="page" :has-more="page + 1 < data.totalPages" :loading="loading" @update:page="page = $event" />
    </template>

    <!-- 评审面板 -->
    <template v-if="active">
      <div class="catalogue-rule"><span class="label">办理中 · {{ shortId(active.submissionId) }}</span><div class="line"></div></div>

      <BLoadingPlate v-if="subjectLoading" label="调取评审对象" />

      <template v-else-if="subject">
        <div class="aside-block" style="background:var(--card)">
          <h4>评审对象</h4>
          <div class="kv"><span class="k">题目</span><span class="v">{{ subjectVersion?.spec?.title ?? '—' }} · v{{ subjectVersion?.number ?? '—' }}</span></div>
          <div class="kv"><span class="k">评测方式</span><span class="v">{{ subjectVersion?.spec?.evaluation.mode ?? '—' }}</span></div>
          <div class="kv">
            <span class="k">作品</span>
            <span class="v">
              <RouterLink :to="{ name: 'submission-detail', params: { id: subject.id } }">{{ shortId(subject.id) }} · 在新页打开 →</RouterLink>
            </span>
          </div>
        </div>

        <BSubmissionPane :artifact="subjectArtifact" :image-asset-id="subject?.asset?.imageSet ? subject.asset.id : undefined" image-originals fullscreen-enabled :height="420" />

        <div v-if="!rubricMode" class="notice">
          此版本的评测方式为 {{ subjectVersion?.spec?.evaluation.mode }}，并非 HUMAN_RUBRIC 人工评分；后端将拒绝量表提交。
        </div>

        <!-- 已有评测（我的当前有效记录供修正定位） -->
        <template v-if="subjectEvaluations.length">
          <div class="catalogue-rule"><span class="label">此作品现有评测</span><div class="line"></div></div>
          <BLedgerTable>
            <template #head>
              <tr><th>方法</th><th>状态</th><th>分数</th><th>时点</th><th>效力</th></tr>
            </template>
            <tr v-for="e in subjectEvaluations" :key="e.id">
              <td>{{ methodLabel(e.method) }}</td>
              <td><BStamp :variant="statusStamp(e.status).variant" :text="statusStamp(e.status).text" /></td>
              <td><span class="reading" :class="{ none: e.score == null }">{{ reading(e.score) }}</span></td>
              <td class="prov">{{ formatDateTime(e.createdAt) }}</td>
              <td><span v-if="e.current" class="stamp ok">当前有效</span><span v-else class="stamp draft">历史记录</span></td>
            </tr>
          </BLedgerTable>
          <details v-if="myCurrentEvaluation" style="margin:10px 0">
            <summary class="prov" style="cursor:pointer">当前有效评分明细（修正以此为基础）</summary>
            <EvalDetails :evaluation="myCurrentEvaluation" :criteria="criteria" />
          </details>
        </template>

        <template v-if="subjectVersion?.spec?.category === 'RESEARCH'">
          <BEmptyPlate v-if="evidenceError" title="证据读取失败"><button class="btn" @click="loadEvidence">重新读取证据</button></BEmptyPlate>
          <CitationReview v-else-if="subjectEvidence && subject.id" :key="subject.id" :submission-id="subject.id" :evidence="subjectEvidence" @changed="loadEvidence" />
          <p v-else class="notice">作品尚未提交研究证据，暂不能提交引用核查。</p>
        </template>
        <!-- 量表表单 -->
        <div class="form-block" style="max-width:760px" v-if="rubricMode">
          <h2>{{ formMode === 'correct' ? '修正评分' : '人工评分' }}</h2>
          <div v-if="formMode === 'correct'" class="notice">
            修正将生成新记录并转移 current 标记；<b>旧评审保留存查，不会被删除</b>。
          </div>

          <div class="form-field">
            <label>评审结论</label>
            <div class="drawer-filters" style="margin-bottom:0">
              <button class="tab-chip" :class="{ active: formStatus === 'COMPLETED' }" @click="formStatus = 'COMPLETED'">可核验 · 给分</button>
              <button class="tab-chip" :class="{ active: formStatus === 'UNVERIFIABLE' }" @click="formStatus = 'UNVERIFIABLE'">UNVERIFIABLE · 无法核验</button>
            </div>
            <p v-if="formStatus === 'UNVERIFIABLE'" class="hint">无法核验时量表留空（ratings={}）、不记分数（score=null），仅保存说明。</p>
          </div>

          <template v-if="formStatus === 'COMPLETED'">
            <div v-for="c in criteria" :key="c.id" class="aside-block" style="background:var(--card)">
              <h4>{{ c.label }}<span class="prov" style="margin-left:8px">权重 {{ c.weight }}</span></h4>
              <p v-if="c.description" class="prov" style="margin-bottom:8px">{{ c.description }}</p>
              <div class="form-field">
                <label :for="`rw-score-${c.id}`">评分（0–100）</label>
                <input
                  :id="`rw-score-${c.id}`"
                  type="number" min="0" max="100" step="1"
                  :value="formRatings[c.id]?.score ?? ''"
                  @input="formRatings[c.id]!.score = ($event.target as HTMLInputElement).value === '' ? null : Number(($event.target as HTMLInputElement).value)"
                >
              </div>
              <div class="form-field" style="margin-bottom:0">
                <label :for="`rw-evidence-${c.id}`">证据（必填）</label>
                <textarea :id="`rw-evidence-${c.id}`" v-model="formRatings[c.id]!.evidence" rows="2"></textarea>
              </div>
            </div>
          </template>

          <div class="form-field">
            <label for="rw-note">评审说明（必填）</label>
            <textarea id="rw-note" v-model="formNote" rows="3"></textarea>
          </div>

          <div style="display:flex;gap:10px;align-items:center">
            <button class="btn seal" :disabled="!formComplete || submitting" @click="submit">
              {{ submitting ? '提交中…' : formMode === 'correct' ? '提交评分修正' : '提交评分' }}
            </button>
            <button class="btn" :disabled="submitting" @click="close">关闭</button>
            <span v-if="!formComplete" class="prov">请为每个评分项填写分数和依据，然后提交</span>
          </div>
        </div>
      </template>
    </template>
  </BPage>
</template>
