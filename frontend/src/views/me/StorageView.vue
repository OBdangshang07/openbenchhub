<script setup lang="ts">
/**
 * 存储管理（/me/storage）：用量总览 + 我的资产分页管理。
 * 删除规则由服务端执行：仅当前用户、未被引用且创建超过 1 小时的资产可删；
 * 已引用资产展示「已引用」不可删；逐条确认删除，不提供批量默删。
 */
import { computed, onUnmounted, ref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { ApiError, type Page } from '@/lib/client';
import { createRequestGate } from '@/lib/reqseq';
import { describeError } from '@/lib/errors';
import { assetUsage, deleteAsset, manageAssets, type ManagedAsset, type StorageUsage } from '@/lib/api/pending';
import { formatDateTime } from '@/lib/format';
import { useToastStore } from '@/stores/toast';
import { BDialog, BEmptyPlate, BErrorPlate, BLedgerTable, BLoadingPlate, BMeter, BPage, BPageHeader, BPager } from '@/components/bureau';

const route = useRoute();
const router = useRouter();
const toast = useToastStore();

const PAGE_SIZE = 20;
const page = computed(() => Number(route.query.page ?? 0) || 0);
function setPage(p: number): void {
  void router.push({ name: 'me-storage', query: p > 0 ? { page: p } : {} });
}

function formatBytes(n: number | null | undefined): string {
  if (n === null || n === undefined || !Number.isFinite(n)) return '—';
  if (n < 1024) return `${n} B`;
  const units = ['KiB', 'MiB', 'GiB'];
  let v = n;
  let u = -1;
  do { v /= 1024; u++; } while (v >= 1024 && u < units.length - 1);
  return `${v.toFixed(v >= 100 ? 0 : 1)} ${units[u]}`;
}

const PURPOSE_LABELS: Record<string, string> = {
  RESOURCE: '题目资源',
  SUBMISSION: '作品产物',
};

/* ---- 用量 ---- */
const usage = ref<StorageUsage | null>(null);
const usageError = ref<unknown>(null);
const usagePercent = computed(() => {
  if (!usage.value || !usage.value.limitBytes || usage.value.usedBytes === undefined) return 0;
  return Math.min(100, Math.round((usage.value.usedBytes / usage.value.limitBytes) * 100));
});

async function loadUsage(): Promise<void> {
  try {
    usage.value = (await assetUsage()) ?? null;
    usageError.value = null;
  } catch (e) {
    usageError.value = e;
  }
}

/* ---- 资产列表 ---- */
const data = ref<Page<ManagedAsset> | null>(null);
const loading = ref(true);
const error = ref<ApiError | null>(null);
const gate = createRequestGate();
onUnmounted(() => gate.invalidate());

async function load(): Promise<void> {
  const seq = gate.next();
  loading.value = true;
  error.value = null;
  try {
    const res = await manageAssets({ page: page.value, size: PAGE_SIZE });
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
    error.value = e instanceof ApiError ? e : new ApiError(0, 'NETWORK', '暂时无法连接服务，请稍后重试。');
    data.value = null;
  } finally {
    if (gate.isCurrent(seq)) loading.value = false;
  }
}

watch(() => route.query.page, () => void load(), { immediate: true });
onUnmounted(() => {});

/* ---- 删除：逐条确认 ---- */
const pendingDelete = ref<ManagedAsset | null>(null);
const deleting = ref(false);

async function confirmDelete(): Promise<void> {
  const target = pendingDelete.value;
  if (!target?.id || deleting.value) return;
  deleting.value = true;
  try {
    await deleteAsset(target.id);
    toast.ok(`已删除：${target.filename}`);
    pendingDelete.value = null;
    await Promise.all([load(), loadUsage()]);
  } catch (e) {
    if (e instanceof ApiError && e.isConflict) {
      toast.error(new ApiError(e.status, e.code, '该资产已被引用或未满可删除时限，暂不能删除。', e.requestId));
    } else if (e instanceof ApiError && e.isNotFound) {
      toast.error(new ApiError(e.status, e.code, '资产不存在或已被删除。', e.requestId));
      pendingDelete.value = null;
      await Promise.all([load(), loadUsage()]);
    } else {
      toast.error(e, '删除失败');
    }
  } finally {
    deleting.value = false;
  }
}

void loadUsage();
</script>

<template>
  <BPage>
    <BPageHeader compact eyebrow="个人中心 · 账户与接入" title="存储管理" lede="查看上传资产的用量，清理不再需要的文件。已被引用或创建不足 1 小时的资产不能删除。" />

    <!-- 用量总览 -->
    <div class="catalogue-rule"><span class="label">用量</span><div class="line"></div></div>
    <div v-if="usageError" class="notice">
      用量信息暂未取得：{{ describeError(usageError) }}
      <button class="btn" @click="loadUsage">重新读取</button>
    </div>
    <div v-else-if="usage" class="aside-block" style="max-width:640px">
      <div class="kv"><span class="k">空间</span><span class="v">{{ formatBytes(usage.usedBytes) }} / {{ formatBytes(usage.limitBytes) }}</span></div>
      <BMeter :value="usagePercent" :decimals="0" :tone="usagePercent >= 90 ? 'seal' : 'ink'" label="空间用量百分比" style="margin:6px 0 10px" />
      <div class="kv"><span class="k">份数</span><span class="v">{{ usage.assetCount }} / {{ usage.limitCount }}</span></div>
    </div>
    <BLoadingPlate v-else label="正在读取用量…" />

    <!-- 资产列表 -->
    <div class="catalogue-rule" style="margin-top:28px"><span class="label">Ledger · 我的资产</span><div class="line"></div></div>

    <BLoadingPlate v-if="loading" />

    <BErrorPlate v-else-if="error" :error="error" @retry="load" />

    <BEmptyPlate v-else-if="!data || data.items.length === 0" title="暂无数据">
      尚无上传的资产。
    </BEmptyPlate>

    <template v-else>
      <BLedgerTable>
        <template #head>
          <tr>
            <th>文件名</th><th>大小</th><th>占用</th><th>用途</th><th>上传时间</th><th>状态</th><th></th>
          </tr>
        </template>
        <tr v-for="a in data.items" :key="a.id">
          <td style="max-width:260px;word-break:break-all">{{ a.filename }}</td>
          <td class="mono">{{ formatBytes(a.sizeBytes) }}</td>
          <td class="mono">{{ formatBytes(a.storageBytes) }}</td>
          <td>{{ (a.purpose && (PURPOSE_LABELS[a.purpose] ?? a.purpose)) || '—' }}</td>
          <td class="mono">{{ formatDateTime(a.createdAt) }}</td>
          <td>
            <span v-if="a.referenced" class="prov">已引用</span>
            <span v-else-if="!a.deletable" class="prov">暂不可删</span>
            <span v-else>可删除</span>
          </td>
          <td>
            <button
              v-if="a.deletable && !a.referenced"
              type="button"
              class="btn"
              style="padding:2px 10px;font-size:var(--text-meta)"
              @click="pendingDelete = a"
            >删除</button>
          </td>
        </tr>
      </BLedgerTable>
      <p class="prov" style="margin-top:10px">※ 已引用的资产不能删除；创建不足 1 小时的资产暂不可删。</p>

      <template v-if="data.totalPages > 1">
        <BPager :page="page" :has-more="page + 1 < data.totalPages" :loading="loading" @update:page="setPage" />
        <p class="prov" style="text-align:center;margin-top:6px">共 {{ data.totalElements }} 条</p>
      </template>
    </template>

    <BDialog v-if="pendingDelete" :busy="deleting" danger title="删除资产" @close="pendingDelete = null">
      确认删除「{{ pendingDelete.filename }}」（{{ formatBytes(pendingDelete.sizeBytes) }}）？删除后不可恢复。
      <template #foot>
        <button type="button" class="btn" :disabled="deleting" @click="pendingDelete = null">取消</button>
        <button type="button" class="btn seal" :disabled="deleting" @click="confirmDelete">{{ deleting ? '删除中…' : '确认删除' }}</button>
      </template>
    </BDialog>
  </BPage>
</template>
