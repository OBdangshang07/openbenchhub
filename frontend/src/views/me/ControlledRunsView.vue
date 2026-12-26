<script setup lang="ts">
/**
 * 平台运行 —— GET /api/v1/me/controlled-runs 记录 + GET /api/v1/controlled-runs/{id} 行展开详情。
 * 预算先按输入计数与输出上限预留（reservedTokens）；异常/取消/中断可能保留预留，
 * 未知消耗不显示为零，只显示「保留中」或实际值。不自动重试可能已计费的调用——UI 不提供重试。
 * 活动运行每 4 秒轮询（页面隐藏时暂停），全部终态后停止。
 */
import { computed, onBeforeUnmount, onMounted, onUnmounted, ref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { ApiError, type Page } from '@/lib/client';
import { createRequestGate } from '@/lib/reqseq';
import { describeError } from '@/lib/errors';
import { myControlledRuns } from '@/lib/api/me';
import { cancelControlledRun, getControlledRun } from '@/lib/api/controlled-runs';
import type { ControlledItemView, ControlledRunView } from '@/lib/types';
import { statusStamp } from '@/lib/labels';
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
  void router.push({ name: 'me-controlled-runs', query: p > 0 ? { page: p } : {} });
}

/* 供应商能力：未配置时给显著提示，但仍列出历史运行 */
const providerMissing = computed(() => {
  const c = catalog.capability('controlledModelRuns');
  return c !== null && c.enabled === false;
});

/* ---- 列表 ---- */
const data = ref<Page<ControlledRunView> | null>(null);
const loading = ref(true);
const error = ref<ApiError | null>(null);
const gate = createRequestGate();
const detailGate = createRequestGate();
onUnmounted(() => { gate.invalidate(); detailGate.invalidate(); });

