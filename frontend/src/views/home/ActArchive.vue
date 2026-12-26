<script setup lang="ts">
/**
 * 卷二 · 馆藏 —— 真实统计 + 综合热度基准书架。
 * 数据：listBenchmarks（已发布基准总数、按领域筛选的热门基准）。
 * 书架为原生横向滚动（scroll-snap），前后翻页按钮按卡片宽度平移；不劫持页面纵向滚动。
 */
import { computed, nextTick, onUnmounted, ref, watch } from 'vue';
import { ChevronLeft, ChevronRight, Eye, Heart, Star } from 'lucide-vue-next';
import { listBenchmarks } from '@/lib/api/benchmarks';
import { createRequestGate } from '@/lib/reqseq';
import type { BenchmarkCard } from '@/lib/types';
import { callno } from '@/lib/format';
import { DOMAIN_META, type DomainKey } from '@/lib/labels';
import { reducedMotion } from '@/lib/motion';
import { useCatalogStore } from '@/stores/catalog';
import { BCatCard, BDomainMark, BLoadingPlate, BSegmented } from '@/components/bureau';

const catalog = useCatalogStore();

const items = ref<BenchmarkCard[]>([]);
const total = ref<number | null>(null);
const loading = ref(true);
const failed = ref(false);
const domain = ref('');
const gate = createRequestGate();
onUnmounted(() => gate.invalidate());

async function load(): Promise<void> {
  const seq = gate.next();
  loading.value = true;
  failed.value = false;
  try {
    const res = await listBenchmarks({ page: 0, size: 10, sort: 'POPULAR', ...(domain.value ? { category: domain.value as DomainKey } : {}) });
    if (!gate.isCurrent(seq)) return;
    items.value = res?.items ?? [];
    if (!domain.value) total.value = res?.totalElements ?? items.value.length;
  } catch {
    if (!gate.isCurrent(seq)) return;
    failed.value = true;
  } finally {
    if (gate.isCurrent(seq)) loading.value = false;
  }
}
watch(domain, () => { void load(); void nextTick(() => { track.value?.scrollTo({ left: 0 }); }); }, { immediate: true });

const domainOptions = computed(() => [
  { value: '', label: '热门' },
  ...catalog.categories.map((c) => ({ value: c as string, label: DOMAIN_META[c as DomainKey]?.bureau ?? c })),
]);

/* ---- 书架翻页 ---- */
const track = ref<HTMLElement | null>(null);
const edge = ref({ start: true, end: false });
function updateEdge(): void {
  const el = track.value;
  if (!el) return;
  edge.value = { start: el.scrollLeft <= 4, end: el.scrollLeft + el.clientWidth >= el.scrollWidth - 4 };
}
function page(dir: 1 | -1): void {
  const el = track.value;
  if (!el) return;
  const card = el.querySelector<HTMLElement>('.cat-card');
  const step = card ? card.offsetWidth + 24 : el.clientWidth * 0.8;
  el.scrollBy({ left: dir * Math.max(step, el.clientWidth - step), behavior: reducedMotion.value ? 'auto' : 'smooth' });
}
watch(items, () => nextTick(updateEdge));
</script>

<template>
  <section class="act act-archive" id="archive" aria-labelledby="archive-title">
    <div class="act-inner">
      <header class="act-head">
        <span class="act-no mono">卷二 · ARCHIVE</span>
        <h2 id="archive-title" class="act-title serif">馆藏</h2>
        <p class="act-sub">已发布基准 <b class="mono">{{ total ?? '—' }}</b> 部 · 任务领域 <b class="mono">{{ catalog.categories.length || '—' }}</b> 个，全部固定版本、公开规则。</p>
        <p class="prov heat-note" title="综合热度 = 浏览量 + 点赞数 × 5 + 收藏数 × 10；相同时优先最近发布。关注度不影响模型测评分数。">按浏览、点赞与收藏的综合热度推荐</p>
      </header>

      <div class="shelf-bar">
        <BSegmented v-model="domain" :options="domainOptions" label="按领域查看馆藏" size="sm" />
        <div class="shelf-nav">
          <button type="button" class="icon-btn shelf-btn" aria-label="向前翻" :disabled="edge.start" @click="page(-1)"><ChevronLeft aria-hidden="true" /></button>
          <button type="button" class="icon-btn shelf-btn" aria-label="向后翻" :disabled="edge.end" @click="page(1)"><ChevronRight aria-hidden="true" /></button>
        </div>
      </div>

      <BLoadingPlate v-if="loading" shape="cards" :count="3" label="正在读取馆藏" />
      <p v-else-if="failed" class="prov">暂时无法读取馆藏数据。<button class="btn" @click="load">重试</button></p>
      <p v-else-if="!items.length" class="shelf-empty prov">该领域暂无已发布基准。<RouterLink to="/new/benchmark">分享第一个基准 →</RouterLink></p>
      <div v-else ref="track" class="shelf-track" tabindex="0" role="region" aria-label="热门基准书架，可横向滚动" @scroll.passive="updateEdge">
        <BCatCard
          v-for="(b, i) in items"
          :key="b.versionId ?? b.slug"
          class="enter-item"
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
            <span class="heat-count" title="浏览量"><Eye :size="13" aria-hidden="true" />{{ b.viewCount ?? 0 }} 浏览</span>
            <span class="heat-count" title="点赞数"><Heart :size="13" aria-hidden="true" />{{ b.likeCount ?? 0 }} 赞</span>
            <span class="heat-count" title="收藏数"><Star :size="13" aria-hidden="true" />{{ b.bookmarkCount ?? 0 }} 收藏</span>
          </template>
        </BCatCard>
        <RouterLink class="shelf-more" :to="domain ? { name: 'explore', query: { category: domain } } : { name: 'explore' }">
          <span class="serif">浏览全部基准</span><span class="mono">→</span>
        </RouterLink>
      </div>
    </div>
  </section>
</template>

<style scoped>
.heat-note { margin-top: 12px; }
.heat-count { display: inline-flex; align-items: center; gap: 5px; white-space: nowrap; }
</style>
