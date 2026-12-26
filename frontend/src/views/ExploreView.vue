<script setup lang="ts">
/**
 * 基准库（公共探索页）。
 * 数据源：GET /api/v1/benchmarks?category=&tag=&q=&kind=&page=&size=
 * 分类、标签、关键词与收录方式由服务端联合筛选再分页；全部筛选状态以路由 query 为准（可分享、可后退）。
 * 页内检索输入 350ms 防抖后以 replace 写入 query，回车立即生效。
 * 卡片 / 列表两种视图，选择保存在本机。
 */
import { computed, onBeforeUnmount, onUnmounted, ref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { useLocalStorage } from '@vueuse/core';
import { Search, X } from 'lucide-vue-next';
import { ApiError, type Page } from '@/lib/client';
import { createRequestGate } from '@/lib/reqseq';
import { listBenchmarks } from '@/lib/api/benchmarks';
import type { BenchmarkCard } from '@/lib/types';
import { DOMAIN_META, KIND_LABELS, type DomainKey } from '@/lib/labels';
import { callno, formatDate } from '@/lib/format';
import { useCatalogStore } from '@/stores/catalog';
import { useAuthStore } from '@/stores/auth';
import {
  BCatCard, BDomainMark, BEmptyPlate, BErrorPlate, BLoadingPlate, BOdometer, BPage, BPageHeader, BPager, BSegmented, BStamp,
} from '@/components/bureau';

const route = useRoute();
const router = useRouter();
const catalog = useCatalogStore();
const auth = useAuthStore();

const PAGE_SIZE = 24;

/* ---- 筛选状态（以路由 query 为准） ---- */
const category = computed(() => (typeof route.query.category === 'string' ? route.query.category : ''));
const q = computed(() => (typeof route.query.q === 'string' ? route.query.q : ''));
const page = computed(() => Number(route.query.page ?? 0) || 0);
const kind = computed(() => (typeof route.query.kind === 'string' ? route.query.kind : ''));
const tag = computed(() => (typeof route.query.tag === 'string' ? route.query.tag : ''));
const filtered = computed(() => !!(q.value || category.value || kind.value || tag.value));

function setFilter(patch: Record<string, string | number | undefined>, replace = false): void {
  const query: Record<string, string> = {};
  const merged = { category: category.value || undefined, q: q.value || undefined, kind: kind.value || undefined, tag: tag.value || undefined, ...patch };
  for (const [k, v] of Object.entries(merged)) {
    if (v !== undefined && v !== '' && !(k === 'page' && Number(v) === 0)) query[k] = String(v);
  }
  const target = { name: 'explore', query };
  void (replace ? router.replace(target) : router.push(target));
}

/* ---- 页内检索：输入防抖写入 query ---- */
const qInput = ref(q.value);
watch(q, (v) => { if (v !== qInput.value.trim()) qInput.value = v; });
let debounce: ReturnType<typeof setTimeout> | undefined;
function onSearchInput(): void {
  clearTimeout(debounce);
  debounce = setTimeout(() => {
    const term = qInput.value.trim();
    if (term !== q.value) setFilter({ q: term || undefined, page: 0 }, true);
  }, 350);
}
function submitSearch(): void {
  clearTimeout(debounce);
  const term = qInput.value.trim();
  if (term !== q.value) setFilter({ q: term || undefined, page: 0 });
}
function clearSearch(): void {
  qInput.value = '';
  submitSearch();
}
onBeforeUnmount(() => clearTimeout(debounce));

/* ---- 数据：快速切换筛选/翻页时旧响应不得覆盖新状态 ---- */
const data = ref<Page<BenchmarkCard> | null>(null);
const loading = ref(true);
const error = ref<ApiError | null>(null);
const gate = createRequestGate();
onUnmounted(() => gate.invalidate());

async function load(): Promise<void> {
  const seq = gate.next();
  loading.value = true;
  error.value = null;
  try {
    const res = await listBenchmarks({
      ...(category.value ? { category: category.value as DomainKey } : {}),
      ...(q.value ? { q: q.value } : {}),
      ...(kind.value ? { kind: kind.value } : {}),
      ...(tag.value ? { tag: tag.value } : {}),
      page: page.value,
      size: PAGE_SIZE,
    });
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

watch(() => [route.query.category, route.query.q, route.query.page, route.query.kind, route.query.tag], () => void load(), { immediate: true });

/* ---- 筛选项 ---- */
const domainOptions = computed(() => [
  { value: '', label: '全部领域' },
  ...catalog.categories.map((c) => ({ value: c as string, label: DOMAIN_META[c as DomainKey]?.bureau ?? c })),
]);
const kindOptions = [
  { value: '', label: '全部收录' },
  { value: 'HOSTED', label: KIND_LABELS['HOSTED']! },
  { value: 'EXTERNAL_INDEX', label: KIND_LABELS['EXTERNAL_INDEX']! },
  { value: 'ADAPTED', label: KIND_LABELS['ADAPTED']! },
];
const view = useLocalStorage<'cards' | 'list'>('obh.explore.view', 'cards');
const viewOptions = [{ value: 'cards' as const, label: '卡片' }, { value: 'list' as const, label: '列表' }];

const items = computed(() => data.value?.items ?? []);
const domainName = (c?: string | null) => DOMAIN_META[(c ?? '') as DomainKey]?.bureau ?? c ?? '';

/* ---- 首次使用指引：可收起，保存在本机 ---- */
const guideHidden = useLocalStorage('obh.explore.guideHidden', false);
</script>

<template>
  <BPage>
    <BPageHeader eyebrow="基准库 · CATALOGUE" lede="发现和分享 AI 测试基准，把固定版本链接交给 Agent 执行，提交作品并查看评测结果。">
      <template #title>收集基准，比较 <em>AI 表现。</em></template>
      <template #actions>
        <RouterLink to="/new/benchmark" class="btn seal">分享自己的基准</RouterLink>
        <RouterLink v-if="auth.isAuthenticated" to="/me/submissions" class="btn">查看我的作品</RouterLink>
      </template>
      <template #meta>
        <span>已发布基准 <b><BOdometer :value="filtered ? null : (data?.totalElements ?? null)" /></b></span>
        <span>任务领域 <b>{{ catalog.categories.length || 7 }}</b></span>
        <span>全部为固定版本 · 公开规则</span>
      </template>
    </BPageHeader>

    <section v-if="!guideHidden" class="first-use" aria-labelledby="first-use-title">
      <h2 id="first-use-title" class="fu-title">第一次使用？三步完成一次测试</h2>
      <ol class="fu-steps">
        <li><span class="fu-no">1</span><span><b>选一个基准</b>在下方目录中按领域或关键词查找</span></li>
        <li><span class="fu-no">2</span><span><b>交给 Agent 执行</b>在详情页复制带固定链接的完整指令</span></li>
        <li><span class="fu-no">3</span><span><b>提交并查看结果</b>上传作品，查看评分、投票与排行</span></li>
      </ol>
      <div class="fu-actions">
        <RouterLink to="/agent" class="btn sm">查看完整流程</RouterLink>
        <button type="button" class="linklike fu-hide" @click="guideHidden = true">收起指引</button>
      </div>
    </section>

    <div class="catalog-tools" role="search">
      <div class="toolbar-row">
        <form class="search-field" @submit.prevent="submitSearch">
          <Search :size="18" aria-hidden="true" />
          <input v-model="qInput" type="search" aria-label="检索基准名称、标识或简介" placeholder="检索基准名称、标识或简介" enterkeyhint="search" @input="onSearchInput">
          <button v-if="qInput" type="button" class="sf-clear" aria-label="清除检索" @click="clearSearch"><X :size="16" aria-hidden="true" /></button>
        </form>
        <BSegmented :model-value="kind" :options="kindOptions" label="收录方式" size="sm" @update:model-value="setFilter({ kind: $event || undefined, page: 0 })" />
        <span class="grow"></span>
        <BSegmented v-model="view" :options="viewOptions" label="显示方式" size="sm" />
      </div>
      <div class="domain-row">
        <span class="filter-label" id="domain-filter-label">领域</span>
        <BSegmented :model-value="category" :options="domainOptions" label="按领域筛选" @update:model-value="setFilter({ category: $event || undefined, page: 0 })" />
      </div>
      <div v-if="filtered" class="token-row" aria-live="polite">
        <span class="result-count"><template v-if="data && !loading">找到 <b><BOdometer :value="data.totalElements" /></b> 个基准</template><template v-else>检索中…</template></span>
        <span v-if="q" class="token">检索「{{ q }}」<button type="button" :aria-label="`清除检索 ${q}`" @click="clearSearch"><X :size="14" aria-hidden="true" /></button></span>
        <span v-if="tag" class="token">#{{ tag }}<button type="button" :aria-label="`清除标签 ${tag}`" @click="setFilter({ tag: undefined, page: 0 })"><X :size="14" aria-hidden="true" /></button></span>
        <span v-if="category" class="token">{{ domainName(category) }}<button type="button" :aria-label="`清除领域 ${domainName(category)}`" @click="setFilter({ category: undefined, page: 0 })"><X :size="14" aria-hidden="true" /></button></span>
        <span v-if="kind" class="token">{{ KIND_LABELS[kind] ?? kind }}<button type="button" :aria-label="`清除收录方式`" @click="setFilter({ kind: undefined, page: 0 })"><X :size="14" aria-hidden="true" /></button></span>
        <RouterLink to="/explore" class="linklike clear-all" @click="qInput = ''">清除全部</RouterLink>
      </div>
    </div>

    <BLoadingPlate v-if="loading" :shape="view === 'cards' ? 'cards' : 'rows'" :count="view === 'cards' ? 6 : 5" label="正在读取基准目录" />

    <BErrorPlate v-else-if="error" :error="error" @retry="load" />

    <BEmptyPlate v-else-if="items.length === 0" :title="filtered ? '没有找到符合条件的基准' : '还没有已发布的基准'">
      <template v-if="filtered">试试其他关键词，或清除筛选查看全部。</template>
      <template v-else>分享第一个基准，审核通过后会展示在这里。</template>
      <template #actions>
        <RouterLink v-if="filtered" to="/explore" class="btn" @click="qInput = ''">清除全部筛选</RouterLink>
        <RouterLink v-else to="/new/benchmark" class="btn seal">创建基准</RouterLink>
      </template>
    </BEmptyPlate>

    <!-- 卡片视图 -->
    <TransitionGroup v-else-if="view === 'cards'" tag="div" name="riffle" class="drawer" appear>
      <BCatCard
        v-for="(b, i) in items"
        :key="b.versionId ?? b.slug"
        :style="{ '--i': i }"
        :to="{ name: 'benchmark-detail', params: { slug: b.slug } }"
        :callno="`${callno(b.slug)} · v${b.number}`"
        :title="b.title ?? ''"
        stamp-variant="sealed"
        stamp-text="已发布"
      >
        <template #mark><BDomainMark :category="b.category" /></template>
        {{ b.summary }}
        <template #foot>
          <span>上传者 <b>{{ b.uploaderDisplayName || '用户' }}</b></span>
          <span>{{ b.viewCount ?? 0 }} 浏览 · {{ b.likeCount ?? 0 }} 赞 · {{ b.bookmarkCount ?? 0 }} 收藏</span>
          <span>收录 <b>{{ KIND_LABELS[b.kind ?? ''] ?? b.kind }}</b></span>
          <button v-for="t in (b.tags ?? []).slice(0, 2)" :key="t" type="button" class="tag-btn" :aria-label="`筛选标签 ${t}`" @click="setFilter({ tag: t, page: 0 })">#{{ t }}</button>
          <span style="margin-left:auto">{{ formatDate(b.publishedAt) }}</span>
        </template>
      </BCatCard>
    </TransitionGroup>

    <!-- 列表视图：密集浏览 -->
    <TransitionGroup v-else tag="ul" name="list" class="record-list" appear>
      <li v-for="(b, i) in items" :key="b.versionId ?? b.slug" class="record bench-record" :style="{ '--i': i }">
        <div class="rec-main">
          <div class="rec-meta"><BDomainMark :category="b.category" /><span class="mono">{{ callno(b.slug) }} · v{{ b.number }}</span></div>
          <h3 class="rec-title"><RouterLink class="stretch" :to="{ name: 'benchmark-detail', params: { slug: b.slug } }">{{ b.title }}</RouterLink></h3>
          <p class="rec-summary">{{ b.summary }}</p>
        </div>
        <div class="rec-side">
          <span class="prov">{{ b.uploaderDisplayName || '用户' }} · {{ KIND_LABELS[b.kind ?? ''] ?? b.kind }} · {{ formatDate(b.publishedAt) }}</span>
          <button v-for="t in (b.tags ?? []).slice(0, 3)" :key="t" type="button" class="tag-btn" :aria-label="`筛选标签 ${t}`" @click="setFilter({ tag: t, page: 0 })">#{{ t }}</button>
          <BStamp variant="sealed">已发布</BStamp>
        </div>
      </li>
    </TransitionGroup>

    <BPager
      v-if="data && data.totalPages > 1"
      :page="page"
      :total="data.totalPages"
      :count="data.totalElements"
      unit="个基准"
      :has-more="page + 1 < data.totalPages"
      :loading="loading"
      @update:page="setFilter({ page: $event })"
    />
  </BPage>
</template>

<style scoped>
.first-use {
  display: grid; grid-template-columns: auto minmax(0, 1fr) auto; gap: 12px 28px; align-items: center;
  border: 1px solid var(--hairline-dark); background: var(--card); padding: 14px 18px; margin-bottom: 22px;
  border-left: 3px solid var(--seal);
}
.fu-title { font-family: var(--serif); font-size: var(--text-body); font-weight: 700; white-space: nowrap; }
.fu-steps { list-style: none; padding: 0; display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 16px; }
.fu-steps li { display: flex; gap: 10px; align-items: flex-start; font-size: var(--text-meta); color: var(--ink-3); line-height: 1.5; min-width: 0; }
.fu-steps b { display: block; color: var(--ink); font-size: var(--text-small); font-weight: 600; }
.fu-no { flex: none; display: grid; place-items: center; width: 26px; height: 26px; border: 1.5px solid var(--seal); color: var(--seal); border-radius: 50%; font-family: var(--mono); font-size: 13px; font-weight: 600; margin-top: 2px; }
.fu-actions { display: flex; gap: 12px; align-items: center; }
.fu-hide { font-size: var(--text-meta); font-family: var(--mono); color: var(--ink-3); }
.catalog-tools { margin-bottom: 22px; }
.domain-row { display: flex; align-items: center; gap: 12px; min-width: 0; }
.domain-row .b-segmented { min-width: 0; }
.token-row { margin-top: 14px; margin-bottom: 0; }
.clear-all { font-family: var(--mono); font-size: var(--text-meta); }
.tag-btn {
  position: relative; z-index: 2; border: 0; background: none; padding: 2px 0; cursor: pointer;
  font-family: var(--mono); font-size: var(--text-meta); color: var(--ink-3); text-decoration: underline dotted transparent;
}
.tag-btn:hover { color: var(--seal); text-decoration-color: var(--seal); }
.bench-record { grid-template-columns: minmax(0, 1fr) minmax(0, auto); }
.rec-summary { color: var(--ink-2); font-size: var(--text-small); display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical; overflow: hidden; }
.bench-record .rec-side { max-width: 420px; }
@media (max-width: 1100px) {
  .first-use { grid-template-columns: minmax(0, 1fr); }
  .fu-title { white-space: normal; }
}
@media (max-width: 760px) {
  /* 手机：指引压成一行，目录尽快进入首屏 */
  .first-use { grid-template-columns: minmax(0, 1fr) auto; padding: 10px 12px; margin-bottom: 16px; }
  .fu-steps { display: none; }
  .fu-title { font-size: var(--text-small); }
  .fu-actions { gap: 8px; }
  .fu-hide { display: none; }
  .domain-row { align-items: flex-start; flex-direction: column; gap: 6px; }
  .domain-row .b-segmented { max-width: 100%; }
  .bench-record .rec-side { max-width: none; }
}
</style>
