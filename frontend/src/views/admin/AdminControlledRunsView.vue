<script setup lang="ts">
/**
 * 平台运行：发起（POST /admin/controlled-runs，附 Idempotency-Key）、
 * 列表（GET /me/controlled-runs，我发起的）、详情（GET /controlled-runs/{id}）、
 * 取消（POST /controlled-runs/{id}/cancel，仅 QUEUED/RUNNING）。
 * 当前 Harness 为 SINGLE_RESPONSE_NO_TOOLS_V1：一次 Responses 调用，不用浏览器/Shell/多轮。
 * reservedTokens 为预留额度：消耗未知者记「—」，未评分时显示“—”；异常/中断可能保留预留。
 * 辅助评语（POST /admin/submissions/{id}/auxiliary-judgements）仅建议文字，不进入正式分数。
 */
import { computed, onMounted, onUnmounted, ref } from 'vue';
import { ApiError, idempotencyKey, type Page } from '@/lib/client';
import { createRequestGate } from '@/lib/reqseq';
import { adminAuxiliaryJudgement, adminStartControlledRun } from '@/lib/api/admin';
import { cancelControlledRun, getControlledRun } from '@/lib/api/controlled-runs';
import { myControlledRuns } from '@/lib/api/me';
import { listModels } from '@/lib/api/models';
import { listHarnesses } from '@/lib/api/harnesses';
import { listSuites } from '@/lib/api/suites';
import type { ControlledRunView, HarnessView, ModelView, SuiteView } from '@/lib/types';
import { statusStamp } from '@/lib/labels';
import { formatDateTime, shortId } from '@/lib/format';
import { useCatalogStore } from '@/stores/catalog';
import { useToastStore } from '@/stores/toast';
import { BDialog, BEmptyPlate, BErrorPlate, BIdCell, BLedgerTable, BLoadingPlate, BPage, BPageHeader, BPager, BStamp } from '@/components/bureau';
import AdminLayout from './AdminLayout.vue';

const toast = useToastStore();
const catalog = useCatalogStore();

/* ---- 能力发现：供应商未配置时给空状态，不隐藏说明 ---- */
const providerReady = computed(() => catalog.capability('controlledModelRuns')?.enabled === true);
const auxReady = computed(() => catalog.capability('auxiliaryJudge')?.enabled === true);

/* ---- 目录（下拉数据源） ---- */
const models = ref<ModelView[]>([]);
const harnesses = ref<HarnessView[]>([]);
const suites = ref<SuiteView[]>([]);
const catalogError = ref<ApiError | null>(null);
const catalogGate = createRequestGate();

async function loadCatalogs(): Promise<void> {
  const seq = catalogGate.next();
  catalogError.value = null;
  try {
    const [m, h, s] = await Promise.all([listModels(), listHarnesses(), listSuites({ page: 0, size: 100 })]);
    if (!catalogGate.isCurrent(seq)) return;
    models.value = (m ?? []).filter((x) => x.enabled);
    harnesses.value = h ?? [];
    suites.value = (s?.items ?? []).filter((suite) => suite.definition?.rankingEnabled !== false);
  } catch (e) {
    if (!catalogGate.isCurrent(seq)) return;
    catalogError.value = e instanceof ApiError ? e : new ApiError(0, 'NETWORK', '网络不可达');
  }
}

/* ---- 发起表单 ---- */
const suiteId = ref('');
const modelId = ref('');
const harnessId = ref('');
const startBusy = ref(false);
const startErr = ref('');
/** 幂等键：表单内容变更或成功后更换；失败重试复用同一键与正文。 */
let idem = idempotencyKey();

function touchForm(): void {
  idem = idempotencyKey();
}

