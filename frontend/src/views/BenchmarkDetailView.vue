<script setup lang="ts">
import EngagementBar from '@/components/EngagementBar.vue';
/**
 * 基准详情。/b/:slug（最新发布版本）与 /b/:slug/v/:number（指定版本）共用。
 * 数据源：GET /benchmarks/{slug}/versions → GET /versions/{id}
 *         → GET /versions/{id}/submissions、GET /versions/{id}/statistics
 */
import { computed, onUnmounted, ref, watch } from 'vue';
import RankingPanel from '@/components/RankingPanel.vue';
import BenchmarkDiscussionPanel from '@/components/BenchmarkDiscussionPanel.vue';
import { useRoute, useRouter } from 'vue-router';
import { ApiError, type Page } from '@/lib/client';
import { describeError } from '@/lib/errors';
import { createRequestGate } from '@/lib/reqseq';
import { setDetailHead } from '@/lib/seo';
import { versionHistory } from '@/lib/api/benchmarks';
import { getVersion } from '@/lib/api/versions';
import { getAgentClient } from '@/lib/api/agents';
import { taskInstruction, copyAgentText } from '@/lib/agent-instructions';
import { listSubmissions } from '@/lib/api/submissions';
import { getStatistics } from '@/lib/api/statistics';
import { getComparisonStatus } from '@/lib/api/pairs';
import { bookmark, listBookmarks, unbookmark } from '@/lib/api/bookmarks';
import type { ComparisonStatus, Statistics, SubmissionView, VersionView } from '@/lib/types';
import {
  EVALUATION_MODE_LABELS,
  KIND_LABELS,
  PROVENANCE_LABELS,
  statusStamp,
} from '@/lib/labels';
import { formatDate, formatDateTime, shortHash, shortId } from '@/lib/format';
import { copyText } from '@/lib/clipboard';
import { pressSeal } from '@/lib/motion';
import { stampSeal } from '@/lib/seal';
import { Bot, ChevronDown, Ellipsis, GitCompare, Star, X } from 'lucide-vue-next';
import { renderMarkdown } from '@/lib/markdown';
import { safeHttpUrl } from '@/lib/url';
import { useAuthStore } from '@/stores/auth';
import { useCatalogStore } from '@/stores/catalog';
import { useToastStore } from '@/stores/toast';
import {
  BCopyField,
  BCopyButton,
  BDomainMark,
  BEmptyPlate,
  BErrorPlate,
  BFacts,
  BLedgerTable,
  BLoadingPlate,
  BMenu,
  BMenuItem,
  BMeter,
  BOdometer,
  BPage,
  BPager,
  BStamp,
  BSubmissionPane,
  BTabs,
  type StampVariant,
} from '@/components/bureau';

const route = useRoute();
const router = useRouter();
const auth = useAuthStore();
const catalog = useCatalogStore();
const toast = useToastStore();

const slug = computed(() => String(route.params.slug ?? ''));
const numberParam = computed(() => (route.params.number ? String(route.params.number) : null));

/* ---- 来源分级印章（不可译作「已验证」；文案与 labels.ts 的 PROVENANCE_LABELS 对齐） ---- */
const PROVENANCE_STAMP: Record<string, { variant: StampVariant; text: string }> = {
  SELF_REPORTED: { variant: 'draft', text: '自行声明' },
  PLATFORM_CONTROLLED: { variant: 'ok', text: '平台受控' },
  COMMUNITY_ONLY: { variant: 'ok', text: '社区作品' },
};
const provenanceStamp = (p: string | null | undefined) =>
  PROVENANCE_STAMP[p ?? ''] ?? { variant: 'draft' as const, text: p ?? '未知' };

/* ---- 版本解析 ----
 * 最新版本规则与后端目录/协议链接一致：publishedAt 优先，完全相同取 id 字典序较大者。
 * load 系列均过序号闸，快速切换版本/翻页时旧响应不覆盖新状态（成功与失败同理）。
 */
const publishedVersions = ref<VersionView[]>([]);
const version = ref<VersionView | null>(null);
const latestNumber = ref<string | null>(null);
const loading = ref(true);
const error = ref<ApiError | null>(null);
const noPublished = ref(false);

const loadGate = createRequestGate();
const subsGate = createRequestGate();
const statsGate = createRequestGate();
const comparisonGate = createRequestGate();
onUnmounted(() => { loadGate.invalidate(); subsGate.invalidate(); statsGate.invalidate(); comparisonGate.invalidate(); });

function pickLatest(list: VersionView[]): VersionView | null {
  const pub = list.filter((v) => v.status === 'PUBLISHED');
  if (pub.length === 0) return null;
  return pub.reduce((a, b) => {
    const ta = a.publishedAt ?? '';
    const tb = b.publishedAt ?? '';
    if (ta !== tb) return ta > tb ? a : b;
    return (a.id ?? '') >= (b.id ?? '') ? a : b;
  });
}

