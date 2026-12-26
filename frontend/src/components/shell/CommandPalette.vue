<script setup lang="ts">
/**
 * 全站搜索面板：Ctrl/⌘+K 或「/」打开。
 * - 页面跳转（静态索引，按登录/管理员身份过滤）
 * - 基准（GET /benchmarks?q=）与模型（GET /model-identities?q=）实时结果，防抖 + 请求闸
 * - ↑/↓ 移动，Enter 打开；无选中时 Enter 进入基准库检索；Escape 关闭并还原焦点
 * ARIA：输入框 combobox + listbox/option + aria-activedescendant。
 */
import { computed, nextTick, onBeforeUnmount, ref, watch } from 'vue';
import { useRoute, useRouter, type RouteLocationRaw } from 'vue-router';
import { useEventListener } from '@vueuse/core';
import { ArrowRight, Search } from 'lucide-vue-next';
import { listBenchmarks } from '@/lib/api/benchmarks';
import { listModelIdentities } from '@/lib/api/modelIdentities';
import { createRequestGate } from '@/lib/reqseq';
import { DOMAIN_META, type DomainKey } from '@/lib/labels';
import {
  PAGE_INDEX, closePalette, isPaletteShortcut, matchPages, moveIndex, openPalette, paletteOpen, paletteSeed, visibleTo,
} from '@/lib/palette';
import { useAuthStore } from '@/stores/auth';

interface Item { id: string; group: string; label: string; sub?: string; to: RouteLocationRaw }

const router = useRouter();
const route = useRoute();
const auth = useAuthStore();

const input = ref<HTMLInputElement | null>(null);
const q = ref('');
const active = ref(-1);
const benches = ref<Item[]>([]);
const models = ref<Item[]>([]);
const searching = ref(false);
/** 远程结果所对应的检索词：只有与当前输入一致时才展示和可激活，防止旧结果被回车打开。 */
const resultTerm = ref('');
const failed = ref(false);
const gate = createRequestGate();
let debounce: ReturnType<typeof setTimeout> | undefined;
let returnFocus: HTMLElement | null = null;

const audience = computed(() => ({ authenticated: auth.isAuthenticated, admin: auth.isAdmin }));
const visiblePages = computed(() => PAGE_INDEX.filter((p) => visibleTo(p, audience.value)));
const QUICK = ['/explore', '/rankings', '/agent', '/new/benchmark', '/me/submissions', '/login'];

const pageItems = computed<Item[]>(() => {
  const list = q.value.trim()
    ? matchPages(q.value, visiblePages.value, 5)
    : visiblePages.value.filter((p) => QUICK.includes(p.to)).slice(0, 5);
  return list.map((p) => ({ id: `p:${p.to}`, group: q.value.trim() ? '页面' : '常用入口', label: p.label, sub: p.group, to: p.to }));
});

const searchItem = computed<Item[]>(() => {
  const term = q.value.trim();
  return term ? [{ id: 'search', group: '检索', label: `在基准库中检索「${term}」`, to: { name: 'explore', query: { q: term } } }] : [];
});

const fresh = computed(() => resultTerm.value === q.value.trim());
const items = computed<Item[]>(() => [
  ...(fresh.value ? benches.value : []),
  ...(fresh.value ? models.value : []),
  ...pageItems.value,
  ...searchItem.value,
]);
const groups = computed(() => {
  const out: { name: string; items: (Item & { index: number })[] }[] = [];
  items.value.forEach((it, index) => {
    let g = out.find((x) => x.name === it.group);
    if (!g) { g = { name: it.group, items: [] }; out.push(g); }
    g.items.push({ ...it, index });
  });
  return out;
});

function optionId(i: number): string { return `cp-opt-${i}`; }

async function search(term: string): Promise<void> {
  const seq = gate.next();
  if (!term) { benches.value = []; models.value = []; resultTerm.value = ''; searching.value = false; failed.value = false; return; }
  searching.value = true;
  failed.value = false;
  const [b, m] = await Promise.allSettled([
    listBenchmarks({ q: term, page: 0, size: 5 }),
    listModelIdentities({ q: term, page: 0, size: 4 }),
  ]);
  if (!gate.isCurrent(seq)) return;
  benches.value = b.status === 'fulfilled'
    ? (b.value?.items ?? []).map((x) => ({
      id: `b:${x.slug}`,
      group: '基准',
      label: x.title ?? x.slug ?? '',
      sub: `${DOMAIN_META[(x.category ?? '') as DomainKey]?.bureau ?? x.category ?? ''} · v${x.number ?? ''}`,
      to: { name: 'benchmark-detail', params: { slug: x.slug } },
    }))
    : [];
  models.value = m.status === 'fulfilled'
    ? (m.value?.items ?? []).map((x) => ({
      id: `m:${x.id}`,
      group: '模型',
      label: x.displayName ?? '',
      sub: [x.manufacturer, x.status === 'CONFIRMED' ? '已归名确认' : '待确认'].filter(Boolean).join(' · '),
      to: { name: 'model-detail', params: { id: x.id } },
    }))
    : [];
  failed.value = b.status === 'rejected' && m.status === 'rejected';
  resultTerm.value = term;
  searching.value = false;
  if (active.value >= items.value.length) active.value = items.value.length ? 0 : -1;
}