async function submitRun(): Promise<void> {
  if (startBusy.value) return;
  if (!suiteId.value || !modelId.value || !harnessId.value) {
    startErr.value = '请选择测试集、模型和运行配置。';
    return;
  }
  startErr.value = '';
  startBusy.value = true;
  try {
    const view = await adminStartControlledRun(
      { suiteId: suiteId.value, modelId: modelId.value, harnessId: harnessId.value },
      idem,
    );
    idem = idempotencyKey();
    toast.ok(`平台运行已发起（${shortId(view?.id)}）。不会自动重试可能已计费的模型请求。`);
    if (view) await openDetail(view.id ?? '');
    await loadRuns();
  } catch (e) {
    toast.error(e, '发起失败——若重试，将复用同一幂等键与正文');
  } finally {
    startBusy.value = false;
  }
}

/* ---- 列表 ---- */
const data = ref<Page<ControlledRunView> | null>(null);
const loading = ref(true);
const error = ref<ApiError | null>(null);
const page = ref(0);
const runsGate = createRequestGate();
const detailGate = createRequestGate();
onUnmounted(() => { catalogGate.invalidate(); runsGate.invalidate(); detailGate.invalidate(); });

async function loadRuns(): Promise<void> {
  const seq = runsGate.next();
  loading.value = true;
  error.value = null;
  try {
    const res = await myControlledRuns({ page: page.value, size: 20 });
    if (!runsGate.isCurrent(seq)) return;
    data.value = {
      items: res?.items ?? [],
      page: res?.page ?? 0,
      size: res?.size ?? 20,
      totalElements: res?.totalElements ?? 0,
      totalPages: res?.totalPages ?? 0,
    };
  } catch (e) {
    if (!runsGate.isCurrent(seq)) return;
    error.value = e instanceof ApiError ? e : new ApiError(0, 'NETWORK', '暂时无法连接服务，请稍后重试。');
    data.value = null;
  } finally {
    if (runsGate.isCurrent(seq)) loading.value = false;
  }
}

onMounted(() => {
  void loadRuns();
  void loadCatalogs();
});

function goto(p: number): void {
  page.value = p;
  void loadRuns();
}

function modelLabel(id: string | undefined): string {
  const m = models.value.find((x) => x.id === id);
  return m ? `${m.displayName}（${m.provider}/${m.modelKey}）` : shortId(id);
}

function harnessLabel(id: string | undefined): string {
  const h = harnesses.value.find((x) => x.id === id);
  return h ? `${h.name} · ${h.revision}` : shortId(id);
}

function suiteLabel(id: string | undefined): string {
  const s = suites.value.find((x) => x.id === id);
  return s ? `${s.title}（${s.slug} v${s.number}）` : shortId(id);
}

/* ---- 详情 ---- */
const detail = ref<ControlledRunView | null>(null);
const detailLoading = ref(false);

async function openDetail(id: string): Promise<void> {
  const seq = detailGate.next();
  detailLoading.value = true;
  try {
    const d = await getControlledRun(id);
    if (!detailGate.isCurrent(seq)) return;
    detail.value = d ?? null;
  } catch (e) {
    if (!detailGate.isCurrent(seq)) return;
    toast.error(e, '详情调取失败');
  } finally {
    if (detailGate.isCurrent(seq)) detailLoading.value = false;
  }
}

async function refreshDetail(): Promise<void> {
  if (detail.value?.id) await openDetail(detail.value.id);
}

/* ---- 取消 ---- */
const cancelling = ref<ControlledRunView | null>(null);
const cancelAck = ref(false);
const cancelBusy = ref(false);

function openCancel(r: ControlledRunView): void {
  cancelling.value = r;
  cancelAck.value = false;
}

async function submitCancel(): Promise<void> {
  const r = cancelling.value;
  if (!r?.id || cancelBusy.value) return;
  if (!cancelAck.value) {
    toast.error(new Error('请先勾选确认。'));
    return;
  }
  cancelBusy.value = true;
  try {
    await cancelControlledRun(r.id);
    toast.ok('运行已取消。进行中的供应商调用可能仍已计费，预留额度或保留。');
    cancelling.value = null;
    if (detail.value?.id === r.id) await refreshDetail();
    await loadRuns();
  } catch (e) {
    toast.error(e, '取消失败');
  } finally {
    cancelBusy.value = false;
  }
}