async function load(): Promise<void> {
  const seq = loadGate.next();
  loading.value = true;
  error.value = null;
  noPublished.value = false;
  version.value = null;
  subs.value = null;
  subsError.value = null;
  stats.value = null;
  statsError.value = null;
  subsPage.value = 0;
  tab.value = TABS.some(t => t.key === String(route.query.tab)) ? String(route.query.tab) : 'subs';
  selected.value = new Set();
  try {
    const hist = (await versionHistory(slug.value)) ?? [];
    if (!loadGate.isCurrent(seq)) return;
    publishedVersions.value = hist.filter((v) => v.status === 'PUBLISHED');
    const latest = pickLatest(hist);
    latestNumber.value = latest?.number ?? null;

    let target: VersionView | undefined | null;
    if (numberParam.value) {
      target = publishedVersions.value.find((v) => v.number === numberParam.value) ?? null;
      if (!target) {
        error.value = new ApiError(404, 'NOT_FOUND', `查无版本 v${numberParam.value}，或该版本尚未发布`);
        return;
      }
    } else {
      target = latest;
      if (!target) {
        noPublished.value = true;
        return;
      }
    }
    if (!target.id) throw new ApiError(0, 'BAD_RESPONSE', '响应缺少版本 id');
    version.value = (await getVersion(target.id)) ?? null;
    if (!loadGate.isCurrent(seq)) return;
    /* 异步数据到达后用实际基准名更新文档头（下一次导航由路由守卫重置） */
    if (version.value?.spec?.title) {
      setDetailHead(
        version.value.spec.title,
        `基准 ${version.value.slug ?? ''} v${version.value.number ?? ''}：固定版本、公开规则的评测任务。`,
      );
    }
    void loadSubs();
    void loadStats();
    void loadBookmarkState();
  } catch (e) {
    if (!loadGate.isCurrent(seq)) return;
    error.value = e instanceof ApiError ? e : new ApiError(0, 'NETWORK', '暂时无法连接服务，请稍后重试。');
  } finally {
    if (loadGate.isCurrent(seq)) loading.value = false;
  }
}

const isHistorical = computed(
  () => !!numberParam.value && !!latestNumber.value && numberParam.value !== latestNumber.value,
);

function goVersion(v: VersionView): void {
  if (v.number === version.value?.number) return;
  if (v.number === latestNumber.value) {
    void router.push({ name: 'benchmark-detail', params: { slug: slug.value }, query: route.query });
  } else {
    void router.push({ name: 'benchmark-version', params: { slug: slug.value, number: v.number ?? '' }, query: route.query });
  }
}

/* ---- 签页 ---- */
const tab = ref('subs');
const TABS = [
  { key: 'ranking', label: '模型排行榜' },
  { key: 'subs', label: '已发布作品' },
  { key: 'spec', label: '题目说明' },
  { key: 'stats', label: '匿名对比' },
  { key: 'discussion', label: '讨论' },
];
watch(() => route.query.tab, (value) => {
  tab.value = TABS.some(t => t.key === String(value)) ? String(value) : 'subs';
});
watch(tab, (value) => {
  if (String(route.query.tab ?? 'subs') !== value)
    void router.replace({ query: { ...route.query, tab: value } });
});

const subs = ref<Page<SubmissionView> | null>(null);
const subsError = ref<ApiError | null>(null);
const subsPage = ref(0);
const subsLoading = ref(false);
async function loadSubs(): Promise<void> {
  const id = version.value?.id;
  if (!id) return;
  const seq = subsGate.next();
  subsError.value = null;
  subsLoading.value = true;
  try {
    const res = await listSubmissions(id, { page: subsPage.value, size: 20 });
    if (!subsGate.isCurrent(seq)) return;
    subs.value = {
      items: res?.items ?? [],
      page: res?.page ?? 0,
      size: res?.size ?? 20,
      totalElements: res?.totalElements ?? 0,
      totalPages: res?.totalPages ?? 0,
    };
  } catch (e) {
    if (!subsGate.isCurrent(seq)) return;
    subsError.value = e instanceof ApiError ? e : new ApiError(0, 'NETWORK', '作品录调取失败');
  } finally {
    if (subsGate.isCurrent(seq)) subsLoading.value = false;
  }
}

function turnSubmissions(page: number): void {
  subsPage.value = page;
  void loadSubs();
}

const stats = ref<Statistics | null>(null);
const comparison = ref<ComparisonStatus | null>(null);
const comparisonError = ref<unknown>(null);
const comparisonLoading = ref(false);
/* NO_UNSEEN_PAIRS / NO_NEW_PAIRS：匿名池抽空，但轮次页仍可恢复进行中轮次或显式改用社区模式，入口保持可用；
   UNSUPPORTED / INSUFFICIENT 等仍阻止进入。 */
const canOpenComparison = computed(() =>
  ['READY', 'LOGIN_REQUIRED', 'NO_UNSEEN_PAIRS', 'NO_NEW_PAIRS'].includes(comparison.value?.code ?? ''),
);
const comparisonEntryLabel = computed(() => {
  if (!auth.isAuthenticated) return '登录后参与 →';
  if (comparison.value?.code === 'NO_UNSEEN_PAIRS') return '参加社区对比 →';
  if (comparison.value?.code === 'NO_NEW_PAIRS') return '进入对比 →';
  return '开始匿名对比 →';
});
async function loadComparison(): Promise<void> {
  const seq = comparisonGate.next();
  comparison.value = null;
  comparisonError.value = null;
  const id = version.value?.id;
  comparisonLoading.value = !!id;
  if (!id) return;
  try {
    const result = await getComparisonStatus(id);
    if (comparisonGate.isCurrent(seq)) comparison.value = result ?? null;
  } catch (e) {
    if (comparisonGate.isCurrent(seq)) comparisonError.value = e;
  } finally {
    if (comparisonGate.isCurrent(seq)) comparisonLoading.value = false;
  }
}
watch([() => version.value?.id, () => auth.user?.id, tab], () => void loadComparison());
const statsError = ref<ApiError | null>(null);
async function loadStats(): Promise<void> {
  const id = version.value?.id;
  if (!id) return;
  const seq = statsGate.next();
  statsError.value = null;
  try {
    const res = (await getStatistics(id)) ?? null;
    if (!statsGate.isCurrent(seq)) return;
    stats.value = res;
  } catch (e) {
    if (!statsGate.isCurrent(seq)) return;
    statsError.value = e instanceof ApiError ? e : new ApiError(0, 'NETWORK', '票数统计调取失败');
  }
}

