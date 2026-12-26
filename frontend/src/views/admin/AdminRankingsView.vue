<script setup lang="ts">
/**
 * 总榜管理：实时总榜的自动收录池。
 * - 收录资格由服务端判定（每个模型每项基准的独立样本达到门槛）；管理员只能排除 / 恢复整个基准（含其后续版本），
 *   每次操作必须填写理由并由服务端留存记录。
 * - 状态：已收录 / 等待样本 / 已排除 / 暂不支持 / 缺少对比链接；按口径（计分口径 · 成绩出处 · 对比来源）读取。
 * - 原手动基准池与固定批次发布折叠在「历史批次（可选）」中原样保留，展开时才读取。
 * 权限由服务端强制；401 / 403 显示对应提示，不在前端伪造结果。
 */
import { computed, ref } from 'vue';
import { ApiError } from '@/lib/client';
import { describeError } from '@/lib/errors';
import { livePool, setLiveExclusion, type LiveMetric, type LivePoolState, type LiveSource, type LiveTrack } from '@/lib/api/liveRankings';
import { useLiveResource } from '@/lib/live-resource';
import { DOMAIN_ORDER, METRIC_OPTIONS, SOURCE_OPTIONS, TRACK_OPTIONS, domainLabel } from '@/lib/live-ranking';
import { formatDateTime } from '@/lib/format';
import { BDialog, BEmptyPlate, BErrorPlate, BLedgerTable, BLoadingPlate, BPage, BPageHeader, BSegmented } from '@/components/bureau';
import LiveStatusBar from '@/components/live/LiveStatusBar.vue';
import AdminLayout from './AdminLayout.vue';
import AdminHistoricalBatches from './AdminHistoricalBatches.vue';

const metric = ref<LiveMetric>('PREFERENCE');
const track = ref<LiveTrack>('COMMUNITY');
const source = ref<LiveSource>('ALL');
const dialog = ref<{ item: LivePoolState; excluded: boolean } | null>(null);

const res = useLiveResource<LivePoolState[] | undefined, { track: LiveTrack; metric: LiveMetric; source: LiveSource }>({
  params: () => ({ track: track.value, metric: metric.value, source: metric.value === 'PREFERENCE' ? source.value : 'ALL' }),
  fetch: (q, signal) => livePool(q, { signal }),
  signature: (list) => JSON.stringify((list ?? []).map((p) => [p.benchmarkId, p.versionId, p.state, p.qualifiedModels, p.artifacts, p.participants, p.startedAttempts, p.comparisons, p.excluded, p.moderationReason])),
  hold: () => dialog.value != null,
  intervalMs: 120_000,
});
const { data, pending, status, refreshing, error, backgroundError, lastReadAt, auto } = res;

const STATES: { value: string; label: string; stamp: string; note: string }[] = [
  { value: 'QUALIFIED', label: '已收录', stamp: 'ok', note: '至少一个模型达到样本线，已自动计入实时总榜。' },
  { value: 'WAITING_SAMPLES', label: '等待样本', stamp: 'pending', note: '已有结果，尚无模型达到样本线。' },
  { value: 'DISCONNECTED', label: '缺少对比链接', stamp: 'pending', note: '对比图未连通，暂不能给出可比较的位次。' },
  { value: 'UNSUPPORTED', label: '暂不支持', stamp: 'draft', note: '该基准的评测方式不适用于当前计分口径。' },
  { value: 'EXCLUDED', label: '已排除', stamp: 'draft', note: '管理员已排除，整个基准（含后续版本）不计入。' },
];
const stateMeta = (s?: string) => STATES.find((x) => x.value === s) ?? { value: s ?? '', label: s ?? '—', stamp: 'draft', note: '' };

const filterState = ref<string>('');
const filterDomain = ref<string>('');
const filterText = ref('');
const list = computed(() => data.value ?? []);
const counts = computed(() => {
  const c: Record<string, number> = {};
  for (const p of list.value) c[p.state ?? ''] = (c[p.state ?? ''] ?? 0) + 1;
  return c;
});
const shown = computed(() => {
  const q = filterText.value.trim().toLocaleLowerCase('zh-CN');
  return list.value.filter((p) =>
    (!filterState.value || p.state === filterState.value)
    && (!filterDomain.value || p.category === filterDomain.value)
    && (!q || `${p.title ?? ''} ${p.slug ?? ''}`.toLocaleLowerCase('zh-CN').includes(q)),
  );
});
const benchLink = (p: LivePoolState) => (p.slug ? (p.number ? `/b/${encodeURIComponent(p.slug)}/v/${encodeURIComponent(p.number)}` : `/b/${encodeURIComponent(p.slug)}`) : null);

