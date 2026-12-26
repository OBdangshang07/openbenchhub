<script setup lang="ts">
/**
 * 执行任务架 —— GET /api/v1/me/jobs 记录 + GET /api/v1/jobs/{id} 行展开详情。
 * 状态机 QUEUED → RUNNING → SUCCEEDED/FAILED/CANCELLED。
 * 活动状态每 4 秒轮询（页面隐藏时暂停），全部终态后停止；没有 SSE/WebSocket 日志接口。
 */
import { computed, onBeforeUnmount, onMounted, onUnmounted, ref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { ApiError, type Page, type ResponseOf } from '@/lib/client';
import { createRequestGate } from '@/lib/reqseq';
import { describeError } from '@/lib/errors';
import { myJobs } from '@/lib/api/me';
import { cancelJob, getJob } from '@/lib/api/jobs';
import type { JobView } from '@/lib/types';
import { EVALUATION_MODE_LABELS, statusStamp } from '@/lib/labels';
import { formatDateTime, shortId } from '@/lib/format';
import { useCatalogStore } from '@/stores/catalog';
import { useToastStore } from '@/stores/toast';
import { BEmptyPlate, BLedgerTable, BLoadingPlate, BPage, BPageHeader, BPager, BStamp } from '@/components/bureau';

const route = useRoute();
const router = useRouter();
const catalog = useCatalogStore();
const toast = useToastStore();

const PAGE_SIZE = 20;
const page = computed(() => Number(route.query.page ?? 0) || 0);

function setPage(p: number): void {
  void router.push({ name: 'me-jobs', query: p > 0 ? { page: p } : {} });
}

/* ---- 列表 ---- */
const data = ref<Page<JobView> | null>(null);
const loading = ref(true);
const error = ref<ApiError | null>(null);
const gate = createRequestGate();
const detailGate = createRequestGate();
onUnmounted(() => { gate.invalidate(); detailGate.invalidate(); });

function normalize(res: ResponseOf<'/api/v1/me/jobs', 'get'>): Page<JobView> {
  return {
    items: res?.items ?? [],
    page: res?.page ?? 0,
    size: res?.size ?? PAGE_SIZE,
    totalElements: res?.totalElements ?? 0,
    totalPages: res?.totalPages ?? 0,
  };
}

async function load(quiet = false): Promise<void> {
  const seq = gate.next();
  if (!quiet) loading.value = true;
  error.value = null;
  try {
    const res = await myJobs({ page: page.value, size: PAGE_SIZE });
    if (!gate.isCurrent(seq)) return;
    data.value = normalize(res);
  } catch (e) {
    if (!gate.isCurrent(seq)) return;
    const err = e instanceof ApiError ? e : new ApiError(0, 'NETWORK', '暂时无法连接服务，请稍后重试。');
    if (quiet) toast.error(err);
    else { error.value = err; data.value = null; }
  } finally {
    if (gate.isCurrent(seq)) loading.value = false;
  }
}

watch(() => route.query.page, () => void load(), { immediate: true });

/* ---- 行展开详情 ---- */
const expandedId = ref<string | null>(null);
const detail = ref<JobView | null>(null);
const detailLoading = ref(false);
const detailError = ref<ApiError | null>(null);

async function toggle(job: JobView): Promise<void> {
  const id = job.id ?? '';
  if (expandedId.value === id) {
    expandedId.value = null;
    detail.value = null;
    return;
  }
  expandedId.value = id;
  await loadDetail(id);
}

async function loadDetail(id: string, quiet = false): Promise<void> {
  const seq = detailGate.next();
  if (!quiet) { detailLoading.value = true; detailError.value = null; }
  try {
    const d = await getJob(id);
    if (!detailGate.isCurrent(seq) || expandedId.value !== id) return;
    detail.value = d ?? null;
  } catch (e) {
    if (!detailGate.isCurrent(seq) || expandedId.value !== id) return;
    const err = e instanceof ApiError ? e : new ApiError(0, 'NETWORK', '网络不可达');
    if (quiet) toast.error(err);
    else detailError.value = err;
  } finally {
    if (detailGate.isCurrent(seq)) detailLoading.value = false;
  }
}

/** 失败码注记：基础设施问题不等同于算法错误。 */
const INFRA_CODES = new Set(['INFRA_ERROR', 'LEASE_EXPIRED']);
const FAILURE_NOTES: Record<string, string> = {
  USER_CANCELLED: '由本人取消',
  WITHDRAWN: '版本已下架或作品已撤回，任务同时取消',
};
function failureNote(job: JobView): string | null {
  const code = job.failureCode;
  if (!code) return null;
  if (INFRA_CODES.has(code)) return '执行基础设施问题，不等同于算法错误';
  return FAILURE_NOTES[code] ?? null;
}

const isActive = (j: JobView | null | undefined): boolean =>
  j?.status === 'QUEUED' || j?.status === 'RUNNING';
const cancellable = (j: JobView | null | undefined): boolean => isActive(j);

/* ---- 轮询：活动任务存在时每 4 秒；页面隐藏暂停；卸载清除 ---- */
const POLL_MS = 4000;
let timer: ReturnType<typeof setInterval> | undefined;

const hasActive = computed(
  () => (data.value?.items ?? []).some(isActive) || isActive(detail.value),
);

let polling = false;
async function tick(): Promise<void> {
  if (polling || document.hidden) return;
  polling = true;
  try {
    await load(true);
    if (expandedId.value) await loadDetail(expandedId.value, true);
  } finally { polling = false; }
}

function stopPolling(): void {
  if (timer !== undefined) { clearInterval(timer); timer = undefined; }
}

function ensurePolling(): void {
  if (timer === undefined && hasActive.value && !document.hidden) {
    timer = setInterval(() => void tick(), POLL_MS);
  }
}

watch(hasActive, (active) => {
  if (active) ensurePolling();
  else stopPolling();
});

function onVisibility(): void {
  if (document.hidden) stopPolling();
  else if (hasActive.value) { ensurePolling(); void tick(); }
}

onMounted(() => document.addEventListener('visibilitychange', onVisibility));
onBeforeUnmount(() => {
  stopPolling();
  document.removeEventListener('visibilitychange', onVisibility);
});

/* ---- 取消 ---- */
const confirmingId = ref<string | null>(null);
const cancelling = ref(false);

async function doCancel(job: JobView): Promise<void> {
  const id = job.id ?? '';
  cancelling.value = true;
  try {
    await cancelJob(id);
    toast.ok(`任务 ${shortId(id)} 已取消`);
    confirmingId.value = null;
    await load(true);
    if (expandedId.value === id) await loadDetail(id, true);
  } catch (e) {
    toast.error(e, '取消失败');
  } finally {
    cancelling.value = false;
  }
}

const kindLabel = (kind: string | undefined): string =>
  (kind && EVALUATION_MODE_LABELS[kind]) || kind || '—';
</script>

<template>
  <BPage>
    <BPageHeader compact eyebrow="个人中心 · 评测与运行" title="执行任务" lede="发布作品触发的判题任务在此排队。每一次尝试的时间与结果都如实记录——基础设施之误，不记作算法之过。" />

    <!-- 执行节点离线：显著空状态条，不隐藏排队说明 -->
    <BEmptyPlate v-if="catalog.codeExecutionOffline" title="◌ 等待执行节点" tone="locked">
      任务可排队，节点上线后执行。当前没有在线执行节点，队列中的任务将保持「等待执行」。
    </BEmptyPlate>

    <div class="catalogue-rule">
      <span class="label">Ledger · 任务记录</span><div class="line"></div>
    </div>

    <!-- 加载态 -->
    <BLoadingPlate v-if="loading" />

    <!-- 错误态 -->
    <BEmptyPlate v-else-if="error" title="加载失败">
      {{ describeError(error) }}
      <template v-if="error.requestId"><br>requestId: {{ error.requestId }}</template>
      <br><br>
      <button class="btn" @click="load()">再试一次</button>
    </BEmptyPlate>

    <!-- 空态 -->
    <BEmptyPlate v-else-if="!data || data.items.length === 0" title="暂无数据">
      尚无执行任务。发布代码类作品后，判题任务会自动在此入队。
    </BEmptyPlate>

    <!-- 记录表 -->
    <template v-else>
      <BLedgerTable>
        <template #head>
          <tr>
            <th>作品 ID</th><th>关联作品</th><th>判题方式</th><th>状态</th>
            <th>尝试</th><th>入队时间</th><th style="text-align:right">操作</th>
          </tr>
        </template>
        <template v-for="j in data.items" :key="j.id">
          <tr style="cursor:pointer" @click="toggle(j)">
            <td class="mono">{{ shortId(j.id) }}</td>
            <td class="mono">
              <router-link
                v-if="j.submissionId"
                :to="{ name: 'submission-detail', params: { id: j.submissionId } }"
                @click.stop
              >{{ shortId(j.submissionId) }}</router-link>
              <template v-else>—</template>
            </td>
            <td>{{ kindLabel(j.kind) }}<span class="prov"> · {{ j.profile }}</span></td>
            <td>
              <BStamp :variant="statusStamp(j.status).variant" :text="statusStamp(j.status).text" />
            </td>
            <td class="mono">{{ j.attempt ?? 0 }} / {{ j.maxAttempts ?? '—' }}</td>
            <td class="mono">{{ formatDateTime(j.createdAt) }}</td>
            <td style="text-align:right" @click.stop>
              <template v-if="cancellable(j)">
                <template v-if="confirmingId === j.id">
                  <button class="btn seal" :disabled="cancelling" @click="doCancel(j)">确认取消</button>
                  <button class="btn" style="margin-left:6px" :disabled="cancelling" @click="confirmingId = null">返回</button>
                </template>
                <button v-else class="btn" @click="confirmingId = j.id ?? null">取消</button>
              </template>
              <span v-else class="prov">{{ expandedId === j.id ? '收起 ▴' : '详情 ▾' }}</span>
            </td>
          </tr>
          <!-- 展开详情：每次 attempt 的时间与结果 -->
          <tr v-if="expandedId === j.id" :key="`${j.id}-detail`">
            <td colspan="7" style="background:var(--paper-2);cursor:default">
              <BLoadingPlate v-if="detailLoading" label="调阅版本信息" />
              <BEmptyPlate v-else-if="detailError" title="加载失败">
                {{ describeError(detailError) }}
                <template v-if="detailError.requestId"><br>requestId: {{ detailError.requestId }}</template>
                <br><br>
                <button class="btn" @click="loadDetail(j.id ?? '')">再试一次</button>
              </BEmptyPlate>
              <template v-else-if="detail">
                <div class="aside-block" style="margin-bottom:12px">
                  <h4>任务版本信息 · {{ detail.id }}</h4>
                  <div class="kv"><span class="k">状态</span><span class="v">{{ statusStamp(detail.status).text }}</span></div>
                  <div class="kv"><span class="k">判题方式</span><span class="v">{{ kindLabel(detail.kind) }} · {{ detail.profile }}</span></div>
                  <div class="kv"><span class="k">入队时间</span><span class="v">{{ formatDateTime(detail.createdAt) }}</span></div>
                  <div class="kv"><span class="k">完结时间</span><span class="v">{{ formatDateTime(detail.finishedAt) }}</span></div>
                  <div v-if="detail.failureCode" class="kv">
                    <span class="k">失败码</span><span class="v" style="color:var(--seal)">{{ detail.failureCode }}</span>
                  </div>
                </div>
                <p v-if="detail.status === 'SUCCEEDED'" class="gauge-note" style="margin-bottom:12px">
                  「已完成」指<b>判题已完成</b>，作品仍可能得 0 分。
                </p>
                <p v-if="failureNote(detail)" class="gauge-note" style="margin-bottom:12px">
                  {{ detail.failureCode }}：{{ failureNote(detail) }}
                </p>
                <BLedgerTable v-if="(detail.attempts ?? []).length > 0">
                  <template #head>
                    <tr><th>第几次</th><th>执行节点</th><th>开始</th><th>结束</th><th>结果</th></tr>
                  </template>
                  <tr v-for="a in detail.attempts" :key="a.number">
                    <td class="mono">{{ a.number }}</td>
                    <td class="mono">{{ shortId(a.workerId) }}</td>
                    <td class="mono">{{ formatDateTime(a.startedAt) }}</td>
                    <td class="mono">{{ formatDateTime(a.finishedAt) }}</td>
                    <td class="mono">
                      {{ a.outcome ?? '进行中' }}
                      <span v-if="a.outcome && INFRA_CODES.has(a.outcome)" class="prov"> · 基础设施问题，不等同于算法错误</span>
                    </td>
                  </tr>
                </BLedgerTable>
                <p v-else class="prov" style="padding:4px 2px">尚无执行尝试——任务仍在队列中等待节点。</p>
              </template>
            </td>
          </tr>
        </template>
      </BLedgerTable>

      <template v-if="data.totalPages > 1">
        <BPager :page="page" :has-more="page + 1 < data.totalPages" :loading="loading" @update:page="setPage" />
        <p class="prov" style="text-align:center;margin-top:6px">共 {{ data.totalElements }} 条</p>
      </template>
    </template>
  </BPage>
</template>