/* ---- 证书字段 ---- */
const stamp = computed(() => statusStamp(version.value?.status));
const spec = computed(() => version.value?.spec ?? null);
const isExternalIndex = computed(() => spec.value?.kind === 'EXTERNAL_INDEX');
const promptHtml = computed(() => renderMarkdown(spec.value?.prompt));
const instructionsHtml = computed(() => renderMarkdown(spec.value?.evaluation?.instructions));

const TOOL_LABELS: Record<string, string> = { network: '外网', browser: '浏览器', shell: 'Shell' };
const tools = computed(() => {
  const p = spec.value?.permissions;
  if (!p) return [];
  return (Object.keys(TOOL_LABELS) as (keyof typeof TOOL_LABELS)[]).map((k) => ({
    label: TOOL_LABELS[k]!,
    allowed: p[k as 'network' | 'browser' | 'shell'] === true,
  }));
});

/* ---- 服务状态面板 ---- */
const codeExecLabel = computed(() => catalog.codeExecution ? (catalog.codeExecutionOffline ? '◌ 等待执行节点' : '在线') : '—');
function capabilityLabel(name: string, on: string, off: string): string {
  const c = catalog.capability(name);
  return c ? (c.enabled ? on : off) : '—';
}

/* ---- 操作区 ---- */
const bookmarked = ref(false);
const engagementBar = ref<InstanceType<typeof EngagementBar>>();
const bookmarkBtn = ref<HTMLElement | null>(null);
const bookmarkBusy = ref(false);

async function loadBookmarkState(): Promise<void> {
  bookmarked.value = false;
  if (!auth.isAuthenticated) return;
  try {
    const slugs = (await listBookmarks()) ?? [];
    bookmarked.value = slugs.includes(slug.value);
  } catch {
    /* 收藏状态取不到不阻塞页面 */
  }
}

async function toggleBookmark(): Promise<void> {
  if (!auth.isAuthenticated) {
    void router.push({ name: 'login', query: { redirect: route.fullPath } });
    return;
  }
  if (bookmarkBusy.value) return;
  bookmarkBusy.value = true;
  try {
    if (bookmarked.value) {
      await unbookmark(slug.value);
      bookmarked.value = false;
      toast.ok('已取消收藏');
    } else {
      await bookmark(slug.value);
      bookmarked.value = true;
      pressSeal(bookmarkBtn.value);
      stampSeal({ text: '已收藏', sub: 'BOOKMARKED', anchor: bookmarkBtn.value, size: 96 });
      toast.ok('已收藏');
    }
    await engagementBar.value?.refresh();
  } catch (e) {
    toast.error(e);
  } finally {
    bookmarkBusy.value = false;
  }
}

async function copyFixedUrl(): Promise<void> {
  const url = version.value?.fixedUrl;
  if (!url) return;
  try {
    await copyText(url);
    toast.ok('固定版本链接已复制');
  } catch {
    toast.error(new Error('复制失败，请手动复制链接'));
  }
}

const copyingAgent = ref(false);
async function copyForAgent(): Promise<void> {
  if (!version.value?.fixedUrl) return;
  copyingAgent.value = true;
  try {
    const info = await getAgentClient();
    if (!info) throw new Error('接入信息暂不可用');
    await copyAgentText(taskInstruction(info, version.value.fixedUrl));
    toast.ok('完整执行指令已复制，粘贴给你的 Agent 即可');
  } catch (e) { toast.error(e, 'Agent 指令复制失败'); }
  finally { copyingAgent.value = false; }
}

const tabItems = computed(() => TABS.map((t) => ({
  ...t,
  count: t.key === 'subs' ? (subs.value?.totalElements ?? null) : t.key === 'stats' ? (stats.value?.completedVotes ?? null) : null,
})));
const tabsAnchor = ref<HTMLElement | null>(null);
function showTab(key: string): void {
  tab.value = key;
  tabsAnchor.value?.scrollIntoView({ behavior: 'smooth', block: 'start' });
}

/* 社区票数：每份作品的胜/平/负/弃权比例（仅用于条形展示，不另行计分） */
function voteTotal(a: { wins?: number; losses?: number; ties?: number; abstentions?: number }): number {
  return (a.wins ?? 0) + (a.losses ?? 0) + (a.ties ?? 0) + (a.abstentions ?? 0);
}
function voteShare(n: number | undefined, total: number): string {
  return total > 0 ? `${((n ?? 0) / total) * 100}%` : '0%';
}

const versionFacts = computed(() => {
  const v = version.value;
  const sp = spec.value;
  return [
    { k: '版本', v: `v${v?.number ?? '—'} · ${isHistorical.value ? '历史版本' : '当前发布'}`, mono: true },
    { k: '收录', v: KIND_LABELS[sp?.kind ?? ''] ?? sp?.kind },
    { k: '授权', v: sp?.license || null, mono: true },
    { k: '署名', v: sp?.attribution || null },
    ...(sp?.sourceRevision ? [{ k: '来源版本', v: sp.sourceRevision, mono: true }] : []),
    { k: 'MANIFEST', v: shortHash(v?.manifestHash), mono: true },
    { k: '发布', v: formatDateTime(v?.publishedAt), mono: true },
  ];
});
const headFacts = computed(() => [
  { k: '上传者', v: version.value?.uploaderDisplayName || '用户' },
  { k: '发布', v: formatDate(version.value?.publishedAt), mono: true },
  { k: '作品', v: subs.value ? subs.value.totalElements : null, mono: true },
  { k: '投票', v: stats.value ? (stats.value.completedVotes ?? 0) : null, mono: true },
]);
const ruleFacts = computed(() => {
  const sp = spec.value;
  return [
    { k: '评测方式', v: EVALUATION_MODE_LABELS[sp?.evaluation?.mode ?? ''] ?? sp?.evaluation?.mode },
    { k: '输出格式', v: `${sp?.output?.kind ?? '—'}${sp?.output?.requiredFiles?.length ? ' · ' + sp.output.requiredFiles.join('、') : ''}`, mono: true },
    { k: '时限', v: sp?.limits?.maxSeconds != null ? `${sp.limits.maxSeconds} s` : null, mono: true },
    { k: '尝试次数', v: sp?.limits?.maxAttempts ?? null, mono: true },
    { k: 'Token 预算', v: sp?.limits?.maxTokens ?? null, mono: true },
  ];
});
const serviceFacts = computed(() => [
  { k: '代码执行', v: codeExecLabel.value, tone: catalog.codeExecutionOffline ? 'warn' as const : undefined },
  { k: '平台运行', v: capabilityLabel('controlledModelRuns', '已配置', '未配置供应商') },
  { k: '辅助评语', v: capabilityLabel('auxiliaryJudge', '可用', '不可用') },
]);