const forbidden = computed(() => error.value instanceof ApiError && (error.value.isForbidden || error.value.isUnauthorized));

/* ---- 排除 / 恢复 ---- */
const MAX_REASON = 2000;
const reason = ref('');
const reasonError = ref('');
const saving = ref(false);
const saveError = ref('');
const message = ref('');
function openDialog(item: LivePoolState, excluded: boolean) {
  dialog.value = { item, excluded };
  reason.value = '';
  reasonError.value = '';
  saveError.value = '';
  message.value = '';
}
function closeDialog() { if (!saving.value) dialog.value = null; }
async function submit() {
  const d = dialog.value;
  if (!d?.item.benchmarkId) return;
  const text = reason.value.trim();
  if (!text) { reasonError.value = '请填写理由；理由会留存在审计记录中。'; return; }
  if (text.length > MAX_REASON) { reasonError.value = `理由不能超过 ${MAX_REASON} 字。`; return; }
  reasonError.value = '';
  saving.value = true;
  saveError.value = '';
  try {
    await setLiveExclusion(d.item.benchmarkId, { excluded: d.excluded, reason: text });
    message.value = `${d.excluded ? '已排除' : '已恢复'}「${d.item.title ?? d.item.slug ?? '基准'}」，实时总榜将按新状态重新汇总。`;
    dialog.value = null;
    await res.refresh({ manual: true });
  } catch (e) {
    if (e instanceof ApiError && e.isFieldError && e.fields?.reason) reasonError.value = e.fields.reason;
    else if (e instanceof ApiError && (e.isForbidden || e.isUnauthorized)) saveError.value = e.isUnauthorized ? '登录已失效，请重新登录后再试。' : '需要管理员权限才能排除或恢复基准。';
    else saveError.value = describeError(e, '保存失败，请重试。');
  } finally {
    saving.value = false;
  }
}

const historyOpen = ref(false);
</script>

