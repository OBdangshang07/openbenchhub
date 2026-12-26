<script setup lang="ts">
/**
 * Agent 授权管理（/me/agents）。
 * 数据源：GET /api/v1/me/agent-grants/page?status=&page=&size=（标准 PageResult<GrantView>）。
 * - 状态筛选：全部 / 有效 / 已过期 / 已撤销；分页与筛选状态入 route.query；
 * - 单条撤销与「撤销全部 Agent 授权」分开确认；全部撤销只结束 Agent 访问，
 *   浏览器登录与已上传内容保留（确认框明说）；
 * - 撤销后重新读取；当前页因撤销变空时自动回退一页；
 * - load 过序号闸，快速切换筛选/翻页时旧响应不覆盖新状态。
 */
import { computed, onUnmounted, ref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { BDialog, BEmptyPlate, BLoadingPlate, BPage, BPageHeader, BPager } from '@/components/bureau';
import { listAgentGrantsPage, revokeAgentGrant, revokeAllAgentGrants, type AgentGrantStatusFilter } from '@/lib/api/agents';
import { createRequestGate } from '@/lib/reqseq';
import { scopeTitle, grantStatus } from '@/lib/agent-instructions';
import { formatDateTime } from '@/lib/format';
import type { Page as PageResult } from '@/lib/client';
import type { AgentGrantView } from '@/lib/types';
import { useToastStore } from '@/stores/toast';

const route = useRoute();
const router = useRouter();
const toast = useToastStore();

const PAGE_SIZE = 20;
const STATUS_TABS: { key: AgentGrantStatusFilter; label: string }[] = [
  { key: 'ALL', label: '全部' },
  { key: 'ACTIVE', label: '有效' },
  { key: 'EXPIRED', label: '已过期' },
  { key: 'REVOKED', label: '已撤销' },
];

const status = computed<AgentGrantStatusFilter>(() => {
  const s = route.query.status;
  return s === 'ACTIVE' || s === 'EXPIRED' || s === 'REVOKED' ? s : 'ALL';
});
const page = computed(() => Number(route.query.page ?? 0) || 0);

function setQuery(patch: { status?: AgentGrantStatusFilter; page?: number }): void {
  const next: Record<string, string> = {};
  const st = patch.status ?? status.value;
  const pg = patch.page ?? (patch.status !== undefined ? 0 : page.value);
  if (st !== 'ALL') next.status = st;
  if (pg > 0) next.page = String(pg);
  void router.push({ name: 'me-agents', query: next });
}

const data = ref<PageResult<AgentGrantView> | null>(null);
const loading = ref(true);
const failed = ref(false);
const busy = ref<string | null>(null);
const gate = createRequestGate();
onUnmounted(() => gate.invalidate());

async function load(): Promise<void> {
  const seq = gate.next();
  loading.value = true;
  failed.value = false;
  try {
    const res = await listAgentGrantsPage(status.value, page.value, PAGE_SIZE);
    if (!gate.isCurrent(seq)) return;
    const items = res?.items ?? [];
    const totalPages = res?.totalPages ?? 0;
    // 撤销或筛选导致当前页失效时，回到最后一页；空列表回到第一页。
    if (items.length === 0 && page.value > 0 && page.value >= totalPages) {
      setQuery({ page: Math.max(0, totalPages - 1) });
      return;
    }
    data.value = {
      items,
      page: res?.page ?? 0,
      size: res?.size ?? PAGE_SIZE,
      totalElements: res?.totalElements ?? 0,
      totalPages,
    };
  } catch (e) {
    if (!gate.isCurrent(seq)) return;
    failed.value = true;
    data.value = null;
    toast.error(e, '授权列表读取失败');
  } finally {
    if (gate.isCurrent(seq)) loading.value = false;
  }
}

watch(() => [route.query.status, route.query.page], () => void load(), { immediate: true });

/* ---- 单条撤销 ---- */
const revoking = ref<AgentGrantView | null>(null);
async function revoke(): Promise<void> {
  const grant = revoking.value;
  const id = grant?.id;
  if (!id || busy.value) return;
  busy.value = id;
  try {
    await revokeAgentGrant(id);
    toast.ok('授权已撤销，Agent 无法再使用此凭据');
    revoking.value = null;
    await load();
  } catch (e) {
    toast.error(e, '撤销失败，请重试');
  } finally {
    busy.value = null;
  }
}

/* ---- 撤销全部 Agent 授权 ---- */
const revokeAllOpen = ref(false);
const revokeAllBusy = ref(false);
async function revokeAll(): Promise<void> {
  if (revokeAllBusy.value) return;
  revokeAllBusy.value = true;
  try {
    await revokeAllAgentGrants();
    toast.ok('已撤销全部 Agent 授权；浏览器登录与已上传内容不受影响');
    revokeAllOpen.value = false;
    setQuery({ status: status.value, page: 0 });
    await load();
  } catch (e) {
    toast.error(e, '撤销全部授权失败，请重试');
  } finally {
    revokeAllBusy.value = false;
  }
}
</script>

<template>
  <BPage>
    <BPageHeader compact eyebrow="个人中心 · 账户与接入" title="Agent 授权管理" />
    <div class="catalogue-rule">
      <span class="label">已授权的客户端</span><div class="line"></div>
      <button class="btn" :disabled="loading" @click="load">刷新</button>
      <button
        v-if="data && data.items.some((g) => g.status === 'ACTIVE')"
        class="btn danger-outline"
        :disabled="busy !== null || revokeAllBusy"
        @click="revokeAllOpen = true"
      >撤销全部授权</button>
    </div>
    <p class="notice">查看已授权的客户端、权限和有效期。撤销立即生效，已上传的内容会保留。<RouterLink to="/agent">查看接入方法</RouterLink></p>

    <div class="drawer-filters">
      <button
        v-for="t in STATUS_TABS"
        :key="t.key"
        class="tab-chip"
        :class="{ active: status === t.key }"
        @click="setQuery({ status: t.key, page: 0 })"
      >{{ t.label }}</button>
    </div>

    <BLoadingPlate v-if="loading" label="正在读取授权…" />
    <BEmptyPlate v-else-if="failed" title="读取失败"><button class="btn" @click="load">重新读取</button></BEmptyPlate>
    <BEmptyPlate v-else-if="!data || !data.items.length" :title="status === 'ALL' ? '尚未授权 Agent' : '此状态下没有授权记录'">
      {{ status === 'ALL' ? '让 Agent 发起登录，在浏览器确认后，授权会显示在这里。' : '切换上方筛选查看其他状态的授权。' }}
    </BEmptyPlate>
    <template v-else>
      <div class="grant-list">
        <article v-for="grant in data.items" :key="grant.id" class="aside-block grant">
          <div>
            <h2>{{ grant.clientName }}</h2>
            <p>{{ grantStatus(grant.status) }} · 授权于 {{ formatDateTime(grant.createdAt) }}</p>
            <p>到期时间：{{ formatDateTime(grant.expiresAt) }}</p>
            <ul><li v-for="scope in grant.scopes" :key="scope">{{ scopeTitle(scope) }}</li></ul>
          </div>
          <button v-if="grant.status === 'ACTIVE'" class="btn" :disabled="busy !== null || revokeAllBusy" @click="revoking = grant">撤销授权</button>
        </article>
      </div>
      <template v-if="data.totalPages > 1">
        <BPager :page="page" :has-more="page + 1 < data.totalPages" :loading="loading" @update:page="setQuery({ page: $event })" />
        <p class="prov" style="text-align:center;margin-top:6px">共 {{ data.totalElements }} 条</p>
      </template>
    </template>

    <BDialog v-if="revoking" danger title="确认撤销授权" @close="revoking = null">
      撤销后 {{ revoking.clientName ?? '该客户端' }} 立即无法再使用此凭据访问；已上传的内容会保留。
      <template #foot>
        <button class="btn" @click="revoking = null">取消</button>
        <button class="btn seal" :disabled="busy !== null" @click="revoke">{{ busy ? '撤销中…' : '确认撤销' }}</button>
      </template>
    </BDialog>

    <BDialog v-if="revokeAllOpen" danger title="撤销全部 Agent 授权" @close="revokeAllOpen = false">
      将撤销当前账户的<b>全部</b> Agent 凭据，已批准但尚未领取的授权请求一并失效，Agent 需重新发起授权。
      <b>你的浏览器登录不会被退出，已上传的基准、作品等内容全部保留。</b>
      <template #foot>
        <button class="btn" @click="revokeAllOpen = false">取消</button>
        <button class="btn seal" :disabled="revokeAllBusy" @click="revokeAll">{{ revokeAllBusy ? '撤销中…' : '确认撤销全部' }}</button>
      </template>
    </BDialog>
  </BPage>
</template>

<style scoped>
.grant { display: flex; justify-content: space-between; align-items: start; gap: 20px; padding: 22px; }
.grant > div { min-width: 0; overflow-wrap: anywhere; }
.grant h2 { font-size: var(--text-card-title); margin-bottom: 10px; }
.grant p { margin: 7px 0; }
.grant ul { margin: 12px 0 0; padding-left: 24px; }
.grant .btn { flex-shrink: 0; }
.drawer-filters { margin-bottom: 18px; }
.danger-outline { border-color: var(--seal); color: var(--seal); }
@media (max-width: 650px) { .grant { flex-direction: column; } }
</style>