function openSubmission(s: SubmissionView): void {
  if (s.id) void router.push({ name: 'submission-detail', params: { id: s.id } });
}

/* ---- 作品对比选择（按作品 id 记忆，翻页不丢；至多 4 份） ---- */
const selected = ref<Set<string>>(new Set());

function toggleCompareSelect(s: SubmissionView): void {
  if (!s.id) return;
  const next = new Set(selected.value);
  if (next.has(s.id)) {
    next.delete(s.id);
  } else {
    if (next.size >= 4) {
      toast.push('info', '最多同时对比 4 个作品');
      return;
    }
    next.add(s.id);
  }
  selected.value = next;
}

function clearCompareSelection(): void {
  selected.value = new Set();
}

function goCompare(): void {
  if (!version.value?.id || selected.value.size < 2) return;
  void router.push({
    name: 'compare',
    params: { id: version.value.id },
    query: { ids: [...selected.value].join(',') },
  });
}

// 立即调用必须放在所有被 load() 使用的 ref 初始化之后。
watch([() => route.params.slug, () => route.params.number], () => void load(), { immediate: true });
</script>

<template>
  <BPage class="bench-page">
    <nav class="b-crumbs" aria-label="面包屑">
      <ol>
        <li><RouterLink :to="{ name: 'explore' }">基准库</RouterLink></li>
        <li><span :aria-current="version ? undefined : 'page'">{{ slug }}</span></li>
        <li v-if="version?.number"><span aria-current="page">版本 {{ version.number }}</span></li>
      </ol>
    </nav>

    <BLoadingPlate v-if="loading" shape="lines" :count="5" label="正在读取基准" />

    <BErrorPlate v-else-if="error" :error="error" @retry="load">
      <template #actions><RouterLink class="btn" :to="{ name: 'explore' }">返回基准库</RouterLink></template>
    </BErrorPlate>

    <BEmptyPlate v-else-if="noPublished" title="暂无已发布版本" tone="locked">
      此基准尚无已发布版本；草稿内容不公开。
      <template #actions><RouterLink class="btn" :to="{ name: 'explore' }">返回基准库</RouterLink></template>
    </BEmptyPlate>

    <template v-else-if="version">
      <!-- 抬头：领域 / 名称 / 简介 / 固定链接 / 版本与状态 / 主要操作 -->
      <header class="bench-head">
        <div class="bh-main">
          <div class="bh-eyebrow">
            <BDomainMark :category="spec?.category" />
            <span class="bh-kind">{{ KIND_LABELS[spec?.kind ?? ''] ?? spec?.kind }}</span>
            <span class="bh-kind">{{ EVALUATION_MODE_LABELS[spec?.evaluation?.mode ?? ''] ?? spec?.evaluation?.mode }}</span>
          </div>
          <h1 class="bh-title">{{ spec?.title }}</h1>
          <p v-if="spec?.summary" class="bh-summary">{{ spec.summary }}</p>
          <BFacts layout="inline" class="bh-facts" :items="headFacts" />
        </div>
        <div class="bh-side">
          <div class="bh-seal" :class="stamp.variant" aria-hidden="true">{{ stamp.text }}<small>{{ version.status }}</small></div>
          <BMenu v-if="publishedVersions.length > 0" button-class="btn version-btn" align="end" width="280px" :label="`版本：v${version.number}，切换版本`">
            <template #button><span class="mono">v{{ version.number }}</span><span class="vb-note">{{ isHistorical ? '历史版本' : '当前发布' }}</span><ChevronDown class="chev" :size="14" aria-hidden="true" /></template>
            <BMenuItem
              v-for="v in publishedVersions"
              :key="v.id ?? v.number"
              :checked="v.number === version.number"
              :hint="`${formatDate(v.publishedAt)}${v.number === latestNumber ? ' · 当前发布' : ''}`"
              @select="goVersion(v)"
            >v{{ v.number }}</BMenuItem>
          </BMenu>
        </div>
        <div class="bh-link">
          <BCopyField label="固定 URL" :value="version.fixedUrl ?? ''" copy-label="复制链接" success-message="固定版本链接已复制" />
          <p class="prov">发布后定义冻结 · MANIFEST {{ shortHash(version.manifestHash) }}</p>
        </div>
        <div class="bh-actions">
          <template v-if="!isExternalIndex">
            <RouterLink class="btn seal" :to="{ name: 'version-submit', params: { id: version.id } }">提交作品</RouterLink>
            <button type="button" class="btn" :class="{ busy: copyingAgent }" :disabled="copyingAgent" @click="copyForAgent"><Bot :size="16" aria-hidden="true" />交给 Agent 执行</button>
          </template>
          <p v-else class="prov ext-note">外部索引，不开放本地提交。</p>
          <button
            ref="bookmarkBtn"
            type="button"
            class="btn bookmark-btn"
            :class="{ on: bookmarked }"
            :aria-pressed="bookmarked"
            :disabled="bookmarkBusy"
            @click="toggleBookmark"
          ><Star :size="16" aria-hidden="true" class="star" />{{ bookmarked ? '已收藏' : '收藏' }}</button>
          <button type="button" class="btn" @click="showTab('stats')"><GitCompare :size="16" aria-hidden="true" />匿名对比</button>
          <BMenu button-class="btn more-btn" align="end" label="更多操作">
            <template #button><Ellipsis :size="18" aria-hidden="true" /></template>
            <BMenuItem @select="copyFixedUrl">复制固定版本链接</BMenuItem>
            <BMenuItem to="/agent" hint="CLI 下载、授权与上传说明">执行与上传方法</BMenuItem>
            <BMenuItem :to="{ path: '/me/reports', query: { targetType: 'VERSION', targetId: version.id } }" danger>举报此基准</BMenuItem>
          </BMenu>
        </div>
        <EngagementBar v-if="version.status === 'PUBLISHED' && version.benchmarkId" ref="engagementBar" type="BENCHMARK" :id="version.benchmarkId" />
      </header>

      <div v-if="isHistorical" class="notice seal">
        此为历史版本 v{{ version.number }}，当前发布为
        <RouterLink :to="{ name: 'benchmark-detail', params: { slug } }">v{{ latestNumber }}</RouterLink>。
      </div>

      <div class="bench-body">
        <div class="bench-main">
          <div ref="tabsAnchor" class="bench-tabs">
            <BTabs v-model="tab" :tabs="tabItems" label="基准内容" id-base="bench" />
          </div>

          <!-- 讨论（保持挂载以保留输入与分页） -->
          <div v-show="tab === 'discussion'" id="bench-panel-discussion" role="tabpanel" aria-labelledby="bench-tab-discussion" class="tab-panel">
            <BenchmarkDiscussionPanel :slug="slug" :version-id="version.id" :version-number="version.number" :active="tab === 'discussion'" />
          </div>

          <!-- 模型排行榜 -->
          <div v-if="tab === 'ranking'" id="bench-panel-ranking" role="tabpanel" aria-labelledby="bench-tab-ranking" class="tab-panel">
            <RankingPanel v-if="version?.id && version.spec?.kind !== 'EXTERNAL_INDEX'" :id="version.id" scope="version" />
            <BEmptyPlate v-else title="外部索引暂无站内排行榜">完成基准适配后，可收集作品并统计成绩。</BEmptyPlate>
          </div>

          <!-- 已发布作品 -->
          <div v-show="tab === 'subs'" id="bench-panel-subs" role="tabpanel" aria-labelledby="bench-tab-subs" class="tab-panel">
            <BLoadingPlate v-if="subsLoading || (!subs && !subsError)" shape="rows" :count="4" label="正在读取作品" />
            <BErrorPlate v-else-if="subsError" :error="subsError" @retry="loadSubs" />
            <BEmptyPlate v-else-if="!subs || subs.items.length === 0" title="此版本尚无发布作品">
              用你的 Agent 完成测试并提交，作品发布后会出现在这里。
              <template v-if="!isExternalIndex" #actions>
                <RouterLink class="btn seal" :to="{ name: 'version-submit', params: { id: version.id } }">提交作品</RouterLink>
                <button type="button" class="btn" :disabled="copyingAgent" @click="copyForAgent">复制 Agent 指令</button>
              </template>
            </BEmptyPlate>
            <template v-else>
              <p class="subs-hint prov">勾选 2–4 份作品可并排对比。分数与逐题评测在作品详情中查看。</p>
              <BLedgerTable class="subs-ledger">
                <template #head>
                  <tr><th style="width:52px">对比</th><th>声明模型</th><th>来源</th><th>评测状态</th><th>作品 ID</th><th>发布</th></tr>
                </template>
                <tr v-for="s in subs.items" :key="s.id" class="row-link" :class="{ selected: selected.has(s.id ?? '') }" @click="openSubmission(s)">
                  <td @click.stop>
                    <label class="pick">
                      <input type="checkbox" :checked="selected.has(s.id ?? '')" :aria-label="`选择作品 ${shortId(s.id)} 加入对比`" @change="toggleCompareSelect(s)">
                    </label>
                  </td>
                  <td>
                    <RouterLink class="sub-model" :to="{ name: 'submission-detail', params: { id: s.id } }" @click.stop>{{ s.run?.model ?? '—' }}</RouterLink>
                    <div class="prov">上传者 {{ s.uploaderDisplayName || '用户' }} · {{ PROVENANCE_LABELS[s.provenance ?? ''] ?? s.provenance }}</div>
                  </td>
                  <td><BStamp :variant="provenanceStamp(s.provenance).variant">{{ provenanceStamp(s.provenance).text }}</BStamp></td>
                  <td><BStamp :variant="statusStamp(s.evaluationStatus).variant">{{ statusStamp(s.evaluationStatus).text }}</BStamp></td>
                  <td class="mono">{{ shortId(s.id) }}</td>
                  <td class="mono" style="font-size:var(--text-meta)">{{ formatDateTime(s.sealedAt) }}</td>
                </tr>
              </BLedgerTable>
              <BPager
                v-if="subs.totalPages > 1"
                :page="subsPage"
                :total="subs.totalPages"
                :count="subs.totalElements"
                unit="份作品"
                :has-more="subsPage + 1 < subs.totalPages"
                :loading="subsLoading"
                @update:page="turnSubmissions"
              />
              <p v-else class="prov" style="margin-top:12px">共 {{ subs.totalElements }} 份作品；列表不含评测分数，请在作品详情中查看分数和逐题评测。</p>
            </template>
          </div>

          <!-- 题目说明 -->
          <div v-show="tab === 'spec'" id="bench-panel-spec" role="tabpanel" aria-labelledby="bench-tab-spec" class="tab-panel spec-panel">
            <article class="panel spec-prompt">
              <div class="prompt-heading">
                <h2 class="panel-title">题目</h2>
                <BCopyButton v-if="spec?.prompt" :text="spec.prompt" label="复制题目全文" />
              </div>
              <div class="markdown" v-html="promptHtml"></div>
            </article>

            <section v-if="spec?.category === 'MULTIMODAL' && spec.resourceIds?.length" class="panel">
              <h2 class="panel-title">题目图片</h2>
              <BSubmissionPane v-for="rid in spec.resourceIds" :key="rid" :image-asset-id="rid" image-originals fullscreen-enabled side-label="题目图片" />
            </section>

            <div class="spec-grid">
              <section class="panel quiet">
                <h2 class="panel-title">公开规则</h2>
                <BFacts :items="ruleFacts" />
                <div class="perm-row" aria-label="允许的工具">
                  <span v-for="t in tools" :key="t.label" class="perm" :class="t.allowed ? 'allow' : 'deny'">
                    <span class="perm-mark" aria-hidden="true">{{ t.allowed ? '✓' : '×' }}</span>{{ t.label }}<span class="sr-only">：{{ t.allowed ? '允许' : '禁止' }}</span>
                  </span>
                </div>
                <p v-if="spec?.permissions?.networkAllowList?.length" class="prov" style="margin-top:8px">联网白名单：{{ spec.permissions.networkAllowList.join('、') }}</p>
              </section>

              <section v-if="spec?.resourceIds?.length" class="panel quiet">
                <h2 class="panel-title">资源附件 <span class="prov">{{ spec.resourceIds.length }} 项</span></h2>
                <ul class="res-list">
                  <li v-for="rid in spec.resourceIds" :key="rid"><span class="mono">{{ shortId(rid) }}</span><a :href="`/api/v1/assets/${rid}/download`" target="_blank" rel="noopener">下载</a></li>
                </ul>
              </section>
            </div>

            <section v-if="spec?.evaluation?.criteria?.length" class="panel">
              <h2 class="panel-title">评分标准</h2>
              <ul class="criteria-list">
                <li v-for="c in spec.evaluation.criteria" :key="c.id">
                  <div class="cr-text"><b>{{ c.label }}</b><span class="mono prov">{{ c.id }}</span><p v-if="c.description" class="prov">{{ c.description }}</p></div>
                  <BMeter :value="c.weight ?? null" :max="100" :decimals="0" size="sm" :label="`${c.label} 权重`" />
                </li>
              </ul>
            </section>

            <section v-if="instructionsHtml" class="panel">
              <h2 class="panel-title">评测说明</h2>
              <div class="markdown" v-html="instructionsHtml"></div>
            </section>
          </div>

          <!-- 匿名对比与社区票数 -->
          <div v-show="tab === 'stats'" id="bench-panel-stats" role="tabpanel" aria-labelledby="bench-tab-stats" class="tab-panel">
            <section class="panel join-panel" aria-live="polite">
              <div class="join-text">
                <h2 class="panel-title">参与匿名对比</h2>
                <p>每轮至多五组匿名配对，逐组投票；揭晓前不显示模型与上传者，仅在你主动结束本轮后统一显示来源。你已投过或在别处看过的作品不会再进入匿名候选。</p>
                <p class="prov" style="margin-top:8px">登录后投票；匿名模式不包含本人上传的作品。匿名候选投完后，可显式改用社区模式对照已知作品（含本人作品，计入作品偏好榜，不计入按基准规则的成绩）。</p>
                <p v-if="comparisonLoading" class="prov" style="margin-top:10px">正在检查可参与的作品…</p>
                <p v-else-if="comparisonError" class="notice" style="margin:10px 0 0">{{ describeError(comparisonError) }}</p>
                <p v-else-if="comparison" class="notice" style="margin:10px 0 0">{{ comparison.message }}</p>
              </div>
              <div class="join-actions">
                <button class="btn seal" :disabled="comparisonLoading || !canOpenComparison" @click="router.push({ name: 'pairs', params: { id: version.id }, query: comparison?.code === 'NO_UNSEEN_PAIRS' ? { mode: 'COMMUNITY' } : {} })">{{ comparisonEntryLabel }}</button>
                <button v-if="comparisonError || (comparison && !canOpenComparison && comparison.supported)" class="btn" @click="loadComparison">重新检查</button>
              </div>
            </section>

            <BLoadingPlate v-if="!stats && !statsError" shape="rows" :count="3" label="正在读取票数" />
            <BErrorPlate v-else-if="statsError" :error="statsError" @retry="loadStats" />
            <template v-else-if="stats">
              <div class="stat-row votes-stats">
                <div class="stat-tile"><span class="st-k">完成投票</span><span class="st-v seal"><BOdometer :value="stats.completedVotes ?? 0" /></span></div>
                <div class="stat-tile"><span class="st-k">参与人数</span><span class="st-v"><BOdometer :value="stats.uniqueVoters ?? 0" /></span></div>
                <div class="stat-tile"><span class="st-k">参与作品</span><span class="st-v"><BOdometer :value="stats.artifacts?.length ?? 0" /></span></div>
              </div>
              <p class="prov" style="margin:10px 0 18px">这里记录用户对作品的偏好票数，每票即时计入作品偏好榜；仅满足该基准评分规则和可比条件的投票，才可能计入按基准规则的成绩。</p>
              <BEmptyPlate v-if="!stats.artifacts?.length" title="暂无作品">发布作品后，可在这里查看社区票数。</BEmptyPlate>
              <ul v-else class="vote-list">
                <li v-for="a in stats.artifacts" :key="a.submissionId" class="vote-row">
                  <RouterLink class="mono" :to="{ name: 'submission-detail', params: { id: a.submissionId } }">{{ shortId(a.submissionId) }}</RouterLink>
                  <div class="vote-bar" role="img" :aria-label="`胜 ${a.wins ?? 0}，平 ${a.ties ?? 0}，负 ${a.losses ?? 0}，弃权 ${a.abstentions ?? 0}`">
                    <span class="vb win" :style="{ width: voteShare(a.wins, voteTotal(a)) }"></span>
                    <span class="vb tie" :style="{ width: voteShare(a.ties, voteTotal(a)) }"></span>
                    <span class="vb loss" :style="{ width: voteShare(a.losses, voteTotal(a)) }"></span>
                    <span class="vb abst" :style="{ width: voteShare(a.abstentions, voteTotal(a)) }"></span>
                  </div>
                  <span class="vote-nums mono"><b>{{ a.wins ?? 0 }}</b> 胜 · {{ a.ties ?? 0 }} 平 · {{ a.losses ?? 0 }} 负 · {{ a.abstentions ?? 0 }} 弃权</span>
                </li>
              </ul>
              <p v-if="stats.artifacts?.length" class="vote-legend prov" aria-hidden="true"><span class="lg win"></span>胜 <span class="lg tie"></span>平 <span class="lg loss"></span>负 <span class="lg abst"></span>弃权</p>
            </template>
          </div>
        </div>

        <aside class="bench-aside" aria-label="版本信息">
          <section class="panel quiet">
            <BFacts title="版本信息" :items="versionFacts" />
            <p v-if="safeHttpUrl(spec?.sourceUrl)" class="aside-link"><a :href="safeHttpUrl(spec?.sourceUrl)" target="_blank" rel="noopener noreferrer">前往原始来源 ↗</a></p>
          </section>
          <section class="panel quiet">
            <BFacts title="服务状态" :items="serviceFacts" />
          </section>
        </aside>
      </div>

      <!-- 对比托盘：勾选后自页底升起 -->
      <Transition name="fade">
        <div v-if="selected.size >= 1" class="compare-bar" role="region" aria-label="作品对比">
          <span>已选 <b>{{ selected.size }}</b> / 4 份{{ selected.size < 2 ? ' · 再选 1 份即可对比' : '' }}</span>
          <button class="btn seal sm" :disabled="selected.size < 2" @click="goCompare">并排对比</button>
          <button class="icon-btn" aria-label="清空对比选择" @click="clearCompareSelection"><X aria-hidden="true" /></button>
        </div>
      </Transition>
    </template>
  </BPage>