watch(q, (term) => {
  // 输入一变，旧检索结果立即退出列表（fresh=false），高亮落在属于当前输入的项上
  active.value = term.trim() ? 0 : -1;
  searching.value = !!term.trim();
  clearTimeout(debounce);
  gate.next();
  debounce = setTimeout(() => void search(term.trim()), 180);
});

watch(paletteOpen, async (open) => {
  if (open) {
    returnFocus = document.activeElement instanceof HTMLElement ? document.activeElement : null;
    q.value = paletteSeed.value;
    active.value = q.value ? 0 : -1;
    document.documentElement.classList.add('palette-open');
    await nextTick();
    input.value?.focus();
    input.value?.select();
  } else {
    document.documentElement.classList.remove('palette-open');
    gate.invalidate();
    clearTimeout(debounce);
    if (returnFocus?.isConnected) returnFocus.focus();
    returnFocus = null;
  }
});

watch(() => route.fullPath, () => { if (paletteOpen.value) closePalette(); });

function go(i: number): void {
  const it = items.value[i];
  if (!it) return;
  closePalette();
  void router.push(it.to);
}

function onKey(e: KeyboardEvent): void {
  if (e.key === 'ArrowDown' || e.key === 'ArrowUp') {
    e.preventDefault();
    active.value = moveIndex(active.value, e.key === 'ArrowDown' ? 1 : -1, items.value.length);
    void nextTick(() => document.getElementById(optionId(active.value))?.scrollIntoView?.({ block: "nearest" }));
  } else if (e.key === 'Enter') {
    e.preventDefault();
    if (active.value >= 0) go(active.value);
    else if (q.value.trim()) { closePalette(); void router.push({ name: 'explore', query: { q: q.value.trim() } }); }
  } else if (e.key === 'Escape') {
    e.preventDefault();
    closePalette();
  } else if (e.key === 'Tab') {
    // 面板内只有输入框与结果链接；Tab 留在面板内
    e.preventDefault();
  }
}

useEventListener(window, 'keydown', (e: KeyboardEvent) => {
  if (paletteOpen.value || e.defaultPrevented || e.repeat) return;
  if (!isPaletteShortcut(e, e.target)) return;
  e.preventDefault();
  openPalette();
});

onBeforeUnmount(() => { clearTimeout(debounce); gate.invalidate(); document.documentElement.classList.remove('palette-open'); });
</script>

<template>
  <Teleport to="body">
    <Transition name="palette">
      <div v-if="paletteOpen" class="palette-overlay" @mousedown.self="closePalette()">
        <div class="palette" role="dialog" aria-modal="true" aria-label="搜索基准、模型或页面">
          <div class="palette-input">
            <Search :size="20" aria-hidden="true" />
            <input
              ref="input"
              v-model="q"
              type="text"
              role="combobox"
              aria-autocomplete="list"
              :aria-expanded="items.length > 0"
              aria-controls="cp-list"
              :aria-activedescendant="active >= 0 ? optionId(active) : undefined"
              placeholder="搜索基准、模型或页面"
              autocomplete="off"
              spellcheck="false"
              @keydown="onKey"
            >
            <kbd class="palette-esc">Esc</kbd>
          </div>
          <div id="cp-list" class="palette-list" role="listbox" aria-label="搜索结果">
            <div v-for="g in groups" :key="g.name" class="palette-group" role="group" :aria-label="g.name">
              <div class="palette-group-name" aria-hidden="true">{{ g.name }}</div>
              <RouterLink
                v-for="it in g.items"
                :id="optionId(it.index)"
                :key="it.id"
                :to="it.to"
                class="palette-item"
                :class="{ active: it.index === active }"
                role="option"
                :aria-selected="it.index === active"
                tabindex="-1"
                @mousemove="active = it.index"
                @click="closePalette()"
              >
                <span class="pi-label">{{ it.label }}</span>
                <span v-if="it.sub" class="pi-sub">{{ it.sub }}</span>
                <ArrowRight class="pi-go" :size="16" aria-hidden="true" />
              </RouterLink>
            </div>
            <p v-if="q.trim() && (searching || !fresh)" class="palette-note searching" role="status">正在检索基准与模型…</p>
            <p v-else-if="failed" class="palette-note" role="status">基准与模型检索暂不可用，可直接在基准库中检索。</p>
            <p v-else-if="q.trim() && !benches.length && !models.length" class="palette-note" role="status">没有匹配的基准或模型。</p>
          </div>
          <div class="palette-foot" aria-hidden="true">
            <span><kbd>↑</kbd><kbd>↓</kbd> 选择</span><span><kbd>Enter</kbd> 打开</span><span><kbd>Ctrl</kbd>+<kbd>K</kbd> 随时打开</span>
          </div>
        </div>
      </div>
    </Transition>
  </Teleport>
</template>