/* ---- 辅助评语（仅建议文字，不进入正式分数） ---- */
const auxSubmissionId = ref('');
const auxModelId = ref('');
const auxBusy = ref(false);

function openAux(subId: string): void {
  auxSubmissionId.value = subId;
  auxModelId.value = models.value[0]?.id ?? '';
}

const auxDialogOpen = ref(false);

async function submitAux(): Promise<void> {
  if (auxBusy.value) return;
  if (!auxSubmissionId.value || !auxModelId.value) {
    toast.error(new Error('请选择辅助评语的模型。'));
    return;
  }
  auxBusy.value = true;
  try {
    const view = await adminAuxiliaryJudgement(auxSubmissionId.value, { modelId: auxModelId.value });
    toast.ok(`辅助评语等待执行（${statusStamp(view?.status).text}）。仅建议文字，不进入正式分数。`);
    auxDialogOpen.value = false;
  } catch (e) {
    toast.error(e, '辅助评语请求失败');
  } finally {
    auxBusy.value = false;
  }
}

/** 分数展示：null 记「—」，未评分时显示“—”。 */
function reading(v: number | null | undefined): string {
  return v === null || v === undefined ? '—' : String(v);
}
</script>

<template>
  <BPage>
    <AdminLayout>
      <BPageHeader compact eyebrow="管理后台 · 平台运行" title="平台运行" />

      <div class="notice">
        当前运行配置为 <code>SINGLE_RESPONSE_NO_TOOLS_V1</code>：一次 Responses 调用，可生成文本、单 HTML 或源码 JSON，
        不使用浏览器、Shell 或多轮 Agent；需要联网的基准不适配。预算按输入 token 计数与输出上限先行预留；
        异常、取消或中断可能保留 reservedTokens，未知消耗记「—」，未评分时显示“—”。
      </div>

      <!-- 发起 -->
      <div class="form-block" style="max-width:560px">
        <h2>发起平台运行</h2>
        <BEmptyPlate v-if="!providerReady" title="暂无数据" style="margin-bottom:14px">
          尚未配置模型供应商。请先在服务端配置供应商凭据，再发起平台运行。
        </BEmptyPlate>
        <template v-else>
          <BEmptyPlate v-if="catalogError" title="目录调取失败" style="margin-bottom:14px">
            {{ catalogError.message }}
            <br><br>
            <button class="btn" @click="loadCatalogs">再试一次</button>
          </BEmptyPlate>
          <BEmptyPlate
            v-else-if="suites.length === 0 || models.length === 0 || harnesses.length === 0"
            title="暂无数据"
            style="margin-bottom:14px"
          >
            请先发布测试集并注册模型和运行配置（见测试集 / 模型管理 / 运行配置）。
          </BEmptyPlate>
          <template v-else>
            <div class="form-field">
              <label>测试集 · suiteId</label>
              <select v-model="suiteId" :disabled="startBusy" style="width:100%" @change="touchForm">
                <option value="" disabled>请选择已发布测试集</option>
                <option v-for="s in suites" :key="s.id" :value="s.id">{{ s.title }}（{{ s.slug }} v{{ s.number }}）</option>
              </select>
            </div>
            <div class="form-field">
              <label>模型 · modelId</label>
              <select v-model="modelId" :disabled="startBusy" style="width:100%" @change="touchForm">
                <option value="" disabled>请选择模型</option>
                <option v-for="m in models" :key="m.id" :value="m.id">{{ m.displayName }}（{{ m.provider }}/{{ m.modelKey }}）</option>
              </select>
            </div>
            <div class="form-field">
              <label>运行配置 · harnessId</label>
              <select v-model="harnessId" :disabled="startBusy" style="width:100%" @change="touchForm">
                <option value="" disabled>请选择运行配置</option>
                <option v-for="h in harnesses" :key="h.id" :value="h.id">{{ h.name }} · {{ h.revision }}</option>
              </select>
              <div class="hint">附 Idempotency-Key 发起；失败重试复用同一键与正文，不会自动重试可能已计费的请求。</div>
            </div>
            <div v-if="startErr" class="form-field"><span class="err">{{ startErr }}</span></div>
            <button class="btn seal" :disabled="startBusy" @click="submitRun">
              {{ startBusy ? '提交中…' : '发起' }}
            </button>
          </template>
        </template>
      </div>

      <div class="catalogue-rule">
        <span class="label">Runs · 我发起的运行</span><div class="line"></div>
      </div>

      <BLoadingPlate v-if="loading" />

      <BErrorPlate v-else-if="error" :error="error" @retry="loadRuns" />

      <BEmptyPlate v-else-if="!data || data.items.length === 0" title="暂无数据" detail="暂无平台运行记录。" />

      <template v-else>
        <BLedgerTable>
          <template #head>
            <tr><th>运行</th><th>测试集</th><th>模型</th><th>运行配置</th><th>发起于</th><th>状态</th><th></th></tr>
          </template>
          <tr v-for="r in data.items" :key="r.id">
            <td class="mono" style="font-size:var(--text-meta)"><BIdCell v-if="r.id" :id="r.id" /><template v-else>—</template></td>
            <td style="font-size:var(--text-small)">{{ suiteLabel(r.suiteId) }}</td>
            <td style="font-size:var(--text-small)">{{ modelLabel(r.modelId) }}</td>
            <td style="font-size:var(--text-small)">{{ harnessLabel(r.harnessId) }}</td>
            <td class="mono" style="font-size:var(--text-meta)">{{ formatDateTime(r.createdAt) }}</td>
            <td><BStamp :variant="statusStamp(r.status).variant">{{ statusStamp(r.status).text }}</BStamp></td>
            <td style="white-space:nowrap">
              <button class="btn sm" style="margin-right:6px" @click="openDetail(r.id!)">详情</button>
              <button
                v-if="r.status === 'QUEUED' || r.status === 'RUNNING'"
                class="btn sm"
                @click="openCancel(r)"
              >取消</button>
            </td>
          </tr>
        </BLedgerTable>

        <template v-if="data.totalPages > 1">
          <BPager :page="data.page" :has-more="data.page + 1 < data.totalPages" :loading="loading" @update:page="goto" />
          <p class="prov" style="text-align:center;margin-top:6px">共 {{ data.totalElements }} 条</p>
        </template>
      </template>

      <!-- 详情面板 -->
      <template v-if="detail">
        <div class="catalogue-rule">
          <span class="label">Detail · 运行详情 {{ shortId(detail.id) }}</span><div class="line"></div>
        </div>
        <div class="aside-block">
          <div class="kv"><span class="k">运行 ID</span><span class="v">{{ detail.id }}</span></div>
          <div class="kv"><span class="k">测试集</span><span class="v">{{ suiteLabel(detail.suiteId) }}</span></div>
          <div class="kv"><span class="k">模型</span><span class="v">{{ modelLabel(detail.modelId) }}</span></div>
          <div class="kv"><span class="k">运行配置</span><span class="v">{{ harnessLabel(detail.harnessId) }}</span></div>
          <div class="kv"><span class="k">状态</span><span class="v"><BStamp :variant="statusStamp(detail.status).variant">{{ statusStamp(detail.status).text }}</BStamp></span></div>
        </div>
        <p style="font-size:var(--text-meta);color:var(--ink-3);margin-bottom:10px">
          COMPLETED 表示生成阶段完成，代码判题 / 人工评审可能仍在等待。消耗未知者记「—」；reservedTokens 为预留额度，非实际消耗。
          <button type="button" class="linklike" @click="refreshDetail">刷新</button>
          <span v-if="detailLoading" class="mono"> · 加载中…</span>
        </p>
        <BLedgerTable>
          <template #head>
            <tr><th>版本</th><th>状态</th><th>作品</th><th>输入 tokens</th><th>输出 tokens</th><th>预留 tokens</th><th>失因</th><th></th></tr>
          </template>
          <tr v-for="it in detail.items ?? []" :key="it.id">
            <td class="mono" style="font-size:var(--text-meta)">{{ shortId(it.versionId) }}</td>
            <td><BStamp :variant="statusStamp(it.status).variant">{{ statusStamp(it.status).text }}</BStamp></td>
            <td>
              <RouterLink
                v-if="it.submissionId"
                :to="{ name: 'submission-detail', params: { id: it.submissionId } }"
                class="mono"
                style="font-size:var(--text-meta);color:var(--seal)"
              >{{ shortId(it.submissionId) }}</RouterLink>
              <span v-else class="mono" style="font-size:var(--text-meta);color:var(--ink-3)">—</span>
            </td>
            <td class="mono" style="font-size:var(--text-meta)">{{ reading(it.inputTokens) }}</td>
            <td class="mono" style="font-size:var(--text-meta)">{{ reading(it.outputTokens) }}</td>
            <td class="mono" style="font-size:var(--text-meta)">{{ reading(it.reservedTokens) }}</td>
            <td class="mono" style="font-size:var(--text-meta);color:var(--amber)">{{ it.errorCode ?? '' }}</td>
            <td>
              <button
                v-if="it.submissionId"
                class="btn sm"
                :disabled="!auxReady"
                :title="auxReady ? '' : '供应商未配置，辅助评语不可用'"
                @click="openAux(it.submissionId); auxDialogOpen = true"
              >求辅助评语</button>
            </td>
          </tr>
        </BLedgerTable>
      </template>

      <!-- 取消确认 -->
      <BDialog v-if="cancelling" danger title="取消平台运行" @close="cancelling = null">
        <div class="notice seal">
          取消运行 {{ shortId(cancelling.id) }}：排队与进行中的条目将记为 CANCELLED。
          进行中的供应商调用可能仍已计费，预留额度或保留——未知消耗未评分时显示“—”。
        </div>
        <label style="display:flex;gap:8px;align-items:flex-start;font-size:var(--text-small);color:var(--ink-2);cursor:pointer">
          <input v-model="cancelAck" type="checkbox" style="margin-top:3px">
          我已知晓：取消后不可恢复，已计费部分可能不确定。
        </label>
        <template #foot>
          <button class="btn" @click="cancelling = null">取消</button>
          <button class="btn seal" :disabled="cancelBusy || !cancelAck" @click="submitCancel">
            {{ cancelBusy ? '提交中…' : '确认取消' }}
          </button>
        </template>
      </BDialog>

      <!-- 辅助评语 -->
      <BDialog v-if="auxDialogOpen" title="求辅助评语" @close="auxDialogOpen = false">
        <div class="notice">
          辅助评语为模型出具的<b>建议文字</b>，仅供评审参考：<b>不进入正式分数</b>，不构成已核实引用，
          不冒充专家审核。作品须为文本类；评语生成后可见于作品详情页。
        </div>
        <div class="form-field">
          <label>作品</label>
          <div class="mono" style="font-size:var(--text-small)">{{ auxSubmissionId }}</div>
        </div>
        <div class="form-field">
          <label>评语模型 · modelId</label>
          <select v-model="auxModelId" style="width:100%">
            <option value="" disabled>请选择模型</option>
            <option v-for="m in models" :key="m.id" :value="m.id">{{ m.displayName }}（{{ m.provider }}/{{ m.modelKey }}）</option>
          </select>
        </div>
        <template #foot>
          <button class="btn" @click="auxDialogOpen = false">取消</button>
          <button class="btn seal" :disabled="auxBusy" @click="submitAux">
            {{ auxBusy ? '提交中…' : '入队' }}
          </button>
        </template>
      </BDialog>
    </AdminLayout>
  </BPage>
</template>