</template>

<style scoped>
.bench-page .b-crumbs { margin-bottom: 16px; }
.bench-head {
  display: grid; grid-template-columns: minmax(0, 1fr) auto; grid-template-areas: "main side" "link link" "actions actions";
  gap: 18px 32px; padding-bottom: 22px; margin-bottom: 22px; border-bottom: 3px double var(--ink);
}
.bh-main { grid-area: main; min-width: 0; }
.bh-side { grid-area: side; display: flex; flex-direction: column; align-items: flex-end; gap: 14px; }
.bh-link { grid-area: link; display: grid; gap: 6px; min-width: 0; max-width: 980px; }
.bh-actions { grid-area: actions; display: flex; flex-wrap: wrap; gap: 10px; align-items: center; }
.bh-eyebrow { display: flex; flex-wrap: wrap; align-items: center; gap: 8px 14px; margin-bottom: 10px; }
.bh-kind { font-family: var(--mono); font-size: var(--text-meta); color: var(--ink-3); padding: 1px 8px; border: 1px solid var(--hairline-dark); border-radius: var(--radius-xs); }
.bh-title { font-family: var(--serif); font-size: clamp(28px, 2.4vw, 38px); font-weight: 700; line-height: 1.25; overflow-wrap: anywhere; }
.bh-summary { margin-top: 10px; color: var(--ink-2); max-width: 75ch; }
.bh-facts { margin-top: 14px; }
.bh-seal {
  width: 96px; height: 96px; border: 2.5px solid currentColor; border-radius: 50%; color: var(--seal);
  display: grid; place-content: center; text-align: center; transform: rotate(8deg);
  font-family: var(--serif); font-weight: 700; font-size: var(--text-body); line-height: 1.25;
  background: radial-gradient(circle, var(--seal-soft) 0%, transparent 75%); box-shadow: inset 0 0 0 1px rgba(174,58,32,.3);
  animation: seal-land 520ms var(--ease-press) both;
}
.bh-seal.pending { color: var(--amber); }
.bh-seal.draft { color: var(--ink-3); border-style: dashed; }
.bh-seal small { font-family: var(--mono); font-size: 9px; letter-spacing: .06em; font-weight: 400; }
@keyframes seal-land { 0% { transform: scale(1.5) rotate(-6deg); opacity: 0; } 60% { transform: scale(.95) rotate(9deg); opacity: 1; } 100% { transform: rotate(8deg); } }
:deep(.version-btn) { gap: 8px; }
.vb-note { font-size: var(--text-meta); color: var(--ink-3); }
:deep(.version-btn .chev) { transition: transform var(--dur-base); }
.b-menu.open :deep(.version-btn .chev) { transform: rotate(180deg); }
.ext-note { margin: 0; }
.bookmark-btn .star { transition: fill var(--dur-base), color var(--dur-base); }
.bookmark-btn.on { border-color: var(--seal); color: var(--seal); }
.bookmark-btn.on .star { fill: var(--seal); }
.bookmark-btn.is-pressed .star { animation: seal-press 420ms var(--ease-press); }
:deep(.more-btn) { padding: 8px 10px; }