async function load(quiet = false): Promise<void> {
  const seq = gate.next();
  if (!quiet) loading.value = true;
  error.value = null;
  try {
    const res = await myControlledRuns({ page: page.value, size: PAGE_SIZE });
    if (!gate.isCurrent(seq)) return;
    data.value = {
      items: res?.items ?? [],
      page: res?.page ?? 0,
      size: res?.size ?? PAGE_SIZE,
      totalElements: res?.totalElements ?? 0,
      totalPages: res?.totalPages ?? 0,
    };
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
const detail = ref<ControlledRunView | null>(null);
const detailLoading = ref(false);
const detailError = ref<ApiError | null>(null);

async function toggle(run: ControlledRunView): Promise<void> {
  const id = run.id ?? '';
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
    const d = await getControlledRun(id);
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

/**
 * token 展示：已知实际消耗显示实际值；未知（null）显示「保留中」+ 预留数，不充零。
 */
function tokensOf(item: ControlledItemView): string {
  if (item.inputTokens !== null && item.inputTokens !== undefined) {
    return `${item.inputTokens} + ${item.outputTokens ?? '—'}`;
  }
  return `保留中 ${item.reservedTokens ?? '—'}`;
}

/** 运行级汇总：已知消耗合计；仍有保留中的条目时另行注明。 */
function budgetSummary(run: ControlledRunView): string {
  const items = run.items ?? [];
  const known = items
    .reduce((acc, i) => acc + (i.inputTokens ?? 0) + (i.outputTokens ?? 0), 0);
  const unknown = items.filter((i) => i.inputTokens == null || i.outputTokens == null);
  const reserved = unknown
    .reduce((acc, i) => acc + (i.reservedTokens ?? 0), 0);
  if (unknown.length) return `已知 ${known} · ${unknown.length} 项消耗未确认 · 预留 ${reserved}`;
  return `已计 ${known}`;
}

const isActive = (r: ControlledRunView | null | undefined): boolean =>
  r?.status === 'QUEUED' || r?.status === 'RUNNING';
const cancellable = isActive;

/* ---- 轮询 ---- */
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

async function doCancel(run: ControlledRunView): Promise<void> {
  const id = run.id ?? '';
  cancelling.value = true;
  try {
    await cancelControlledRun(id);
    toast.ok(`平台运行 ${shortId(id)} 已取消`);
    confirmingId.value = null;
    await load(true);
    if (expandedId.value === id) await loadDetail(id, true);
  } catch (e) {
    toast.error(e, '取消失败');
  } finally {
    cancelling.value = false;
  }
}
</script>

<template>
  <BPage>
    <BPageHeader compact eyebrow="个人中心 · 评测与运行" title="平台运行记录" lede="由管理员发起的平台受控评测在此归档。消耗未知时记「保留中」，未评分时显示“—”；已发起的调用不自动重试。" />

    <!-- 供应商能力未配置：显著提示，历史运行照常列出 -->
    <BEmptyPlate v-if="providerMissing" title="未配置供应商" tone="locked">
      当前部署未配置模型供应商，平台运行不会实际发起。已有记录仍可查阅。
      <template v-if="catalog.capability('controlledModelRuns')?.explanation">
        <br>{{ catalog.capability('controlledModelRuns')?.explanation }}
      </template>
    </BEmptyPlate>

    <div class="catalogue-rule">
      <span class="label">Ledger · 平台运行记录</span><div class="line"></div>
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
      尚无平台运行记录。平台运行由管理员在管理后台发起。
    </BEmptyPlate>

    <!-- 记录表 -->
    <template v-else>
      <BLedgerTable>
        <template #head>
          <tr>
            <th>作品 ID</th><th>测试集</th><th>模型</th><th>运行配置</th>
            <th>状态</th><th>发起时间</th><th style="text-align:right">操作</th>
          </tr>
        </template>
        <template v-for="r in data.items" :key="r.id">
          <tr style="cursor:pointer" @click="toggle(r)">
            <td class="mono">{{ shortId(r.id) }}</td>
            <td class="mono">{{ shortId(r.suiteId) }}</td>
            <td class="mono">{{ shortId(r.modelId) }}</td>
            <td class="mono">{{ shortId(r.harnessId) }}</td>
            <td>
              <BStamp :variant="statusStamp(r.status).variant" :text="statusStamp(r.status).text" />
            </td>
            <td class="mono">{{ formatDateTime(r.createdAt) }}</td>
            <td style="text-align:right" @click.stop>
              <template v-if="cancellable(r)">
                <template v-if="confirmingId === r.id">
                  <button class="btn seal" :disabled="cancelling" @click="doCancel(r)">确认取消</button>
                  <button class="btn" style="margin-left:6px" :disabled="cancelling" @click="confirmingId = null">返回</button>
                </template>
                <button v-else class="btn" @click="confirmingId = r.id ?? null">取消</button>
              </template>
              <span v-else class="prov">{{ expandedId === r.id ? '收起 ▴' : '详情 ▾' }}</span>
            </td>
          </tr>
          <!-- 展开详情：逐项消耗 -->
          <tr v-if="expandedId === r.id" :key="`${r.id}-detail`">
            <td colspan="7" style="background:var(--paper-2);cursor:default">
              <BLoadingPlate v-if="detailLoading" label="调阅版本信息" />
              <BEmptyPlate v-else-if="detailError" title="加载失败">
                {{ describeError(detailError) }}
                <template v-if="detailError.requestId"><br>requestId: {{ detailError.requestId }}</template>
                <br><br>
                <button class="btn" @click="loadDetail(r.id ?? '')">再试一次</button>
              </BEmptyPlate>
              <template v-else-if="detail">
                <div class="aside-block" style="margin-bottom:12px">
                  <h4>运行版本信息 · {{ detail.id }}</h4>
                  <div class="kv"><span class="k">状态</span><span class="v">{{ statusStamp(detail.status).text }}</span></div>
                  <div class="kv"><span class="k">测试集</span><span class="v">{{ detail.suiteId }}</span></div>
                  <div class="kv"><span class="k">模型</span><span class="v">{{ detail.modelId }}</span></div>
                  <div class="kv"><span class="k">运行配置</span><span class="v">{{ detail.harnessId }}</span></div>
                  <div class="kv"><span class="k">token 预算</span><span class="v">{{ budgetSummary(detail) }}</span></div>
                  <div class="kv"><span class="k">发起时间</span><span class="v">{{ formatDateTime(detail.createdAt) }}</span></div>
                </div>
                <p v-if="detail.status === 'COMPLETED'" class="gauge-note" style="margin-bottom:12px">
                  「已完成」指<b>仅生成阶段完成</b>，代码判题 / 人工评审可能仍在等待。
                </p>
                <p v-else-if="detail.status === 'CANCELLED' || detail.status === 'FAILED'" class="gauge-note" style="margin-bottom:12px">
                  异常、取消或中断可能保留预留额度（reservedTokens）；未知消耗不记为零。
                </p>
                <BLedgerTable v-if="(detail.items ?? []).length > 0">
                  <template #head>
                    <tr>
                      <th>题目版本</th><th>状态</th><th>消耗（输入 + 输出）</th>
                      <th>供应商回执</th><th>作品</th><th>错误码</th>
                    </tr>
                  </template>
                  <tr v-for="item in detail.items" :key="item.id">
                    <td class="mono">{{ shortId(item.versionId) }}</td>
                    <td>
                      <BStamp :variant="statusStamp(item.status).variant" :text="statusStamp(item.status).text" />
                    </td>
                    <td class="mono">{{ tokensOf(item) }}</td>
                    <td class="mono">{{ item.providerRequestId ?? '—' }}</td>
                    <td class="mono">
                      <router-link
                        v-if="item.submissionId"
                        :to="{ name: 'submission-detail', params: { id: item.submissionId } }"
                      >{{ shortId(item.submissionId) }}</router-link>
                      <template v-else>—</template>
                    </td>
                    <td class="mono">{{ item.errorCode ?? '—' }}</td>
                  </tr>
                </BLedgerTable>
                <p v-else class="prov" style="padding:4px 2px">尚无条目记录。</p>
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