<template>
  <BPage>
    <AdminLayout>
      <BPageHeader
        compact
        eyebrow="管理后台 · 评测配置"
        title="总榜管理"
        lede="实时总榜自动收录：某个模型在某项基准的独立样本达到门槛，该基准即计入。管理员可以排除整个基准（含其后续版本）并留存理由，也可以随时恢复。"
      />

      <div class="pool-controls">
        <div class="pc-item"><span class="filter-label">计分口径</span><BSegmented v-model="metric" :options="METRIC_OPTIONS" label="计分口径" size="sm" /></div>
        <div class="pc-item"><span class="filter-label">成绩出处</span><BSegmented v-model="track" :options="TRACK_OPTIONS" label="成绩出处" size="sm" /></div>
        <div v-if="metric === 'PREFERENCE'" class="pc-item"><span class="filter-label">对比来源</span><BSegmented v-model="source" :options="SOURCE_OPTIONS" label="对比来源" size="sm" /></div>
      </div>

      <LiveStatusBar
        :last-read-at="lastReadAt"
        :refreshing="refreshing"
        :auto="auto"
        :has-pending="pending !== undefined"
        :background-error="backgroundError"
        :holding="dialog != null"
        @update:auto="auto = $event"
        @refresh="res.refresh({ manual: true })"
        @apply="res.applyPending()"
      />
      <p v-if="message" class="notice olive" role="status">{{ message }} <RouterLink :to="{ name: 'rankings' }">查看实时总榜</RouterLink></p>

      <BLoadingPlate v-if="status === 'loading' || status === 'idle'" shape="rows" :count="5" label="正在读取自动收录池" />
      <BEmptyPlate v-else-if="forbidden" tone="locked" :title="(error as ApiError).isUnauthorized ? '请先登录' : '需要管理员权限'" :detail="(error as ApiError).isUnauthorized ? '登录管理员账户后才能查看自动收录池。' : '当前账户没有管理总榜的权限。'" />
      <BErrorPlate v-else-if="status === 'error'" :error="error" title="自动收录池读取失败" @retry="res.reload()" />
      <template v-else>
        <div class="state-tabs" role="group" aria-label="按状态筛选">
          <button type="button" class="st-tab" :aria-pressed="!filterState" @click="filterState = ''">全部 <small>{{ list.length }}</small></button>
          <button v-for="s in STATES" :key="s.value" type="button" class="st-tab" :aria-pressed="filterState === s.value" @click="filterState = filterState === s.value ? '' : s.value">
            {{ s.label }} <small>{{ counts[s.value] ?? 0 }}</small>
          </button>
        </div>
        <div class="pool-filters">
          <label class="pf"><span class="filter-label">领域</span>
            <select v-model="filterDomain"><option value="">全部领域</option><option v-for="d in DOMAIN_ORDER" :key="d" :value="d">{{ domainLabel(d) }}</option></select>
          </label>
          <label class="pf grow"><span class="filter-label">基准</span><input v-model="filterText" type="search" placeholder="按名称或标识筛选" autocomplete="off" /></label>
        </div>

        <BEmptyPlate v-if="!list.length" title="还没有可收录的基准" detail="已发布的基准有了作品或运行后会出现在这里。" />
        <BEmptyPlate v-else-if="!shown.length" title="没有符合筛选的基准" />
        <BLedgerTable v-else class="pool-table">
          <template #head><tr><th>基准</th><th>状态</th><th>达标模型</th><th>证据</th><th>操作</th></tr></template>
          <tr v-for="p in shown" :key="p.benchmarkId ?? p.slug">
            <td class="c-bench">
              <RouterLink v-if="benchLink(p)" :to="benchLink(p)!">{{ p.title ?? p.slug }}</RouterLink>
              <span v-else>{{ p.title ?? p.slug ?? '—' }}</span>
              <div class="prov">{{ domainLabel(p.category) }} · {{ p.number ? `采用 v${p.number}` : '暂无可采用版本' }}</div>
            </td>
            <td class="c-state">
              <span class="stamp" :class="stateMeta(p.state).stamp" :title="stateMeta(p.state).note">{{ stateMeta(p.state).label }}</span>
              <div v-if="p.excluded && p.moderationReason" class="prov reason">理由：{{ p.moderationReason }}</div>
              <div v-if="p.excluded && p.updatedAt" class="prov">{{ formatDateTime(p.updatedAt) }}</div>
            </td>
            <td class="num">{{ p.qualifiedModels ?? 0 }}</td>
            <td class="prov c-evid">
              <span>作品 {{ p.artifacts ?? 0 }}</span><span>独立参与者 {{ p.participants ?? 0 }}</span><span v-if="p.startedAttempts">已开始的尝试 {{ p.startedAttempts }}</span><span v-if="metric === 'PREFERENCE'">对比 {{ p.comparisons ?? 0 }}</span>
            </td>
            <td class="c-act">
              <button v-if="p.excluded" type="button" class="btn sm" :disabled="!p.benchmarkId" @click="openDialog(p, false)">恢复</button>
              <button v-else type="button" class="btn sm danger" :disabled="!p.benchmarkId" @click="openDialog(p, true)">排除</button>
            </td>
          </tr>
        </BLedgerTable>
      </template>

      <details class="hist-fold" @toggle="historyOpen = ($event.target as HTMLDetailsElement).open">
        <summary>历史批次（可选）</summary>
        <AdminHistoricalBatches v-if="historyOpen" />
      </details>

      <BDialog v-if="dialog" :title="dialog.excluded ? '排除基准' : '恢复基准'" :danger="dialog.excluded" :busy="saving" @close="closeDialog">
        <form id="exclusion-form" class="ex-form" novalidate @submit.prevent="submit">
          <p><b>{{ dialog.item.title ?? dialog.item.slug }}</b> · {{ domainLabel(dialog.item.category) }}</p>
          <p class="prov">
            <template v-if="dialog.excluded">排除作用于整个基准（含其后续版本）：它将不再计入实时总榜与各计分口径。已发布的规格、封存作品、投票与历史批次都不会被删除或改写。</template>
            <template v-else>恢复后，该基准按自动收录规则重新判定；达到样本线即计入实时总榜。</template>
          </p>
          <label class="ex-label" for="ex-reason">理由（必填，留存于审计记录）</label>
          <textarea id="ex-reason" v-model="reason" rows="4" :maxlength="MAX_REASON" required :aria-invalid="!!reasonError" aria-describedby="ex-reason-meta" />
          <div id="ex-reason-meta" class="ex-meta">
            <span v-if="reasonError" class="ex-err" role="alert">{{ reasonError }}</span>
            <span class="ex-count" :class="{ over: reason.length >= MAX_REASON }">{{ reason.length }} / {{ MAX_REASON }}</span>
          </div>
          <p v-if="saveError" class="notice seal" role="alert">{{ saveError }}</p>
        </form>
        <template #foot>
          <button type="button" class="btn ghost" :disabled="saving" @click="closeDialog">取消</button>
          <button type="submit" form="exclusion-form" class="btn" :class="[dialog.excluded ? 'danger' : 'seal', { busy: saving }]" :disabled="saving">{{ dialog.excluded ? '确认排除' : '确认恢复' }}</button>
        </template>
      </BDialog>
    </AdminLayout>
  </BPage>