.bench-body { display: grid; grid-template-columns: minmax(0, 1fr) 320px; gap: 32px; align-items: start; }
.bench-main { min-width: 0; }
.bench-tabs { position: sticky; top: var(--index-bar-h); z-index: 15; background: rgba(243,239,227,.97); scroll-margin-top: var(--index-bar-h); }
.bench-tabs :deep(.b-tabs) { margin-bottom: 20px; }
.bench-aside { position: sticky; top: calc(var(--index-bar-h) + 70px); display: grid; gap: 16px; min-width: 0; }
.bench-aside .panel + .panel { margin-top: 0; }
.aside-link { margin-top: 10px; font-size: var(--text-small); }

.subs-hint { margin-bottom: 10px; }
.pick { display: grid; place-items: center; width: 36px; height: 36px; margin: -8px 0; cursor: pointer; }
.sub-model { color: var(--ink); font-weight: 600; text-decoration: none; border-bottom: 1px dotted var(--seal); }
.sub-model:hover { color: var(--seal); }

.spec-panel { display: grid; gap: 16px; }
.spec-panel .panel + .panel { margin-top: 0; }
.spec-prompt .markdown { max-width: 85ch; }
.prompt-heading { display:flex; align-items:center; justify-content:space-between; gap:16px; margin-bottom:16px; }
.prompt-heading .panel-title { margin-bottom:0; }
.prompt-heading :deep(.icon-btn) { min-width:40px; min-height:40px; }
.spec-grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(100%, 320px), 1fr)); gap: 16px; }
.perm-row { display: flex; flex-wrap: wrap; gap: 8px; margin-top: 12px; }
.perm { display: inline-flex; align-items: center; gap: 6px; padding: 3px 10px; font-family: var(--mono); font-size: var(--text-meta); border: 1px solid; border-radius: var(--radius-xs); }
.perm.allow { color: var(--olive); border-color: rgba(76,91,60,.4); background: rgba(76,91,60,.06); }
.perm.deny { color: var(--ink-3); border-color: var(--hairline-dark); border-style: dashed; }
.perm-mark { font-weight: 700; }
.res-list { list-style: none; padding: 0; }
.res-list li { display: flex; justify-content: space-between; gap: 12px; padding: 8px 0; border-bottom: 1px dashed var(--hairline); }
.criteria-list { list-style: none; padding: 0; }
.criteria-list li { display: grid; grid-template-columns: minmax(0, 1fr) minmax(160px, 260px); gap: 8px 24px; align-items: center; padding: 12px 0; border-bottom: 1px solid var(--hairline); }
.criteria-list li:last-child { border-bottom: 0; }
.cr-text { display: flex; flex-wrap: wrap; gap: 4px 10px; align-items: baseline; min-width: 0; }
.cr-text p { flex-basis: 100%; margin: 0; }

.join-panel { display: grid; grid-template-columns: minmax(0, 1fr) auto; gap: 16px 28px; align-items: end; border-left: 3px solid var(--seal); margin-bottom: 18px; }
.join-actions { display: flex; flex-wrap: wrap; gap: 10px; }
.vote-list { list-style: none; padding: 0; border-top: 1px solid var(--ink); }
.vote-row { display: grid; grid-template-columns: 120px minmax(120px, 1fr) auto; gap: 16px; align-items: center; padding: 12px 4px; border-bottom: 1px solid var(--hairline); }
.vote-bar { display: flex; height: 10px; background: var(--paper-2); border: 1px solid var(--hairline); overflow: hidden; }
.vb { display: block; height: 100%; transform-origin: left; animation: bar-grow 700ms var(--ease-out-emphasis) both; }
.vb.win, .lg.win { background: var(--seal); }
.vb.tie, .lg.tie { background: var(--brass); opacity: .7; }
.vb.loss, .lg.loss { background: var(--ink-2); }
.vb.abst, .lg.abst { background: var(--hairline-dark); }
@keyframes bar-grow { from { transform: scaleX(0); } to { transform: none; } }
.vote-nums { font-size: var(--text-meta); color: var(--ink-3); white-space: nowrap; }
.vote-nums b { color: var(--seal); }
.vote-legend { display: flex; align-items: center; gap: 6px 14px; flex-wrap: wrap; margin-top: 10px; }
.lg { display: inline-block; width: 12px; height: 8px; margin-right: -8px; }