</template>

<style scoped>
.pool-controls { display: flex; flex-wrap: wrap; gap: 12px 24px; align-items: center; margin: 4px 0 12px; }
.pc-item { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; min-width: 0; }
.state-tabs { display: flex; flex-wrap: wrap; gap: 6px; margin: 16px 0 10px; }
.st-tab { border: 1px solid var(--hairline-dark); background: var(--card); padding: 6px 12px; min-height: 36px; cursor: pointer; font: inherit; font-size: var(--text-small); color: var(--ink-2); border-radius: var(--radius-xs); }
.st-tab small { font-family: var(--mono); color: var(--ink-3); margin-left: 4px; }
.st-tab[aria-pressed="true"] { background: var(--ink); color: var(--paper); border-color: var(--ink); }
.st-tab[aria-pressed="true"] small { color: var(--paper-2); }
.pool-filters { display: flex; flex-wrap: wrap; gap: 10px 16px; margin-bottom: 12px; }
.pf { display: grid; gap: 4px; min-width: 160px; }
.pf.grow { flex: 1 1 260px; }
.pf select, .pf input, .ex-form textarea { width: 100%; min-width: 0; padding: 8px 10px; font: inherit; font-size: var(--text-small); color: var(--ink); background: var(--paper); border: 1px solid var(--hairline-dark); }
/* 管理侧栏占去宽度：放开通用 680px 表格下限，让「操作」列在 4:3 桌面也无需横滚即可见 */
.pool-table :deep(.ledger-table) { min-width: 0; }
.pool-table :deep(.ledger-table td), .pool-table :deep(.ledger-table th) { padding-left: 8px; padding-right: 8px; }
.c-bench { min-width: 150px; overflow-wrap: anywhere; }
.c-act { white-space: nowrap; }
.c-state { min-width: 100px; }
.c-state .reason { max-width: 240px; overflow-wrap: anywhere; margin-top: 4px; }
.c-evid { min-width: 96px; }
.c-evid span { display: block; white-space: nowrap; }
.num { font-family: var(--mono); text-align: right; }
.hist-fold { margin-top: 36px; border-top: 3px double var(--ink); }
.hist-fold > summary { cursor: pointer; padding: 14px 0; font-family: var(--serif); font-size: var(--text-emphasis); min-height: 44px; }
.ex-form { display: grid; gap: 10px; }
.ex-form p { margin: 0; }
.ex-label { font-weight: 600; font-size: var(--text-small); }
.ex-form textarea[aria-invalid="true"] { border-color: var(--seal); }
.ex-meta { display: flex; justify-content: space-between; gap: 12px; font-family: var(--mono); font-size: var(--text-meta); }
.ex-err { color: var(--seal); }
.ex-count { margin-left: auto; color: var(--ink-3); }
.ex-count.over { color: var(--seal); }
@media (max-width: 760px) {
  .pc-item { width: 100%; }
  .pc-item :deep(.b-segmented) { width: 100%; }
  .pc-item :deep(.b-seg) { flex: 1 1 0; }
  .st-tab { min-height: 44px; }
}
</style>