@media (max-width: 1350px) {
  .bench-body { grid-template-columns: minmax(0, 1fr); }
  .bench-aside { position: static; grid-template-columns: repeat(2, minmax(0, 1fr)); }
}
@media (max-width: 760px) {
  .bench-head { grid-template-columns: minmax(0, 1fr); grid-template-areas: "main" "actions" "side" "link"; gap: 14px; }
  .bh-side { flex-direction: row; align-items: center; justify-content: space-between; }
  .bh-seal { width: 64px; height: 64px; font-size: var(--text-meta); order: 2; }
  .bh-seal small { display: none; }
  .bh-actions .btn { flex: 1 1 auto; }
  .bh-actions :deep(.b-menu) { flex: none; }
  .bench-aside { grid-template-columns: minmax(0, 1fr); }
  .join-panel { grid-template-columns: minmax(0, 1fr); }
  .vote-row { grid-template-columns: minmax(0, 1fr); gap: 6px; }
  .criteria-list li { grid-template-columns: minmax(0, 1fr); }
  /* 作品卡片：保留对比勾选 / 模型 / 评测状态，其余元信息在详情中可见 */
  :deep(.subs-ledger) tbody td:nth-child(3),
  :deep(.subs-ledger) tbody td:nth-child(5),
  :deep(.subs-ledger) tbody td:nth-child(6) { display: none; }
  :deep(.subs-ledger) tbody tr { display: grid !important; grid-template-columns: auto minmax(0, 1fr); align-items: center; gap: 0 8px; }
  :deep(.subs-ledger) tbody td:nth-child(4) { grid-column: 2; }
  :deep(.subs-ledger) tbody td::before { display: none !important; }
}
</style>
